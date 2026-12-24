package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionState.Admission;
import com.blockout.backend.collection.application.model.CollectionState.Control;
import com.blockout.backend.collection.application.model.CollectionState.ControlScope;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.model.CollectionState.StartCycle;
import com.blockout.backend.collection.application.model.CollectionWorkMapper;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.backend.generated.ingestion.model.SourceValidationStateEnum;
import com.blockout.backend.sporting.application.model.SportingViews.CollectionSeasonView;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Short admission transactions freeze authorized work; no provider request runs under these locks.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AdmitCollectionCycle {
  private final CollectionStore store;
  private final CollectionWorkMapper mapper;
  private final CollectorRuntimeAccess runtimeAccess;
  private final ChangeCollectionSeasons seasons;
  private final FreezeCollectionTargets selection;
  private final CollectionFacts facts;
  private final Clock clock;
  private final MeterRegistry meters;

  /**
   * Commits RUNNING before returning a context; duplicate identity cannot widen its admitted
   * purpose.
   *
   * @param command exactly one control or candidate and the revision read before admission
   * @return newly created or identical retained context
   * @throws CollectionConflictException for stale configuration, lifecycle or competing work
   */
  @Transactional
  public Admission admit(StartCycle command) {
    if ((command.controlId() == null) == (command.sourceBindingId() == null)
        || (command.selection() != null
            && (command.controlId() == null
                || command.selection().isEmpty()
                || command.selection().stream().anyMatch(Objects::isNull)))) {
      throw CollectionConflictException.invalidContext();
    }
    try (GuardTiming guards = new GuardTiming()) {
      runtimeAccess.requireCurrent(command.incarnationId());
      ControlScope scope = requiredScope(command);
      Optional<Cycle> existing = store.cycle(command.cycleId());
      if (existing.isPresent()) {
        Cycle cycle = existing.orElseThrow();
        if (!Objects.equals(cycle.controlId(), command.controlId())
            || !Objects.equals(cycle.sourceBindingId(), command.sourceBindingId())
            || !cycle.incarnationId().equals(command.incarnationId())
            || cycle.revision() != command.revision()
            || !Objects.equals(cycle.requestId(), command.requestId())) {
          throw CollectionConflictException.invalidContext();
        }
        if (command.selection() != null) {
          facts.requireSameSelection(cycle.id(), command.selection());
        }
        if (cycle.candidate() != null) {
          guards.family = cycle.candidate().provider().getValue();
        }
        guards.recordSuccess();
        return new Admission(cycle, false);
      }
      return command.controlId() == null
          ? admitValidation(command, guards)
          : admitControl(command, scope, guards);
    }
  }

  /** The same selection rule applies to admission and replay of an existing passage. */
  private ControlScope requiredScope(StartCycle command) {
    if (command.controlId() == null) {
      return null;
    }
    ControlScope scope = store.controlScope(command.controlId());
    boolean needsSelection =
        command.requestId() == null && scope.seasonId() != null && requiresGrant(scope);
    if (needsSelection != (command.selection() != null)) {
      throw CollectionConflictException.invalidContext();
    }
    return scope;
  }

  /** A frozen explicit selection is not evidence that a provider transfer started. */
  private boolean requiresGrant(ControlScope scope) {
    return scope.exchangeProvider() != null
        && CompetitionPolicy.forProvider(scope.exchangeProvider()).collectorSelected();
  }

  /**
   * Admits one exact pending validation.
   *
   * @param command current pending validation
   * @param guards elapsed admission guard acquisition
   * @return one admitted exact candidate, without collection mode or sporting targets
   */
  private Admission admitValidation(StartCycle command, GuardTiming guards) {
    if (command.requestId() != null) {
      throw CollectionConflictException.invalidContext();
    }
    CollectionSeasonView season =
        seasons.lockCollectionState(store.sourceSeason(command.sourceBindingId()));
    Source source = store.lockSource(command.sourceBindingId());
    guards.family = source.provider().getValue();
    CollectionRevision.requireRevision(command.revision(), source.revision());
    if (season.collectionState() == CollectionSeasonStateEnum.CLOSED
        || source.locked()
        || source.validationState() != SourceValidationStateEnum.PENDING
        || source.candidateUrl() == null
        || source.currentCycleId() != null) {
      throw CollectionConflictException.invalidContext();
    }
    guards.recordSuccess();
    Cycle cycle =
        store.createCycle(
            command, null, mapper.toCandidate(source, season), false, clock.instant());
    store.setValidationCycle(source, cycle.id());
    return new Admission(cycle, true);
  }

  /**
   * Consumes pending intent while freezing its authorized scope.
   *
   * @param command control admission after its runtime has been fenced
   * @param scope control identity validated against the command purpose
   * @param guards elapsed admission guard acquisition
   * @return immutable admitted scope; pending intent is consumed atomically
   */
  private Admission admitControl(StartCycle command, ControlScope scope, GuardTiming guards) {
    guards.family = scope.family().getValue();
    CollectionSeasonView season =
        scope.seasonId() == null ? null : seasons.lockCollectionStateForShare(scope.seasonId());
    Control control = store.lockControl(command.controlId());
    CollectionRevision.requireRevision(command.revision(), control.revision());
    if (!Objects.equals(command.requestId(), control.requestId())) {
      throw CollectionConflictException.invalidContext();
    }
    CollectionModeEnum mode =
        control.requestId() == null ? CollectionModeEnum.PERIODIC : control.requestedMode();
    Cycle previousFast = retainedCycle(control.currentFastCycleId());
    if (mode == null
        || isRunning(previousFast)
        || (season != null && season.collectionState() == CollectionSeasonStateEnum.CLOSED)
        || (mode != CollectionModeEnum.INITIAL_IMPORT && !control.enabled())
        || (mode == CollectionModeEnum.MANUAL && !CollectionLifecycle.activeOrSeasonless(season))
        || (mode == CollectionModeEnum.INITIAL_IMPORT
            && (season == null
                || season.collectionState() != CollectionSeasonStateEnum.PREPARING
                || control.sourceBindingIds().isEmpty()))) {
      throw CollectionConflictException.invalidContext();
    }
    CollectionRevision.requireAdvance(control.revision());
    Cycle previous = retainedCycle(control.currentCycleId());
    boolean overlapping = isRunning(previous);
    if (overlapping
        && (command.selection() != null
            || mode != CollectionModeEnum.PERIODIC
            || previous.mode() != CollectionModeEnum.PERIODIC
            || control.competitionProvider() == null
            || season == null
            || season.collectionState() != CollectionSeasonStateEnum.ACTIVE)) {
      throw CollectionConflictException.invalidContext();
    }

    guards.recordSuccess();
    Timer.Sample preparation = Timer.start(meters);
    try {
      Cycle cycle = store.createCycle(command, mode, null, requiresGrant(scope), clock.instant());
      if (overlapping) {
        timeTargetSelection(
            guards.family, () -> selection.freezeFollowUp(cycle, control, season, previous));
        store.startFastControl(control, cycle);
        store.discardCycle(control.currentFastCycleId());
        return new Admission(cycle, true);
      }
      if (command.selection() == null) {
        timeTargetSelection(
            guards.family, () -> selection.freeze(cycle, control, season, previous, previousFast));
      } else {
        timeTargetSelection(
            guards.family, () -> facts.freeze(cycle, control, season, command.selection()));
      }
      if (mode == CollectionModeEnum.INITIAL_IMPORT && !control.scopeIds().isEmpty()) {
        Set<UUID> selected = new HashSet<>();
        for (int page = 0; ; page++) {
          com.blockout.backend.collection.application.model.CollectionState.SnapshotPage targets =
              store.targets(cycle.id(), page, 200);
          targets.items().forEach(target -> selected.add(target.scopeId()));
          if (!targets.hasNext()) {
            break;
          }
        }
        if (!selected.containsAll(control.scopeIds())) {
          throw CollectionConflictException.invalidContext();
        }
      }
      store.startControl(control, cycle);
      store.discardCycle(control.currentCycleId());
      store.discardCycle(control.currentFastCycleId());
      return new Admission(cycle, true);
    } finally {
      timeTransactionCompletion(preparation, guards.family);
    }
  }

  private void timeTargetSelection(String family, Runnable selectTargets) {
    Timer.Sample sample = Timer.start(meters);
    boolean completed = false;
    try {
      selectTargets.run();
      completed = true;
    } finally {
      record(sample, "target_selection", family, completed);
    }
  }

  private void timeTransactionCompletion(Timer.Sample preparation, String family) {
    Timer.Sample completion = Timer.start(meters);
    // Hibernate can defer snapshot inserts until the admission transaction commits.
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCompletion(int status) {
            boolean committed = status == STATUS_COMMITTED;
            record(preparation, "target_preparation", family, committed);
            record(completion, "transaction_completion", family, committed);
          }
        });
  }

  private void record(Timer.Sample sample, String phase, String family, boolean success) {
    try {
      sample.stop(
          meters.timer(
              "collection.admission.duration",
              "phase",
              phase,
              "family",
              family,
              "outcome",
              success ? "success" : "failed"));
    } catch (RuntimeException failure) {
      log.atWarn()
          .addKeyValue("operation", "collection_admission_timing")
          .addKeyValue("phase", phase)
          .addKeyValue("outcome", "unavailable")
          .addKeyValue("error.type", failure.getClass().getName())
          .log("Collection admission timing is unavailable");
    }
  }

  private final class GuardTiming implements AutoCloseable {
    private final Timer.Sample sample = Timer.start(meters);
    private String family = "unknown";
    private boolean succeeded;

    private void recordSuccess() {
      succeeded = true;
      record(sample, "guard_acquisition", family, true);
    }

    @Override
    public void close() {
      if (!succeeded) {
        record(sample, "guard_acquisition", family, false);
      }
    }
  }

  private Cycle retainedCycle(UUID id) {
    return id == null ? null : store.cycle(id).orElse(null);
  }

  private boolean isRunning(Cycle cycle) {
    return cycle != null && cycle.state() == CollectionCycleStateEnum.RUNNING;
  }
}
