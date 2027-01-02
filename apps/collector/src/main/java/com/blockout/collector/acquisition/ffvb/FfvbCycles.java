package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectPassage;
import com.blockout.collector.acquisition.application.CollectPassage.PassageOutcome;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.ControlWork;
import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Role;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.CollectorLifecycle.AdmittedCycle;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.ffvb.FfvbRead.Key;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Group;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Need;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** The primary scope stays finite. Later grants never extend its completion conditions. */
@RequiredArgsConstructor
final class FfvbCycles {
  private final CollectorLifecycle lifecycle;
  private final CollectionBackend backend;
  private final CollectPassage passages;
  private final Clock clock;
  private final Map<UUID, Owner> owners = new HashMap<>();

  private record Owner(
      AdmittedCycle context,
      PassageObservations observations,
      Set<Key> remaining,
      Timer.Sample duration) {}

  boolean owns(UUID cycle) {
    return cycle == null || owners.containsKey(cycle);
  }

  boolean ownsGrant(Grant grant) {
    Owner owner = owners.get(grant.cycleId());
    return owner != null && owner.context().getCycle().cycleOrder() == grant.cycleOrder();
  }

  boolean explicit(UUID cycle) {
    Owner owner = owners.get(cycle);
    return owner != null && owner.context().getCycle().mode() != CollectionModeEnum.PERIODIC;
  }

  boolean initial(UUID cycle) {
    Owner owner = owners.get(cycle);
    return owner != null && owner.context().getCycle().mode() == CollectionModeEnum.INITIAL_IMPORT;
  }

  PassageObservations observations(UUID id) {
    return owners.get(id).observations();
  }

  void begin(ControlWork control, List<Role> selection) {
    AdmittedCycle context =
        lifecycle.begin(control.id(), null, control.revision(), control.requestId(), selection);
    Owner owner = register(context);
    for (Role role : selection) {
      if (!role.optional()) {
        owner.remaining().add(new Key(role));
      }
    }
  }

  private Owner register(AdmittedCycle context) {
    Owner owner =
        new Owner(context, passages.observations(context), new HashSet<>(), Timer.start());
    owners.put(context.getCycle().id(), owner);
    return owner;
  }

  /** Manual, initial and club work use the exact frozen references, once, in page order. */
  List<FfvbRead> frozen(ControlWork control, Instant now) {
    AdmittedCycle context =
        lifecycle.begin(control.id(), null, control.revision(), control.requestId(), null);
    Owner owner = register(context);

    Map<UUID, List<Target>> byBinding = new LinkedHashMap<>();
    long page = 0;
    CollectionBackend.TargetPage batch;
    do {
      batch = backend.targets(context.getCycle().id(), page++);
      for (Target target : batch.items()) {
        byBinding
            .computeIfAbsent(target.sourceBindingId(), ignored -> new ArrayList<>())
            .add(target);
      }
    } while (batch.hasNext());

    List<FfvbRead> ready = new ArrayList<>();
    for (List<Target> targets : byBinding.values()) {
      Target menu =
          targets.stream()
              .filter(target -> target.kind() == CollectionTargetKindEnum.DISCOVERY)
              .findFirst()
              .orElse(null);
      if (menu == null) {
        ready.addAll(pages(owner, targets, now));
      } else {
        FfvbRead visit = frozenRead(owner, List.of(menu), now);
        targets.remove(menu);
        visit.afterMenu = targets;
        ready.add(visit);
      }
    }
    if (ready.isEmpty()) {
      close(context.getCycle().id());
    }
    return ready;
  }

  /** Only a reconciled catalogue establishes absence. An incomplete read keeps the frozen pools. */
  List<FfvbRead> afterMenu(FfvbRead menu, UUID cycle, @Nullable Set<UUID> present) {
    if (menu.afterMenu.isEmpty()) {
      return List.of();
    }
    if (present != null) {
      menu.afterMenu.removeIf(target -> !present.contains(target.poolId()));
    }
    return pages(owners.get(cycle), menu.afterMenu, menu.group.needs().getFirst().due());
  }

  private List<FfvbRead> pages(Owner owner, List<Target> targets, Instant now) {
    Map<String, List<Target>> pages = new LinkedHashMap<>();
    for (Target target : targets) {
      pages.computeIfAbsent(pageKey(target), ignored -> new ArrayList<>()).add(target);
    }
    return pages.values().stream().map(page -> frozenRead(owner, page, now)).toList();
  }

  // Club sheets have no page URL and require their own lookup.
  private static String pageKey(Target target) {
    return target.url() == null ? target.scopeId().toString() : target.url().toString();
  }

  private FfvbRead frozenRead(Owner owner, List<Target> targets, Instant due) {
    Target first = targets.getFirst();
    boolean menu = first.kind() == CollectionTargetKindEnum.DISCOVERY;
    String reference = first.url() == null ? null : first.url().toString();
    List<Role> roles = new ArrayList<>();
    List<Need> needs = new ArrayList<>();
    for (Target target : targets) {
      roles.add(
          new Role(target.scopeId(), target.kind(), target.sourceBindingId(), reference, false));
      owner.remaining().add(new Key(target));
      needs.add(
          new Need(
              target,
              due,
              menu ? FfvbSchedule.DISCOVERY_PERIOD : Duration.ofHours(24),
              menu ? FfvbRead.Role.DISCOVERY : FfvbRead.Role.SUPPLEMENT,
              false));
    }
    return new FfvbRead(
        owner.context().getCycle().controlId(),
        new Group(pageKey(first), List.copyOf(roles), List.copyOf(needs), Set.of(), null));
  }

  void assign(UUID control, List<Grant> grants) {
    for (Grant grant : grants) {
      Owner owner = owners.get(grant.cycleId());
      if (owner == null) {
        owner = register(lifecycle.followUp(control, grant));
      }
      if (!grant.optional()) {
        owner.remaining().add(new Key(grant.target()));
      }
    }
  }

  /** Close each owner on its own evidence, including a follow-up that finishes first. */
  void finished(List<Grant> grants) {
    for (Grant grant : grants) {
      Owner owner = owners.get(grant.cycleId());
      if (owner != null) {
        owner.remaining().remove(new Key(grant.target()));
        if (owner.remaining().isEmpty()) {
          close(grant.cycleId());
        }
      }
    }
  }

  void close(UUID id) {
    Owner owner = owners.remove(id);
    if (owner != null) {
      PassageOutcome outcome = PassageOutcome.FAILED;
      try {
        lifecycle.complete(owner.context(), clock.instant());
        outcome = PassageOutcome.COMPLETED;
      } catch (RuntimeException failure) {
        outcome = PassageOutcome.failure(failure);
        throw failure;
      } finally {
        lifecycle.release(id);
        passages.recordDuration(owner.context(), owner.duration(), outcome);
      }
    }
  }

  /** Reconciliation owns unresolved work once this selector has given up its local rights. */
  void abandon(@Nullable UUID control, PassageOutcome outcome) {
    owners
        .values()
        .removeIf(
            owner -> {
              CollectionBackend.Cycle cycle = owner.context().getCycle();
              if (control != null && !control.equals(cycle.controlId())) {
                return false;
              }
              lifecycle.release(cycle.id());
              passages.recordDuration(owner.context(), owner.duration(), outcome);
              return true;
            });
  }
}
