package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Fact;
import com.blockout.collector.acquisition.application.CollectionBackend.Role;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Group;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Need;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Plan;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Use a verified common link only when at least two ready pools can share the GET. */
final class FfvbScheduleGroups {
  private record Page(UUID binding, String reference) {}

  private final Map<Target, Fact> available = new LinkedHashMap<>();
  private final Map<UUID, List<Fact>> siblings = new HashMap<>();
  private final Set<UUID> occupied = new HashSet<>();
  private final Set<Page> reserved = new HashSet<>();
  private final Map<Page, UUID> first = new HashMap<>();
  private final Set<Page> shared = new HashSet<>();

  private FfvbScheduleGroups(List<Fact> facts) {
    for (Fact fact : facts) {
      Target target = fact.target();
      if (fact.committed()) {
        occupied.add(target.scopeId());
        reserved.add(individual(target));
        reserved.add(alternative(fact));
      } else {
        siblings.computeIfAbsent(target.scopeId(), ignored -> new ArrayList<>()).add(fact);
        available.put(target, fact);
      }
    }
  }

  static Plan plan(List<Fact> facts, List<Need> needs, @Nullable Instant nextDue) {
    if (needs.isEmpty()) {
      return new Plan(List.of(), List.of(), List.of(), nextDue);
    }
    return new FfvbScheduleGroups(facts).group(needs, nextDue);
  }

  private Plan group(List<Need> needs, @Nullable Instant nextDue) {
    Map<Target, List<Need>> ready = new LinkedHashMap<>();
    List<Need> demand = new ArrayList<>();
    for (Need need : needs) {
      Target target = need.target();
      Fact fact = available.get(target);
      if (fact == null || blocked(fact)) {
        demand.add(new Need(target, need.due(), need.period(), need.role(), true));
        continue;
      }
      demand.add(need);
      ready.computeIfAbsent(target, ignored -> new ArrayList<>()).add(need);
    }

    // An alternative must cover every due role sharing the same individual page.
    Map<Page, Page> candidates = new HashMap<>();
    for (Target target : ready.keySet()) {
      Page own = individual(target);
      candidates.merge(
          own,
          alternative(available.get(target)),
          (first, next) -> first.equals(next) ? first : own);
    }
    for (Target target : ready.keySet()) {
      if (target.kind() != CollectionTargetKindEnum.DISCOVERY) {
        register(candidates.get(individual(target)), target.scopeId());
      }
    }

    Map<Page, List<Target>> pages = new LinkedHashMap<>();
    List<Role> selection = new ArrayList<>();
    for (Target target : ready.keySet()) {
      Page common = candidates.get(individual(target));
      Page selected = shared.contains(common) ? common : individual(target);
      pages.computeIfAbsent(selected, ignored -> new ArrayList<>()).add(target);
      selection.add(role(target, selected, false));
    }
    List<Group> groups = new ArrayList<>();
    pages.forEach((page, targets) -> groups.add(group(page, targets, ready)));
    return new Plan(List.copyOf(selection), List.copyOf(groups), List.copyOf(demand), nextDue);
  }

  private Group group(Page page, List<Target> targets, Map<Target, List<Need>> ready) {
    List<Role> roles = new ArrayList<>();
    List<Need> needs = new ArrayList<>();
    for (Target target : targets) {
      roles.add(role(target, page, false));
      needs.addAll(ready.get(target));
      for (Fact sibling : siblings.get(target.scopeId())) {
        Target other = sibling.target();
        if (!ready.containsKey(other)
            && !blocked(sibling)
            && (page.equals(individual(other)) || page.equals(alternative(sibling)))) {
          roles.add(role(other, page, true));
        }
      }
    }
    // A delayed confirmation can also cover the points check for just one pool on the page.
    Set<UUID> points =
        needs.stream()
            .filter(need -> need.role() == FfvbRead.Role.SUPPLEMENT)
            .map(need -> need.target().scopeId())
            .collect(Collectors.toUnmodifiableSet());
    return new Group(
        page.reference(),
        List.copyOf(roles),
        List.copyOf(needs),
        points,
        available.get(targets.getFirst()).level());
  }

  private boolean blocked(Fact fact) {
    return occupied.contains(fact.target().scopeId())
        || reserved.contains(individual(fact.target()))
        || reserved.contains(alternative(fact));
  }

  private void register(Page page, UUID pool) {
    UUID previous = first.putIfAbsent(page, pool);
    if (previous != null && !previous.equals(pool)) {
      shared.add(page);
    }
  }

  private static Role role(Target target, Page page, boolean optional) {
    return new Role(
        target.scopeId(), target.kind(), target.sourceBindingId(), page.reference(), optional);
  }

  private static Page individual(Target target) {
    return new Page(target.sourceBindingId(), target.url().toString());
  }

  private static Page alternative(Fact fact) {
    return fact.sharedReference() == null
        ? individual(fact.target())
        : new Page(fact.target().sourceBindingId(), fact.sharedReference());
  }
}
