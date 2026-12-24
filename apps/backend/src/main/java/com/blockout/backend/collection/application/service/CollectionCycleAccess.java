package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.exception.CollectionNotFoundException;
import com.blockout.backend.collection.application.model.CollectionStageMapper;
import com.blockout.backend.collection.application.model.CollectionState.ControlScope;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.CycleScope;
import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import com.blockout.backend.sporting.application.service.ReadSportingAcquisition;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Checks exact admitted scopes under transaction locks retained by the caller. */
@Service
@RequiredArgsConstructor
public class CollectionCycleAccess {
  private final CollectionStore store;
  private final CollectorRuntimeAccess runtimeAccess;
  private final ChangeCollectionSeasons seasons;
  private final ReadSportingAcquisition acquisitionReads;
  private final CollectionStageMapper stages;

  /** The authorized scope and the cycle already read under the caller's transaction fence. */
  public record AdmittedScope<T>(Cycle cycle, T scope) {}

  /**
   * Authorizes source artwork only through an existing admitted calendar membership. The sporting
   * owner supplies retained pool identities; this method acquires the runtime, season, control and
   * cycle locks before any sporting root or account lock, and holds them through commit. Parent
   * resolution shares the result-recording query and does not load one target per pool.
   *
   * @param id current cycle
   * @param poolIds memberships read by the sporting owner, never supplied by the HTTP caller
   * @return locked cycle and exact admitted parent-calendar capability
   * @throws CollectionConflictException when the cycle is obsolete, terminal or candidate-only, or
   *     none of these memberships is admitted
   * @throws CollectionNotFoundException when the retained cycle is unknown
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public AdmittedScope<Target> requireTeamLogo(UUID id, List<UUID> poolIds) {
    Cycle cycle = requireRunningControl(id);
    return new AdmittedScope<>(cycle, teamLogoTarget(id, poolIds));
  }

  /**
   * Authorizes an existing match through its exact detail role or its admitted parent calendar.
   *
   * @param id current cycle
   * @param matchId known match identity resolved by the sporting owner
   * @param poolId immutable owning pool resolved by the sporting owner
   * @param readOrdinal order of the observation within the admitted cycle
   * @return locked cycle and frozen detail or parent calendar context
   * @throws CollectionConflictException when the cycle is obsolete, terminal or candidate-only, or
   *     neither the match detail nor its parent calendar is admitted
   * @throws CollectionNotFoundException when the retained cycle is unknown
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public AdmittedScope<Target> requireDetail(UUID id, UUID matchId, UUID poolId, long readOrdinal) {
    Cycle cycle = requireRunningControl(id);
    Target target = detailTarget(id, matchId, () -> Optional.of(poolId));
    store.requireRead(cycle, target, readOrdinal);
    return new AdmittedScope<>(cycle, target);
  }

  /**
   * Grants one sporting read of the accepted match reference in the current transaction's cycle.
   * The acknowledgement carries the grant without changing the frozen selection.
   *
   * @param admission context already locked for the committed sporting change
   * @param matchId accepted match identity
   * @param poolId accepted match's owning pool
   * @param qualifiedUrl accepted match detail reference
   * @return the admitted reference, or null when the admitted work grants no follow-up
   */
  public URI admitSportingFollowUp(
      AdmittedScope<Target> admission, UUID matchId, UUID poolId, URI qualifiedUrl) {
    Target scope = admission.scope();
    if (admission.cycle().mode() == CollectionModeEnum.INITIAL_IMPORT
        || scope.provider() == null
        || !poolId.equals(scope.poolId())) {
      return null;
    }
    return CompetitionPolicy.forProvider(scope.provider())
        .sportingFollowUp(scope, matchId, qualifiedUrl);
  }

  /**
   * Resolves an admitted catalog's canonical source under the admitted write fence.
   *
   * @param id current control cycle
   * @param sourceId exact source-season binding
   * @param readOrdinal order of the observation within the admitted cycle
   * @return locked cycle and current source identity
   * @throws CollectionConflictException when the cycle is not an active control, catalog discovery
   *     is outside its admitted scope, or the source binding is absent
   * @throws CollectionNotFoundException when the retained cycle is unknown
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public AdmittedScope<Source> requireCatalogSource(UUID id, UUID sourceId, long readOrdinal) {
    Cycle cycle = requireRunningControl(id);
    store.requireRead(
        cycle, exactTarget(id, sourceId, CollectionTargetKindEnum.DISCOVERY), readOrdinal);
    Source source = store.source(sourceId).orElseThrow(CollectionConflictException::invalidContext);
    return new AdmittedScope<>(cycle, source);
  }

  /**
   * Authorizes one exact sporting role under the admitted write fence through commit.
   *
   * @param id current control cycle
   * @param scopeId addressed source or pool identity
   * @param kind required acquisition role
   * @param readOrdinal order of the observation within the admitted cycle
   * @return locked cycle and frozen admitted target
   * @throws CollectionConflictException when the cycle is not an active control or the exact
   *     scope/role was not admitted
   * @throws CollectionNotFoundException when the retained cycle is unknown
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public AdmittedScope<Target> requireTarget(
      UUID id, UUID scopeId, CollectionTargetKindEnum kind, long readOrdinal) {
    Cycle cycle = requireRunningControl(id);
    Target target = exactTarget(id, scopeId, kind);
    store.requireRead(cycle, target, readOrdinal);
    return new AdmittedScope<>(cycle, target);
  }

  /** Resolves result attribution under the exclusive passage lock held by the result writer. */
  Target resultTarget(Cycle cycle, UUID scopeId, CollectionStageEnum stage) {
    UUID id = cycle.id();
    return switch (stage) {
      case LOGO -> teamLogoTarget(id, acquisitionReads.teamPools(scopeId));
      case DETAILS -> detailTarget(id, scopeId, () -> acquisitionReads.matchPoolId(scopeId));
      default -> exactTarget(id, scopeId, stages.toTargetKind(stage));
    };
  }

  private Target exactTarget(UUID id, UUID scopeId, CollectionTargetKindEnum kind) {
    return store.target(id, scopeId, kind).orElseThrow(CollectionConflictException::invalidContext);
  }

  private Target teamLogoTarget(UUID id, List<UUID> poolIds) {
    return store
        .firstTarget(id, poolIds, CollectionTargetKindEnum.CALENDAR)
        .orElseThrow(CollectionConflictException::invalidContext);
  }

  private Target detailTarget(UUID id, UUID matchId, Supplier<Optional<UUID>> parentPool) {
    return store
        .target(id, matchId, CollectionTargetKindEnum.DETAILS)
        .or(
            () ->
                parentPool
                    .get()
                    .flatMap(pool -> store.target(id, pool, CollectionTargetKindEnum.CALENDAR)))
        .orElseThrow(CollectionConflictException::invalidContext);
  }

  /**
   * Locks a control passage for result recording or idempotent completion.
   *
   * @param id retained control context
   * @return exclusively locked current cycle, possibly already completed, and its control scope
   * @throws CollectionConflictException for candidate or superseded context
   * @throws CollectionNotFoundException when the retained cycle is unknown
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public AdmittedScope<ControlScope> lockControlPassage(UUID id) {
    UUID controlId = requireCurrentControlCycle(id).controlId();
    ControlScope control = lockControlForCycle(controlId);
    return new AdmittedScope<>(store.lockCycleForUpdate(id), control);
  }

  private ControlScope lockControlForCycle(UUID controlId) {
    ControlScope control = lockControlSeason(controlId);
    store.lockControlRow(controlId);
    return control;
  }

  /**
   * Exclusively locks either admitted purpose under its exact current runtime and season.
   *
   * @param id retained cycle
   * @param incarnationId runtime supplied by the caller
   * @return the locked control or validation context, including a recorded terminal outcome
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public Cycle lockForInterruption(UUID id, UUID incarnationId) {
    runtimeAccess.requireCurrent(incarnationId);
    CycleScope scope = store.cycleScope(id);
    if (!incarnationId.equals(scope.incarnationId())) {
      throw CollectionConflictException.invalidContext();
    }
    if (scope.controlId() == null) {
      seasons.lockCollectionState(store.sourceSeason(scope.sourceBindingId()));
    } else {
      lockControlForCycle(scope.controlId());
    }
    return store.lockCycleForUpdate(id);
  }

  private ControlScope lockControlSeason(UUID controlId) {
    ControlScope control = store.controlScope(controlId);
    if (control.seasonId() != null) {
      seasons.lockShared(control.seasonId());
    }
    return control;
  }

  private CycleScope requireCurrentControlCycle(UUID id) {
    CycleScope scope = store.cycleScope(id);
    runtimeAccess.requireCurrent(scope.incarnationId());
    if (scope.controlId() == null) {
      throw CollectionConflictException.invalidContext();
    }
    return scope;
  }

  /**
   * Protects a frozen target read with the runtime and exact cycle locks.
   *
   * @param id admitted control cycle whose targets remain readable after season closure
   */
  @Transactional(propagation = Propagation.MANDATORY)
  void requireReadableTargets(UUID id) {
    store.controlScope(requireCurrentControlCycle(id).controlId());
    lockRunningCycle(id);
  }

  /**
   * Supplies a transaction-held running capability for sporting writes.
   *
   * @param id admitted cycle; caller must invoke this before taking domain/account locks
   * @return running control context; validation contexts cannot authorize sporting writes
   * @throws CollectionConflictException for completed, superseded or candidate-only context
   * @throws CollectionNotFoundException when the retained cycle is unknown
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public Cycle requireRunningControl(UUID id) {
    UUID controlId = requireCurrentControlCycle(id).controlId();
    if (lockControlSeason(controlId).seasonId() != null) {
      store.lockControlRow(controlId);
    }
    return lockRunningCycle(id);
  }

  private Cycle lockRunningCycle(UUID id) {
    Cycle cycle = store.lockCycle(id);
    if (cycle.state() != CollectionCycleStateEnum.RUNNING) {
      throw CollectionConflictException.invalidContext();
    }
    return cycle;
  }
}
