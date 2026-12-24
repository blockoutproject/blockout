package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.PassageObservations.accepted;

import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.function.LongSupplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** Reads admitted club sheets and locality revisions through their independent ports. */
@RequiredArgsConstructor
final class SeasonlessAcquisition {
  private final @Nullable ClubSheets clubs;
  private final @Nullable ClubGeocoder geocoder;
  private final SportingBackend sporting;
  private final Clock clock;
  private final CollectionStageMapper stageMapper;
  private final PassageObservations observations;
  private final LongSupplier nextOrdinal;

  /**
   * Acquires one seasonless target with its original current locality revision. A null permitted
   * municipality means no provider call or attempt evidence; technical failures submit no F02
   * withdrawal and independent clubs may still proceed. Reports acquisition and F02 acceptance
   * separately, preserving partial field refusals and never replaying an uncertain mutation.
   *
   * @param target exact club and currently permitted context from the target read
   */
  void collect(CollectionBackend.Target target) {
    if (target.kind() == CollectionTargetKindEnum.GEOCODING && target.municipality() == null) {
      return;
    }
    long ordinal = nextOrdinal.getAsLong();
    SportingObservation.Club sheet;
    SportingObservation.Locality point;
    try {
      if (target.kind() == CollectionTargetKindEnum.CLUB_SHEET && clubs != null) {
        sheet = clubs.read(target.clubReference());
        point = null;
      } else if (target.kind() == CollectionTargetKindEnum.GEOCODING && geocoder != null) {
        sheet = null;
        point =
            geocoder.read(
                target.address(),
                target.municipality(),
                target.postalCode(),
                target.localityRevision());
      } else {
        throw new IllegalArgumentException("Unsupported seasonless target");
      }
    } catch (java.util.concurrent.CancellationException | CollectionBackendFailure stopped) {
      throw stopped;
    } catch (RuntimeException failure) {
      if (failure instanceof ProviderException.PermitUnavailable refused
          && !refused.isExchangeStarted()
          && target.kind() == CollectionTargetKindEnum.CLUB_SHEET) {
        throw refused;
      }
      observations.acquisitionFailed(target, ordinal, failure);
      return;
    }
    Instant observedAt = clock.instant();
    observations.record(
        target,
        ordinal,
        CollectionPhaseEnum.ACQUISITION,
        CollectionOutcomeEnum.SUCCESS,
        null,
        null,
        observedAt,
        point == null ? null : geocoder.reason(point.outcome()));
    SportingObservation.Context evidence = observations.sourceContext(ordinal, observedAt);
    CollectionStageEnum stage = stageMapper.toStage(target.kind());
    SportingObservation.Outcome outcome =
        observations.submitOnce(
            target.scopeId(),
            stage,
            ordinal,
            () ->
                target.kind() == CollectionTargetKindEnum.CLUB_SHEET
                    ? sporting.club(target.clubId(), evidence, sheet)
                    : sporting.locality(target.clubId(), evidence, point));
    if (outcome == null) {
      return;
    }
    URI reasonType = outcome.reasonType();
    CollectionOutcomeEnum result =
        accepted(outcome)
            ? (reasonType == null ? CollectionOutcomeEnum.SUCCESS : CollectionOutcomeEnum.PARTIAL)
            : CollectionOutcomeEnum.FAILED;
    if (reasonType != null) {
      observations.recordIntegration(
          target.scopeId(), stage, ordinal, clock.instant(), result, null, null, reasonType);
    } else {
      observations.record(
          target,
          ordinal,
          CollectionPhaseEnum.INTEGRATION,
          result,
          null,
          null,
          clock.instant(),
          outcome.outcome().getValue());
    }
  }
}
