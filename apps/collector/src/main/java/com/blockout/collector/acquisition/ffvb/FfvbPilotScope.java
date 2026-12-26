package com.blockout.collector.acquisition.ffvb;

import static com.blockout.collector.acquisition.ffvb.FfvbPilot.require;

import com.blockout.collector.acquisition.application.CollectionBackend.Fact;
import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Group;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Need;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Plan;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One qualification, first the complete catalogues and then one individual GET per pool. */
final class FfvbPilotScope {
  private record Witness(Target menu, Target calendar, @Nullable Instant previousStart) {
    void requireDiscovery(Fact current, Plan full) {
      Instant start = current.readStartedAt();
      require(
          current.verified()
              && !current.committed()
              && start != null
              && start.equals(current.lastVerifiedStart())
              && (previousStart == null || start.isAfter(previousStart))
              && full.needs().stream().noneMatch(need -> need.target().equals(menu)));
    }
  }

  private final Map<CollectionSourceScopeEnum, UUID> pools;
  private final Map<UUID, Witness> witnesses = new HashMap<>();
  private final Set<UUID> confirmed = new HashSet<>();
  private @Nullable Map<UUID, Group> remaining;

  FfvbPilotScope(Map<CollectionSourceScopeEnum, UUID> pools) {
    require(
        pools != null
            && pools.keySet().equals(EnumSet.allOf(CollectionSourceScopeEnum.class))
            && new HashSet<>(pools.values()).size() == 3);
    this.pools = pools;
  }

  Plan select(List<Fact> facts, Plan full) {
    boolean first = witnesses.isEmpty();
    boolean sport = confirmed.size() == pools.size();
    List<Fact> ready = new ArrayList<>();
    for (Map.Entry<CollectionSourceScopeEnum, UUID> entry : pools.entrySet()) {
      UUID pool = entry.getValue();
      Fact calendar = find(facts, pool, CollectionTargetKindEnum.CALENDAR, entry.getKey());
      Fact table = find(facts, pool, CollectionTargetKindEnum.STANDINGS, entry.getKey());
      Target target = calendar.target();
      UUID binding = target.sourceBindingId();
      require(binding != null);
      Fact menu = find(facts, binding, CollectionTargetKindEnum.DISCOVERY, entry.getKey());
      require(
          same(
              table.target(), target.toBuilder().kind(CollectionTargetKindEnum.STANDINGS).build()));
      if (first) {
        pin(pool, menu, target);
      }
      Witness witness = witnesses.get(binding);
      require(
          witness != null
              && same(witness.menu(), menu.target())
              && same(witness.calendar(), target));

      if (!confirmed.contains(binding)) {
        if (!menu.committed()) {
          ready.add(menu);
        }
        continue;
      }
      witness.requireDiscovery(menu, full);
      // A retained export already owns the calendar, even if the table has been released.
      if (sport
          && (remaining == null || remaining.containsKey(pool))
          && !calendar.committed()
          && !table.committed()) {
        ready.add(calendar);
        ready.add(table);
      }
    }

    Plan plan = regroup(ready, full);
    if (first) {
      require(plan.selection().size() == pools.size());
    }
    if (sport && remaining == null) {
      require(plan.groups().size() == pools.size());
      remaining = new HashMap<>();
      for (Group group : plan.groups()) {
        remaining.put(group.roles().getFirst().scopeId(), group);
      }
    }
    return plan;
  }

  // Keep the ordinary priority reasons and respect conflicts with excluded work.
  private static Plan regroup(List<Fact> ready, Plan full) {
    List<Target> targets = ready.stream().map(Fact::target).toList();
    List<Need> needs =
        full.needs().stream()
            .filter(need -> !need.committed() && targets.contains(need.target()))
            .toList();
    Plan plan = FfvbScheduleGroups.plan(ready, needs, full.nextDue());
    require(plan.selection().size() == ready.size());
    return plan;
  }

  private void pin(UUID pool, Fact menu, Target calendar) {
    Target root = menu.target();
    require(
        root.scopeId().equals(root.sourceBindingId())
            && pool.equals(calendar.poolId())
            && root.seasonLabel() != null
            && root.seasonLabel().equals(calendar.seasonLabel())
            && root.organizerReference() != null
            && root.organizerReference().equals(calendar.organizerReference())
            && calendar.tourReference() == null
            && calendar.groupReference() == null
            && witnesses.values().stream()
                .allMatch(w -> root.seasonLabel().equals(w.calendar().seasonLabel())));
    try {
      URI url = FfvbPage.complete(calendar.url());
      Map<String, String> fields = FfvbPage.calendarFields(url);
      FfvbPage.requireSelection(url, fields, calendar);
      require(!fields.getOrDefault("poule", "").isBlank());
    } catch (FfvbAcquisitionException invalid) {
      throw new IllegalStateException("Invalid pilot page");
    }
    require(
        witnesses.putIfAbsent(root.scopeId(), new Witness(root, calendar, menu.readStartedAt()))
            == null);
  }

  private static Fact find(
      List<Fact> facts,
      UUID scope,
      CollectionTargetKindEnum kind,
      CollectionSourceScopeEnum level) {
    List<Fact> matches =
        facts.stream()
            .filter(fact -> kind == fact.target().kind() && scope.equals(fact.target().scopeId()))
            .toList();
    require(matches.size() == 1);
    Fact fact = matches.getFirst();
    require(
        fact.level() == level
            && fact.target().provider() == CollectionProviderEnum.FFVB
            && fact.target().url() != null);
    return fact;
  }

  // URI equality alone accepts changes in case or escape spelling in an approved reference.
  private static boolean same(Target first, Target second) {
    return first.equals(second) && first.url().toString().equals(second.url().toString());
  }

  /**
   * Completed roles lose their reservation. A continuation must match only the remaining grants.
   */
  static void checkGrants(FfvbRead visit, List<Grant> grants) {
    List<Target> expected =
        visit.initial == null
            ? visit.group.needs().stream().map(Need::target).distinct().toList()
            : visit.initial.stream().map(Grant::target).toList();
    require(grants.size() == expected.size());
    require(visit.initial == null || grants.containsAll(visit.initial));
    Grant first = grants.getFirst();
    require(first.readOrdinal() > 0);
    for (Target target : expected) {
      require(
          grants.stream()
              .anyMatch(
                  grant ->
                      !grant.optional()
                          && grant.cycleId().equals(first.cycleId())
                          && grant.cycleOrder() == first.cycleOrder()
                          && grant.readOrdinal() == first.readOrdinal()
                          && same(target, grant.target())));
    }
  }

  void catalogue(UUID binding, Set<UUID> present) {
    Witness witness = witnesses.get(binding);
    require(
        witness != null
            && present != null
            && present.contains(witness.calendar().scopeId())
            && confirmed.add(binding));
  }

  void served(Group group) {
    require(remaining != null && group != null && group.roles().size() == 2);
    UUID pool = group.roles().getFirst().scopeId();
    Group expected = remaining.get(pool);
    require(
        expected != null
            && expected.level() == group.level()
            && expected.reference().equals(group.reference())
            && group.roles().containsAll(expected.roles()));
    remaining.remove(pool);
  }

  boolean done() {
    return remaining != null && remaining.isEmpty();
  }
}
