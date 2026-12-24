package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionState.Control;
import com.blockout.backend.collection.application.model.CollectionState.ControlScope;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.service.FfvbRoleGrants.Grant;
import com.blockout.backend.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.backend.generated.ingestion.model.FfvbOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.SourceValidationStateEnum;
import com.blockout.backend.sporting.application.model.SportingViews.CollectionSeasonView;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One short transaction confirms both the provider budget and the winning role owners. */
@Service
@RequiredArgsConstructor
public class FfvbDispatch {
  private final CollectorRuntimeAccess runtime;
  private final FfvbAccess access;
  private final CollectionStore store;
  private final ChangeCollectionSeasons seasons;
  private final ReadFfvbDemand demand;
  private final FfvbRoleGrants roles;
  private final FfvbRetries retries;
  private final Clock clock;

  public record Reservation(UUID reservationId, List<Grant> grants) {}

  public record Report(
      UUID incarnationId,
      UUID reservationId,
      FfvbOutcomeEnum outcome,
      Instant startedAt,
      Instant retryAfter,
      Set<UUID> unusedOptionalScopes) {}

  @Transactional
  public Reservation reserve(FfvbSelection proposal) {
    proposal.validate();
    runtime.requireCurrent(proposal.incarnationId());
    UUID id = access.reserve(proposal.incarnationId(), proposal.validationCycleId());
    List<Grant> grants =
        switch (proposal.purpose()) {
          case DIRECTORY -> List.of();
          case VALIDATION -> {
            checkValidation(
                proposal.validationCycleId(), proposal.incarnationId(), ValidationStep.RESERVE);
            yield List.of();
          }
          case PUBLICATION -> publication(proposal, id);
          case CONTINUATION ->
              roles.continueRead(
                  proposal.previousReservationId(),
                  id,
                  proposal.controlId(),
                  proposal.revision(),
                  proposal.incarnationId());
        };
    return new Reservation(id, grants);
  }

  private List<Grant> publication(FfvbSelection proposal, UUID reservation) {
    ControlScope scope = store.controlScope(proposal.controlId());
    if (scope.family() != CollectionFamilyEnum.FFVB
        && scope.family() != CollectionFamilyEnum.CLUB_SHEETS) {
      throw CollectionConflictException.invalidContext();
    }
    CollectionSeasonView season =
        scope.seasonId() == null ? null : seasons.lockCollectionStateForShare(scope.seasonId());
    CollectionLifecycle.requireOpen(season);
    Control control = store.lockControl(proposal.controlId());
    CollectionRevision.requireRevision(proposal.revision(), control.revision());
    Cycle primary =
        control.currentCycleId() == null
            ? null
            : store
                .cycle(control.currentCycleId())
                .filter(
                    c ->
                        c.state() == CollectionCycleStateEnum.RUNNING
                            && c.incarnationId().equals(proposal.incarnationId()))
                .orElse(null);
    if (!ReadFfvbDemand.eligible(control, primary)) {
      throw CollectionConflictException.invalidContext();
    }
    Instant now = clock.instant();
    FfvbSelection.Selected current =
        proposal.resolve(demand.forControl(control, season, primary, now, null), now);
    return roles.grant(
        control,
        proposal.incarnationId(),
        proposal.followUpId(),
        current.targets(),
        current.optional(),
        reservation);
  }

  /** No supplier work or sporting receipt is replayed to settle an unknown reservation. */
  @Transactional
  public void report(Report report) {
    runtime.requireCurrent(report.incarnationId());
    UUID reservation = report.reservationId();
    UUID validation =
        access.complete(
            report.incarnationId(),
            reservation,
            report.outcome(),
            report.startedAt(),
            report.retryAfter());
    if (validation != null) {
      checkValidation(
          validation,
          report.incarnationId(),
          report.startedAt() == null ? ValidationStep.NOT_SENT : ValidationStep.SENT);
      return;
    }
    retries.record(reservation, report.outcome(), clock.instant());
    if (report.startedAt() == null) {
      roles.release(reservation);
      return;
    }
    roles.started(reservation, report.startedAt());
    if (report.unusedOptionalScopes() != null && !report.unusedOptionalScopes().isEmpty()) {
      roles.release(reservation, report.unusedOptionalScopes());
    }
  }

  private enum ValidationStep {
    RESERVE,
    SENT,
    NOT_SENT
  }

  /** Only a first non-send can restore the request. A redirect already spent it. */
  private void checkValidation(UUID validation, UUID incarnation, ValidationStep step) {
    UUID binding = store.cycleScope(validation).sourceBindingId();
    if (binding == null) {
      throw CollectionConflictException.invalidContext();
    }
    CollectionSeasonView season = seasons.lockCollectionState(store.sourceSeason(binding));
    if (step == ValidationStep.RESERVE) {
      CollectionLifecycle.requireOpen(season);
    }
    Cycle cycle = store.lockCycleForUpdate(validation);
    Source source = store.lockSource(binding);
    if (!incarnation.equals(cycle.incarnationId())
        || cycle.state() != CollectionCycleStateEnum.RUNNING
        || !validation.equals(source.currentCycleId())
        || source.revision() != cycle.revision()
        || source.locked()
        || source.provider() != CollectionProviderEnum.FFVB
        || source.validationState() != SourceValidationStateEnum.PENDING) {
      if (step != ValidationStep.RESERVE) {
        return;
      }
      throw CollectionConflictException.invalidContext();
    }
    if (step == ValidationStep.SENT) {
      store.markValidationSent(cycle.cycleOrder());
    } else if (step == ValidationStep.NOT_SENT && store.validationUnsent(cycle.cycleOrder())) {
      SourceValidationStateEnum state =
          season.collectionState() == CollectionSeasonStateEnum.CLOSED
              ? SourceValidationStateEnum.UNVALIDATED
              : SourceValidationStateEnum.PENDING;
      store.saveSource(source.toBuilder().currentCycleId(null).validationState(state).build());
      store.discardCycle(validation);
    }
  }
}
