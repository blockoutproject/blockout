package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectPassage;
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

/** The primary scope stays finite. Later grants never extend its completion conditions. */
@RequiredArgsConstructor
final class FfvbCycles {
  private final CollectorLifecycle lifecycle;
  private final CollectionBackend backend;
  private final CollectPassage passages;
  private final Clock clock;
  private final Map<UUID, Owner> owners = new HashMap<>();

  private record Publication(UUID binding, String reference, UUID standalone) {}

  private record Owner(
      AdmittedCycle context, PassageObservations observations, Set<Key> remaining) {}

  boolean owns(UUID cycle) {
    return cycle == null || owners.containsKey(cycle);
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
    Owner owner = new Owner(context, passages.observations(context), new HashSet<>());
    owners.put(context.getCycle().id(), owner);
    return owner;
  }

  /** Manual, initial and club work use the exact frozen references, once, in page order. */
  List<FfvbRead> frozen(ControlWork control, Instant now) {
    AdmittedCycle context =
        lifecycle.begin(control.id(), null, control.revision(), control.requestId(), null);
    Owner owner = register(context);

    Map<Publication, List<Need>> groups = new LinkedHashMap<>();
    long page = 0;
    CollectionBackend.TargetPage batch;
    do {
      batch = backend.targets(context.getCycle().id(), page++);
      for (Target target : batch.items()) {
        String reference = target.url() == null ? null : target.url().toString();
        boolean shared =
            reference != null
                && (target.kind() == CollectionTargetKindEnum.CALENDAR
                    || target.kind() == CollectionTargetKindEnum.STANDINGS);
        Publication publication =
            new Publication(target.sourceBindingId(), reference, shared ? null : target.scopeId());
        boolean discovery = target.kind() == CollectionTargetKindEnum.DISCOVERY;
        Need need =
            new Need(
                target,
                now,
                Duration.ofHours(discovery ? 6 : 24),
                discovery ? FfvbRead.Role.DISCOVERY : FfvbRead.Role.SUPPLEMENT,
                false);
        groups.computeIfAbsent(publication, ignored -> new ArrayList<>()).add(need);
      }
    } while (batch.hasNext());
    List<FfvbRead> proposed = new ArrayList<>();
    groups.forEach(
        (publication, needs) -> {
          List<Role> roles =
              needs.stream()
                  .map(Need::target)
                  .map(
                      target ->
                          new Role(
                              target.scopeId(),
                              target.kind(),
                              publication.binding(),
                              publication.reference(),
                              false))
                  .toList();
          roles.forEach(role -> owner.remaining().add(new Key(role)));
          String key =
              publication.reference() == null
                  ? publication.standalone().toString()
                  : publication.reference();
          proposed.add(
              new FfvbRead(control.id(), new Group(key, roles, List.copyOf(needs), Set.of())));
        });
    if (proposed.isEmpty()) {
      close(context.getCycle().id());
    }
    return proposed;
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
      try {
        lifecycle.complete(owner.context(), clock.instant());
      } finally {
        lifecycle.release(id);
      }
    }
  }

  /** Reconciliation owns unresolved work once this selector has given up its local rights. */
  void abandon() {
    owners.keySet().forEach(lifecycle::release);
    owners.clear();
  }
}
