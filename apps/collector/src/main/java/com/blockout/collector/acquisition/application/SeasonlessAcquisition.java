package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.PassageObservations.accepted;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.SportingObservation.Club;
import com.blockout.collector.acquisition.application.SportingObservation.Context;
import com.blockout.collector.acquisition.application.SportingObservation.Locality;
import com.blockout.collector.acquisition.application.SportingObservation.Outcome;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.CancellationException;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** Shares evidence and submission rules between reserved club forms and ordinary geocoding. */
@RequiredArgsConstructor
final class SeasonlessAcquisition {
  private final SportingBackend sporting;
  private final Clock clock;
  private final CollectionStageMapper stageMapper;
  private final PassageObservations observations;

  void collectSheet(Target target, long ordinal, Supplier<Club> post) {
    Club sheet = read(target, ordinal, post);
    if (sheet != null) {
      submit(target, ordinal, null, context -> sporting.club(target.clubId(), context, sheet));
    }
  }

  void geocode(Target target, long ordinal, ClubGeocoder geocoder) {
    Locality point =
        read(
            target,
            ordinal,
            () ->
                geocoder.read(
                    target.address(),
                    target.municipality(),
                    target.postalCode(),
                    target.localityRevision()));
    if (point != null) {
      submit(
          target,
          ordinal,
          geocoder.reason(point.outcome()),
          context -> sporting.locality(target.clubId(), context, point));
    }
  }

  /** An unsent reserved form must return to selection without recording a failed attempt. */
  private <T> @Nullable T read(Target target, long ordinal, Supplier<T> request) {
    try {
      return request.get();
    } catch (CancellationException | CollectionBackendFailure stopped) {
      throw stopped;
    } catch (RuntimeException failure) {
      if (failure instanceof ProviderException.PermitUnavailable refused
          && !refused.isExchangeStarted()
          && target.kind() == CollectionTargetKindEnum.CLUB_SHEET) {
        throw refused;
      }
      observations.acquisitionFailed(target, ordinal, failure);
      return null;
    }
  }

  /** Record acquisition separately from acceptance. Never replay an uncertain write. */
  private void submit(
      Target target, long ordinal, @Nullable String reason, Function<Context, Outcome> write) {
    Instant observedAt = clock.instant();
    observations.record(
        target,
        ordinal,
        CollectionPhaseEnum.ACQUISITION,
        CollectionOutcomeEnum.SUCCESS,
        null,
        null,
        observedAt,
        reason);
    Context evidence = observations.sourceContext(ordinal, observedAt);
    CollectionStageEnum stage = stageMapper.toStage(target.kind());
    Outcome outcome =
        observations.submitOnce(target.scopeId(), stage, ordinal, () -> write.apply(evidence));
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
