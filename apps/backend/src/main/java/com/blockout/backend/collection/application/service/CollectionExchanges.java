package com.blockout.backend.collection.application.service;

import static com.blockout.backend.collection.application.exception.CollectionConflictException.invalidContext;

import com.blockout.backend.collection.application.model.CollectionExchange.Grant;
import com.blockout.backend.collection.application.model.CollectionExchange.Held;
import com.blockout.backend.collection.application.model.CollectionExchange.Request;
import com.blockout.backend.collection.application.model.CollectionExchange.Reservation;
import com.blockout.backend.collection.application.model.CollectionState.Control;
import com.blockout.backend.collection.application.model.CollectionState.ControlScope;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.backend.generated.ingestion.model.ExchangePurposeEnum;
import com.blockout.backend.generated.ingestion.model.SourceValidationStateEnum;
import com.blockout.backend.sporting.application.model.SportingViews.CollectionSeasonView;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lock the runtime, provider and selected scope only for admission or recording, never during I/O.
 */
@Service
@RequiredArgsConstructor
public class CollectionExchanges {
  private final CollectorRuntimeAccess runtime;
  private final ProviderAccess access;
  private final CollectionStore store;
  private final ChangeCollectionSeasons seasons;
  private final ExchangeGrants grants;
  private final MeterRegistry meters;

  @Transactional
  public ProviderAccess.Status access(UUID incarnationId, CollectionProviderEnum provider) {
    runtime.requireCurrent(incarnationId);
    return access.status(provider);
  }

  @Transactional
  public Reservation reserve(Request request) {
    validatePurpose(request);
    try (AdmissionTiming timing =
        request.purpose() == ExchangePurposeEnum.PUBLICATION ? new AdmissionTiming(meters) : null) {
      UUID id =
          access.reserve(request.provider(), request.incarnationId(), request.validationCycleId());
      List<Grant> assigned =
          switch (request.purpose()) {
            case DIRECTORY -> List.of();
            case VALIDATION -> {
              validation(
                  request.validationCycleId(), request.incarnationId(), request.provider(), null);
              yield List.of();
            }
            case PUBLICATION, CONTINUATION -> {
              ControlScope scope = store.controlScope(request.controlId());
              if (timing != null) {
                timing.family(scope.family().getValue());
              }
              if (!scope.evidenceProvider().equals(request.provider().getValue())) {
                throw invalidContext();
              }
              CollectionSeasonView season =
                  scope.seasonId() == null
                      ? null
                      : seasons.lockCollectionStateForShare(scope.seasonId());
              CollectionLifecycle.requireOpen(season);
              Control control = store.lockControl(request.controlId());
              CollectionRevision.requireRevision(request.revision(), control.revision());
              yield grants.assign(request, id, control, season, timing);
            }
          };
      return new Reservation(id, assigned);
    }
  }

  private void validatePurpose(Request request) {
    boolean publication = request.purpose() == ExchangePurposeEnum.PUBLICATION;
    boolean continuation = request.purpose() == ExchangePurposeEnum.CONTINUATION;
    boolean controlled = publication || continuation;
    if (controlled != (request.controlId() != null)
        || controlled != (request.revision() != null)
        || (request.purpose() == ExchangePurposeEnum.VALIDATION)
            != (request.validationCycleId() != null)
        || continuation != (request.previousReservationId() != null)
        || publication != (request.roles() != null)
        || (!publication && request.followUpId() != null)
        || (publication
            && (request.roles().isEmpty() || request.roles().stream().anyMatch(Objects::isNull)))) {
      throw invalidContext();
    }
  }

  /** Complete the provider exchange separately from the evidence submitted for each observation. */
  @Transactional
  public void report(
      UUID incarnationId,
      CollectionProviderEnum provider,
      ProviderAccess.Report report,
      boolean redirected,
      List<UUID> unusedOptionalScopes) {
    if (redirected
        && (report.startedAt() == null
            || report.outcome() != ProviderAccess.Outcome.INCONCLUSIVE
            || report.hold() != null)) {
      throw invalidContext();
    }
    UUID validation = access.complete(provider, incarnationId, report);
    if (validation != null) {
      validation(validation, incarnationId, provider, report);
      return;
    }
    for (Held role : store.reservationRoles(report.reservationId())) {
      boolean unused =
          role.optional()
              && unusedOptionalScopes != null
              && unusedOptionalScopes.contains(role.target().scopeId());
      Instant start =
          role.startedAt() == null && !redirected ? report.startedAt() : role.startedAt();
      // A refused supplement preserves the original read for any usable partial evidence.
      boolean release = unused || (start == null && !redirected);
      if (release || !Objects.equals(start, role.startedAt())) {
        store.saveGrant(
            new Held(
                role.cycleId(),
                role.target(),
                role.additional(),
                release ? null : role.reservationId(),
                role.readOrdinal(),
                role.optional(),
                role.reference(),
                release ? null : start));
      }
    }
  }

  /** Restore the same eligible candidate only on a proven non-send before its first transfer. */
  private void validation(
      UUID id, UUID incarnation, CollectionProviderEnum provider, ProviderAccess.Report report) {
    UUID binding = store.cycleScope(id).sourceBindingId();
    if (binding == null) {
      throw invalidContext();
    }
    CollectionSeasonView season = seasons.lockCollectionState(store.sourceSeason(binding));
    if (report == null) {
      CollectionLifecycle.requireOpen(season);
    }
    Cycle cycle = store.lockCycleForUpdate(id);
    Source source = store.lockSource(binding);
    if (!incarnation.equals(cycle.incarnationId())
        || cycle.state() != CollectionCycleStateEnum.RUNNING
        || !id.equals(source.currentCycleId())
        || source.revision() != cycle.revision()
        || source.locked()
        || source.provider() != provider
        || source.validationState() != SourceValidationStateEnum.PENDING) {
      if (report == null) {
        throw invalidContext();
      }
      return;
    }
    if (report == null) {
      return;
    }
    if (report.startedAt() != null) {
      store.markValidationSent(cycle.cycleOrder());
    } else if (store.validationUnsent(cycle.cycleOrder())) {
      if (season.collectionState() == CollectionSeasonStateEnum.CLOSED) {
        store.saveSource(
            source.toBuilder()
                .currentCycleId(null)
                .validationState(SourceValidationStateEnum.UNVALIDATED)
                .build());
      } else {
        store.setValidationCycle(source, null);
      }
      store.discardCycle(id);
    }
  }
}
