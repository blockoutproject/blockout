package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionState.Control;
import com.blockout.backend.collection.application.model.CollectionState.ControlScope;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.FfvbRole;
import com.blockout.backend.collection.application.model.CollectionState.StartCycle;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.service.FfvbCollectionPolicy.Role;
import com.blockout.backend.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.sporting.application.model.SportingViews.CollectionSeasonView;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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

/** Assigns a selected FFVB page to its exact owners inside the physical reservation transaction. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class FfvbRoleGrants {
  private final CollectionStore store;
  private final ChangeCollectionSeasons seasons;
  private final CollectorRuntimeAccess runtime;
  private final FreezeCollectionTargets selection;
  private final FfvbRetries retries;
  private final Clock clock;

  /**
   * The ordinal belongs to the observation. A continuation changes only its transport reservation.
   */
  public record Grant(
      UUID cycleId, long cycleOrder, long readOrdinal, Target target, boolean optional) {}

  private static final Set<CollectionTargetKindEnum> KINDS =
      Set.of(
          CollectionTargetKindEnum.DISCOVERY,
          CollectionTargetKindEnum.CALENDAR,
          CollectionTargetKindEnum.STANDINGS,
          CollectionTargetKindEnum.CLUB_SHEET);

  /** The control is locked and the caller has re-evaluated the proposed group at this revision. */
  public List<Grant> grant(
      Control control,
      UUID incarnationId,
      UUID followUpId,
      List<Target> selected,
      Set<Target> optional,
      UUID reservationId) {
    Cycle primary = running(control.currentCycleId(), incarnationId);
    Cycle followUp = running(control.currentFastCycleId(), incarnationId);
    if ((primary == null && followUp == null)
        || selected.isEmpty()
        || !selected.containsAll(optional)
        || optional.size() == selected.size()) {
      throw CollectionConflictException.invalidContext();
    }
    List<FfvbRole> initial = roles(primary);
    List<FfvbRole> additional = roles(followUp);
    // The existing target-only client opens fixed batches. They convey no dispatch authority.
    if (additional.stream().anyMatch(role -> !role.dispatchOnly())) {
      throw CollectionConflictException.invalidContext();
    }
    Set<Role> pending = pending(primary);
    Map<Role, FfvbRole> original = byKey(initial);
    Map<Role, FfvbRole> extra = byKey(additional);
    Reservations occupied = new Reservations();
    initial.forEach(occupied::add);
    additional.forEach(occupied::add);
    // The counterpart of an optional role was checked against the exact page by FfvbSelection.
    Set<UUID> primaryScopes =
        selected.stream()
            .filter(target -> !optional.contains(target))
            .filter(target -> pending.contains(new Role(target)))
            .map(Target::scopeId)
            .collect(Collectors.toSet());
    Set<Role> assigned = new HashSet<>();
    List<Grant> grants = new ArrayList<>();
    long initialOrder = nextOrder(initial);
    long extraOrder = nextOrder(additional);
    for (Target target : selected) {
      Role key = new Role(target);
      if (!assigned.add(key) || occupied.contains(target)) {
        throw CollectionConflictException.invalidContext();
      }
      boolean conditional = optional.contains(target);
      boolean primaryRole =
          conditional ? primaryScopes.contains(target.scopeId()) : pending.contains(key);
      if (!primaryRole && followUp == null) {
        followUp = openFollowUp(control, incarnationId, followUpId, primary);
      }
      Cycle owner = primaryRole ? primary : followUp;
      FfvbRole existing = (primaryRole ? original : extra).get(key);
      if (existing != null && !sameContext(existing.target(), target)) {
        throw CollectionConflictException.invalidContext();
      }
      long order = primaryRole ? initialOrder : extraOrder;
      Target retained = existing == null ? target : existing.target();
      boolean alias =
          retained.aliasUrl() != null && !Objects.equals(forRead(retained).url(), target.url());
      FfvbRole role =
          new FfvbRole(
              owner.id(),
              retained,
              existing == null || existing.dispatchOnly(),
              reservationId,
              order,
              conditional,
              alias,
              null);
      store.saveFfvbGrant(role);
      grants.add(grant(owner, role));
    }
    return grants;
  }

  private Cycle openFollowUp(Control control, UUID incarnation, UUID id, Cycle primary) {
    if (primary == null
        || primary.mode() != CollectionModeEnum.PERIODIC
        || control.family() != CollectionFamilyEnum.FFVB
        || id == null) {
      throw CollectionConflictException.invalidContext();
    }
    CollectionRevision.requireAdvance(control.revision());
    StartCycle command =
        new StartCycle(id, incarnation, control.id(), null, control.revision(), null);
    Cycle created = store.createCycle(command, CollectionModeEnum.PERIODIC, null, clock.instant());
    store.startFastControl(control, created);
    store.discardCycle(control.currentFastCycleId());
    return created;
  }

  private Cycle running(UUID id, UUID incarnation) {
    if (id == null) {
      return null;
    }
    return store
        .cycle(id)
        .filter(
            cycle ->
                cycle.state() == CollectionCycleStateEnum.RUNNING
                    && incarnation.equals(cycle.incarnationId()))
        .orElse(null);
  }

  private Set<Role> pending(Cycle cycle) {
    if (cycle == null) {
      return Set.of();
    }
    return store.unfinishedPublicationTargets(cycle, KINDS).stream()
        .map(role -> new Role(role.scopeId(), role.kind()))
        .collect(Collectors.toSet());
  }

  private List<FfvbRole> roles(Cycle cycle) {
    return cycle == null ? List.of() : store.ffvbRoles(cycle.id());
  }

  private static Map<Role, FfvbRole> byKey(List<FfvbRole> roles) {
    Map<Role, FfvbRole> byKey = new HashMap<>();
    roles.forEach(role -> byKey.put(new Role(role.target()), role));
    return byKey;
  }

  private static long nextOrder(List<FfvbRole> roles) {
    long last =
        roles.stream()
            .map(FfvbRole::grantOrdinal)
            .filter(Objects::nonNull)
            .mapToLong(Long::longValue)
            .max()
            .orElse(0);
    CollectionRevision.requireAdvance(last);
    return last + 1;
  }

  /** The role and both known URLs are busy while its mandatory supplement is outstanding. */
  static final class Reservations {
    private final Set<Role> roles = new HashSet<>();
    private final Set<String> pages = new HashSet<>();

    void add(FfvbRole role) {
      if (role.reservationId() == null) {
        return;
      }
      Target read = forRead(role.target());
      roles.add(new Role(read));
      if (read.url() != null) {
        pages.add(read.url());
      }
      if (read.aliasUrl() != null) {
        pages.add(read.aliasUrl());
      }
    }

    boolean contains(Target target) {
      if (roles.isEmpty()) {
        return false;
      }
      Target read = forRead(target);
      return roles.contains(new Role(read))
          || pages.contains(read.url())
          || pages.contains(read.aliasUrl());
    }
  }

  /** A shared link can be the elected page or the alternate of the individual reference. */
  static Target forRead(Target target) {
    Target read = SourceReference.forRead(target);
    if (target.aliasUrl() == null) {
      return read;
    }
    return read.toBuilder()
        .aliasUrl(FfvbCollectionPolicy.INSTANCE.publication(target.aliasUrl()).toString())
        .build();
  }

  static boolean sameContext(Target current, Target proposed) {
    if (proposed == null) {
      return false;
    }
    Target previous = forRead(current);
    Target requested = forRead(proposed);
    boolean sameLinks =
        (Objects.equals(previous.url(), requested.url())
                && Objects.equals(previous.aliasUrl(), requested.aliasUrl()))
            || (previous.aliasUrl() != null
                && previous.aliasUrl().equals(requested.url())
                && previous.url().equals(requested.aliasUrl()));
    return sameLinks
        && current.kind() == proposed.kind()
        && current.scopeId().equals(proposed.scopeId())
        && Objects.equals(current.sourceBindingId(), proposed.sourceBindingId())
        && Objects.equals(current.divisionId(), proposed.divisionId())
        && Objects.equals(current.competitionReference(), proposed.competitionReference())
        && Objects.equals(current.tourReference(), proposed.tourReference())
        && Objects.equals(current.groupReference(), proposed.groupReference())
        && Objects.equals(current.poolReference(), proposed.poolReference())
        && Objects.equals(current.packReference(), proposed.packReference())
        && Objects.equals(current.clubReference(), proposed.clubReference())
        && Objects.equals(current.organizerReference(), proposed.organizerReference())
        && Objects.equals(current.seasonLabel(), proposed.seasonLabel())
        && current.format() == proposed.format()
        && current.gender() == proposed.gender();
  }

  /** Explicit selections remain fixed, while committed exchanges are excluded from new choices. */
  List<Target> unserved(Control control, CollectionSeasonView season, Cycle cycle) {
    Set<Role> pending = pending(cycle);
    List<FfvbRole> roles = roles(cycle);
    Reservations occupied = new Reservations();
    roles.forEach(occupied::add);
    List<Target> selected =
        roles.stream()
            .filter(role -> !role.dispatchOnly())
            .map(FfvbRole::target)
            .filter(target -> pending.contains(new Role(target)) && !occupied.contains(target))
            .filter(
                target ->
                    target.poolId() == null
                        || !pending.contains(
                            new Role(target.sourceBindingId(), CollectionTargetKindEnum.DISCOVERY)))
            .map(FfvbRoleGrants::forRead)
            .toList();
    if (season == null) {
      return selected;
    }
    Map<Role, Target> current = selection.ffvbReferences(control, season, cycle, selected);
    return selected.stream()
        .filter(target -> sameContext(target, current.get(new Role(target))))
        .toList();
  }

  /** Fresh control and source authority are required even when reusing the original read order. */
  public List<Grant> continueRead(
      UUID previousReservationId,
      UUID reservationId,
      UUID controlId,
      long revision,
      UUID incarnationId) {
    runtime.requireCurrent(incarnationId);
    ControlScope scope = store.controlScope(controlId);
    CollectionSeasonView season =
        scope.seasonId() == null ? null : seasons.lockCollectionStateForShare(scope.seasonId());
    Control control = store.lockControl(controlId);
    CollectionRevision.requireRevision(revision, control.revision());
    List<FfvbRole> retained = store.ffvbReservation(previousReservationId);
    CollectionLifecycle.requireOpen(season);
    List<Target> required =
        retained.stream().filter(role -> !role.optional()).map(FfvbRole::target).toList();
    Instant now = clock.instant();
    if (required.isEmpty()
        || retries.deadlines(required).values().stream().anyMatch(at -> at.isAfter(now))) {
      throw CollectionConflictException.invalidContext();
    }
    Map<UUID, Cycle> owners =
        store.cycles(retained.stream().map(FfvbRole::cycleId).distinct().toList());
    Map<Role, Target> current =
        season == null
            ? Map.of()
            : selection.ffvbReferences(
                control,
                season,
                owners.get(retained.getFirst().cycleId()),
                retained.stream().map(FfvbRole::target).toList());
    List<Grant> grants = new ArrayList<>();
    for (FfvbRole role : retained) {
      Cycle owner = owners.get(role.cycleId());
      if (owner == null
          || !owner.controlId().equals(controlId)
          || (!owner.id().equals(control.currentCycleId())
              && !owner.id().equals(control.currentFastCycleId()))
          || !owner.incarnationId().equals(incarnationId)
          || owner.state() != CollectionCycleStateEnum.RUNNING
          || role.startedAt() == null
          || !ReadFfvbDemand.eligible(control, owner)
          || (season != null
              && !sameContext(role.target(), current.get(new Role(role.target()))))) {
        throw CollectionConflictException.invalidContext();
      }
      update(role, reservationId, role.startedAt());
      grants.add(grant(owner, role));
    }
    return grants;
  }

  private static Grant grant(Cycle owner, FfvbRole role) {
    Target read = forRead(role.target());
    if (role.aliasSelected()) {
      read = read.toBuilder().url(read.aliasUrl()).aliasUrl(read.url()).build();
    }
    return new Grant(owner.id(), owner.cycleOrder(), role.grantOrdinal(), read, role.optional());
  }

  public void started(UUID reservationId, Instant startedAt) {
    for (FfvbRole role : store.ffvbReservation(reservationId)) {
      if (role.startedAt() == null) {
        update(role, reservationId, startedAt);
      }
    }
  }

  public void release(UUID reservationId) {
    for (FfvbRole role : store.ffvbReservation(reservationId)) {
      // A refused supplement preserves the page until the collector reports its usable rows.
      if (role.startedAt() == null) {
        update(role, null, null);
      }
    }
  }

  public void release(UUID reservationId, Set<UUID> optionalUnused) {
    for (FfvbRole role : store.ffvbReservation(reservationId)) {
      if (role.optional() && optionalUnused.contains(role.target().scopeId())) {
        update(role, null, null);
      }
    }
  }

  private void update(FfvbRole role, UUID reservationId, Instant startedAt) {
    store.saveFfvbGrant(
        new FfvbRole(
            role.cycleId(),
            role.target(),
            role.dispatchOnly(),
            reservationId,
            role.grantOrdinal(),
            role.optional(),
            role.aliasSelected(),
            startedAt));
  }
}
