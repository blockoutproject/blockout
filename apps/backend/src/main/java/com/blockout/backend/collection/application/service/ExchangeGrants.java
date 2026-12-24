package com.blockout.backend.collection.application.service;

import static com.blockout.backend.collection.application.exception.CollectionConflictException.invalidContext;

import com.blockout.backend.collection.application.model.CollectionExchange.Grant;
import com.blockout.backend.collection.application.model.CollectionExchange.Held;
import com.blockout.backend.collection.application.model.CollectionExchange.Key;
import com.blockout.backend.collection.application.model.CollectionExchange.Request;
import com.blockout.backend.collection.application.model.CollectionExchange.Role;
import com.blockout.backend.collection.application.model.CollectionState.Control;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.StartCycle;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.sporting.application.model.SportingViews.CollectionSeasonView;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Assign exact, currently qualified roles under the caller's provider and control locks. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ExchangeGrants {
  private final CollectionStore store;
  private final CollectionFacts facts;
  private final Clock clock;

  public List<Grant> assign(
      Request request,
      UUID reservation,
      Control control,
      CollectionSeasonView season,
      AdmissionTiming timing) {
    Cycle primary = current(control.currentCycleId(), request.incarnationId());
    Cycle extra = current(control.currentFastCycleId(), request.incarnationId());
    if ((primary == null && extra == null)
        || (!control.enabled()
            && (primary == null || primary.mode() != CollectionModeEnum.INITIAL_IMPORT))) {
      throw invalidContext();
    }
    boolean periodic =
        season != null && (primary == null || primary.mode() == CollectionModeEnum.PERIODIC);
    // Historical imports can include pools outside the active catalogue. Club sheets are
    // seasonless.
    boolean recheck =
        season != null && (primary == null || primary.mode() != CollectionModeEnum.INITIAL_IMPORT);
    if (request.previousReservationId() != null) {
      return continueRead(request, reservation, control, season, primary, extra, recheck);
    }

    List<Role> roles = request.roles();
    String reference = roles.getFirst().reference();
    if (roles.stream().noneMatch(r -> !r.optional())
        || roles.stream().anyMatch(r -> !Objects.equals(reference, r.reference()))
        || (roles.size() > 1 && reference == null)) {
      throw invalidContext();
    }
    Set<UUID> scopes = roles.stream().map(Role::scopeId).collect(Collectors.toSet());
    Map<Key, Held> initial = available(primary, scopes, reference);
    Map<Key, Held> additional = available(extra, scopes, reference);
    boolean expanding =
        periodic
            && roles.stream()
                .anyMatch(
                    role ->
                        !role.optional()
                            && !pending(initial.get(new Key(role.scopeId(), role.kind()))));
    if (expanding) {
      timing.prepare();
      timing.selecting();
    } else {
      timing.alreadyAdmitted();
    }
    List<Target> current = recheck ? facts.resolve(control, season, roles) : List.of();
    List<Target> targets = periodic ? current : frozen(roles, initial, current);
    if (targets.size() != roles.size()
        || targets.stream().map(Key::new).distinct().count() != roles.size()) {
      throw invalidContext();
    }
    List<Grant> result = new ArrayList<>();
    Map<UUID, Long> orders = new HashMap<>();
    for (int i = 0; i < targets.size(); i++) {
      Target target = targets.get(i);
      Role role = roles.get(i);
      Key key = new Key(target);
      Held first = initial.get(key);
      boolean original = pending(first);
      boolean optional = role.optional() && !original;
      if (optional) {
        original =
            roles.stream()
                .anyMatch(
                    r ->
                        !r.optional()
                            && r.scopeId().equals(role.scopeId())
                            && pending(initial.get(new Key(r.scopeId(), r.kind()))));
      }
      if (!original && extra == null) {
        if (!periodic || request.followUpId() == null || primary == null) {
          throw invalidContext();
        }
        CollectionRevision.requireAdvance(control.revision());
        StartCycle command =
            new StartCycle(
                request.followUpId(),
                request.incarnationId(),
                control.id(),
                null,
                control.revision(),
                null,
                roles);
        extra =
            store.createCycle(command, CollectionModeEnum.PERIODIC, null, true, clock.instant());
        store.startFastControl(control, extra);
        store.discardCycle(control.currentFastCycleId());
      }
      Cycle owner = original ? primary : extra;
      Held previous = original ? first : additional.get(key);
      if (previous != null && !sameContext(previous.target(), target)) {
        throw invalidContext();
      }
      long order = orders.computeIfAbsent(owner.id(), store::nextReadOrdinal);
      Held held =
          new Held(
              owner.id(),
              target,
              previous == null || previous.additional(),
              reservation,
              order,
              optional,
              role.reference(),
              null);
      if (previous == null) {
        store.addGrant(held);
      } else {
        store.saveGrant(held);
      }
      result.add(new Grant(owner.id(), owner.cycleOrder(), order, target, optional));
    }
    if (expanding) {
      timing.selected();
    }
    return result;
  }

  private boolean pending(Held held) {
    return held != null && held.startedAt() == null && !held.additional();
  }

  private Cycle current(UUID id, UUID incarnation) {
    if (id == null) {
      return null;
    }
    return store
        .cycle(id)
        .filter(
            cycle ->
                cycle.state() == CollectionCycleStateEnum.RUNNING
                    && cycle.incarnationId().equals(incarnation))
        .orElse(null);
  }

  private Map<Key, Held> available(Cycle cycle, Set<UUID> scopes, String reference) {
    if (cycle == null) {
      return Map.of();
    }
    if (reference != null && store.reservedReference(cycle.id(), reference)) {
      throw invalidContext();
    }
    Map<Key, Held> roles = new HashMap<>();
    for (Held role : store.exchangeRoles(cycle.id(), scopes)) {
      if (role.reservationId() != null) {
        throw invalidContext();
      }
      roles.put(new Key(role.target()), role);
    }
    return roles;
  }

  /** A manual reread must retain both the frozen selection and its current qualification. */
  private List<Target> frozen(List<Role> roles, Map<Key, Held> initial, List<Target> current) {
    List<Target> targets = new ArrayList<>();
    for (int i = 0; i < roles.size(); i++) {
      Role role = roles.get(i);
      Held held = initial.get(new Key(role.scopeId(), role.kind()));
      if (!pending(held) || role.optional()) {
        throw invalidContext();
      }
      Target target = held.target();
      if (!Objects.equals(target.sourceBindingId(), role.sourceBindingId())
          || !Objects.equals(target.url(), role.reference())
          || (!current.isEmpty() && !sameContext(target, current.get(i)))) {
        throw invalidContext();
      }
      targets.add(target);
    }
    return targets;
  }

  private List<Grant> continueRead(
      Request request,
      UUID reservation,
      Control control,
      CollectionSeasonView season,
      Cycle primary,
      Cycle extra,
      boolean recheck) {
    List<Held> held = store.reservationRoles(request.previousReservationId());
    if (held.isEmpty() || held.stream().allMatch(Held::optional)) {
      throw invalidContext();
    }
    List<Role> roles =
        held.stream()
            .map(
                h ->
                    new Role(
                        h.target().scopeId(),
                        h.target().kind(),
                        h.target().sourceBindingId(),
                        h.reference(),
                        h.optional()))
            .toList();
    List<Target> current = recheck ? facts.resolve(control, season, roles) : List.of();
    List<Grant> grants = new ArrayList<>();
    for (int i = 0; i < held.size(); i++) {
      Held prior = held.get(i);
      Cycle owner = primary != null && primary.id().equals(prior.cycleId()) ? primary : extra;
      if (owner == null
          || !owner.id().equals(prior.cycleId())
          || (recheck && !sameContext(prior.target(), current.get(i)))) {
        throw invalidContext();
      }
      store.saveGrant(
          new Held(
              owner.id(),
              prior.target(),
              prior.additional(),
              reservation,
              prior.readOrdinal(),
              prior.optional(),
              prior.reference(),
              prior.startedAt()));
      grants.add(
          new Grant(
              owner.id(),
              owner.cycleOrder(),
              prior.readOrdinal(),
              prior.target(),
              prior.optional()));
    }
    return grants;
  }

  /** Requalification of a different alternative must not revoke the chosen individual reference. */
  private boolean sameContext(Target stored, Target current) {
    return Objects.equals(stored.sourceBindingId(), current.sourceBindingId())
        && Objects.equals(stored.url(), current.url())
        && Objects.equals(stored.poolReference(), current.poolReference())
        && Objects.equals(stored.tourReference(), current.tourReference())
        && Objects.equals(stored.groupReference(), current.groupReference())
        && Objects.equals(stored.divisionId(), current.divisionId())
        && stored.format() == current.format()
        && stored.gender() == current.gender();
  }
}
