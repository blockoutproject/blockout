package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionResult;
import com.blockout.backend.collection.application.model.CollectionState;
import com.blockout.backend.collection.application.model.CollectionState.ControlScope;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.InitialCoverage;
import com.blockout.backend.collection.application.model.RecordCollectionResult;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.service.CollectionCycleAccess.AdmittedScope;
import com.blockout.backend.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Independent current results, serialized with completion under the existing runtime fence. */
@Service
@RequiredArgsConstructor
public class RecordCollectionResults {
  private final CollectionStore store;
  private final CollectionCycleAccess cycleAccess;
  private final ApplicationEventPublisher events;
  private final FfvbPublicationEvidence publications;

  /**
   * Accepts scoped evidence for the current projection and the exact passage's completion.
   *
   * @param cycleId admitted control passage
   * @param command validated operational evidence
   * @return the still-running context
   * @throws CollectionConflictException if the scope or passage is not authorized
   */
  @Transactional
  public CollectionState.Cycle record(UUID cycleId, RecordCollectionResult command) {
    AdmittedScope<ControlScope> passage = cycleAccess.lockControlPassage(cycleId);
    CollectionState.Cycle cycle = passage.cycle();
    if (cycle.state() != CollectionCycleStateEnum.RUNNING) {
      throw CollectionConflictException.invalidContext();
    }
    Target target = cycleAccess.resultTarget(cycle, command.scopeId(), command.stage());
    ControlScope control = passage.scope();
    CollectionResult previous =
        store
            .result(cycle.controlId(), command.scopeId(), command.stage(), command.phase())
            .orElse(null);
    if (previous != null
        && previous.cycleOrder() == cycle.cycleOrder()
        && previous.readOrdinal() >= command.readOrdinal()) {
      return cycle;
    }
    Instant sportingAttempt = command.sportingDetailAttemptedAt();
    if (sportingAttempt != null) {
      if (target.provider() == null) {
        throw CollectionConflictException.invalidContext();
      }
      CompetitionPolicy.forProvider(target.provider()).validateSportingAttempt(command);
    }
    if (previous != null && previous.cycleOrder() > cycle.cycleOrder()) {
      store.retainCompletionEvidence(cycle, command);
      return cycle;
    }
    publications.record(cycle, control.seasonId(), target, command);
    Instant lastSportingAttempt =
        sportingAttempt != null
            ? sportingAttempt
            : previous == null ? null : previous.lastSportingDetailAttemptAt();
    Instant lastSuccessAt =
        command.outcome() == CollectionOutcomeEnum.SUCCESS
            ? command.observedAt()
            : previous == null ? null : previous.lastSuccessAt();
    store.saveResult(
        cycle.controlId(),
        new CollectionResult(
            command.scopeId(),
            command.stage(),
            command.phase(),
            cycle.cycleOrder(),
            command.readOrdinal(),
            command.observedAt(),
            command.outcome(),
            lastSuccessAt,
            command.reasonType(),
            command.reason(),
            command.obtainedCount(),
            command.rejectedCount(),
            lastSportingAttempt));
    // A team's logo or a match detail can use its calendar without completing that page.
    if (target.scopeId().equals(command.scopeId())
        && (target.provider() == CollectionProviderEnum.FFVB
            || control.family() == CollectionFamilyEnum.CLUB_SHEETS)) {
      store.recordFfvbOutcome(cycle, target, command);
    }
    if (cycle.mode() == CollectionModeEnum.INITIAL_IMPORT) {
      recordInitial(cycle, target, command);
    }
    if (command.outcome() != CollectionOutcomeEnum.SUCCESS
        || (previous != null && previous.outcome() != CollectionOutcomeEnum.SUCCESS)) {
      events.publishEvent(
          new CollectionOperationalDiagnostics.EvidenceChanged(
              cycle.id(),
              cycle.controlId(),
              control,
              command.scopeId(),
              command.stage(),
              command.phase(),
              cycle.cycleOrder(),
              command.readOrdinal(),
              command.observedAt(),
              command.outcome(),
              lastSuccessAt,
              isStructuralReason(command.reasonType()),
              command.obtainedCount(),
              command.rejectedCount()));
    }
    CollectionProviderEnum provider = control.competitionProvider();
    if (provider != null
        && control.seasonId() != null
        && command.stage() == CollectionStageEnum.DISCOVERY
        && command.phase() == CollectionPhaseEnum.INTEGRATION
        && (command.outcome() == CollectionOutcomeEnum.SUCCESS
            || command.outcome() == CollectionOutcomeEnum.PARTIAL)) {
      events.publishEvent(
          new CollectionOperationalDiagnostics.CatalogObserved(
              control.seasonId(),
              provider,
              command.observedAt(),
              command.obtainedCount(),
              command.rejectedCount()));
    }
    return cycle;
  }

  /**
   * Marks selected work finished; only actual complete evidence may advance control success.
   *
   * @param cycleId admitted control passage, never candidate validation
   * @param completedAt actual end, truncated to PostgreSQL microseconds for terminal identity
   * @return accepted terminal context
   * @throws CollectionConflictException for a conflicting completion
   */
  @Transactional
  public CollectionState.Cycle complete(UUID cycleId, Instant completedAt) {
    AdmittedScope<ControlScope> passage = cycleAccess.lockControlPassage(cycleId);
    CollectionState.Cycle cycle = passage.cycle();
    completedAt = completedAt.truncatedTo(ChronoUnit.MICROS);
    if (cycle.state() == CollectionCycleStateEnum.COMPLETED) {
      if (!cycle.completedAt().equals(completedAt)) {
        throw CollectionConflictException.invalidContext();
      }
      return cycle;
    }
    if (cycle.state() != CollectionCycleStateEnum.RUNNING
        || completedAt.isBefore(cycle.startedAt())) {
      throw CollectionConflictException.invalidContext();
    }
    CollectionFamilyEnum family = passage.scope().family();
    if ((family == CollectionFamilyEnum.FFVB || family == CollectionFamilyEnum.CLUB_SHEETS)
        && store.hasRequiredFfvbGrant(cycleId)) {
      throw CollectionConflictException.invalidContext();
    }
    if (cycle.mode() == CollectionModeEnum.INITIAL_IMPORT) {
      store.finishInitialCoverage(cycle.id());
    }
    store.complete(cycle, completedAt);
    ControlScope control = passage.scope();
    events.publishEvent(
        new CollectionOperationalDiagnostics.CycleCompleted(
            cycle.id(),
            cycle.controlId(),
            control.seasonId(),
            control.family(),
            cycle.mode(),
            cycle.startedAt(),
            completedAt));
    return store.cycle(cycleId).orElseThrow();
  }

  /**
   * Retains initial evidence independently of ordinary operational freshness, using the same
   * admitted target that authorized this result rather than resolving its source a second time.
   *
   * @param cycle already authorized initial passage under its transaction fence
   * @param target exact admitted role or owning calendar resolved before the result write
   * @param command attributable observed result
   */
  private void recordInitial(
      CollectionState.Cycle cycle, Target target, RecordCollectionResult command) {
    for (CollectionPhaseEnum phase : CollectionPhaseEnum.values()) {
      InitialCoverage previous =
          store
              .initialCoverage(target.sourceBindingId(), command.scopeId(), command.stage(), phase)
              .orElse(null);
      if (previous == null || previous.cycleOrder() != cycle.cycleOrder()) {
        store.saveInitialCoverage(
            new InitialCoverage(
                target.sourceBindingId(),
                command.scopeId(),
                command.stage(),
                phase,
                InitialCoverage.Status.REQUESTED,
                cycle.id(),
                cycle.cycleOrder(),
                0,
                null,
                null));
      }
    }
    InitialCoverage.Status status =
        switch (command.outcome()) {
          case SUCCESS -> InitialCoverage.Status.OBTAINED;
          case PARTIAL -> InitialCoverage.Status.REJECTED;
          case FAILED ->
              isRejectedReason(command.reasonType())
                  ? InitialCoverage.Status.REJECTED
                  : InitialCoverage.Status.UNAVAILABLE;
          case UNCONFIRMED -> InitialCoverage.Status.UNAVAILABLE;
        };
    store.saveInitialCoverage(
        new InitialCoverage(
            target.sourceBindingId(),
            command.scopeId(),
            command.stage(),
            command.phase(),
            status,
            cycle.id(),
            cycle.cycleOrder(),
            command.readOrdinal(),
            command.obtainedCount(),
            command.rejectedCount()));
  }

  /**
   * Distinguishes explicit acquisition/content refusals from technical or unclassified failures.
   *
   * @param reasonType original typed acquisition or F02 outcome, never a parsed diagnostic
   * @return whether actual evidence establishes rejected content
   */
  private static boolean isRejectedReason(URI reasonType) {
    return isStructuralReason(reasonType)
        || URI.create("urn:blockout:problem:unprocessable-content").equals(reasonType)
        || URI.create("urn:blockout:problem:stale-observation").equals(reasonType);
  }

  /**
   * Recognizes only the collector's explicit structural/context categories, never free-form text.
   *
   * @param reasonType original machine-readable failure category, or null
   * @return whether this actual failure establishes unresolved structural evidence
   */
  static boolean isStructuralReason(URI reasonType) {
    return URI.create("urn:blockout:acquisition:structure").equals(reasonType)
        || URI.create("urn:blockout:acquisition:context").equals(reasonType)
        || CompetitionPolicy.structuralFailure(reasonType);
  }
}
