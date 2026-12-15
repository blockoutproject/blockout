package com.blockout.collector.acquisition.application;

import com.blockout.collector.acquisition.ffvb.FfvbPublications;
import com.blockout.collector.acquisition.lnv.LnvPassage;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Tracer;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.stereotype.Service;

/**
 * Bounded admitted passage; independent failures never replay sporting writes or erase successes.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CollectPassage {
  private final CollectionBackend backend;
  private final SportingBackend sporting;
  private final FfvbAcquisition ffvb;
  private final LnvAcquisition lnv;
  private final ClubSheets clubs;
  private final ClubGeocoder geocoder;
  private final DiscoverSeasonSources discovery;
  private final CollectorLifecycle lifecycle;
  private final Clock clock;
  private final CollectionStageMapper stageMapper;
  private final MeterRegistry meters;
  private final Tracer tracer;
  private final FfvbPassageActivity ffvbActivity;

  private enum PassageOutcome {
    COMPLETED,
    REFUSED,
    UNCONFIRMED,
    FAILED;

    private final String tag = name().toLowerCase(Locale.ROOT);
  }

  /**
   * Executes the frozen selection and attempts ordinary completion. Shared pages are consumed while
   * qualified, and an acknowledged closure can include partial or failed target results.
   *
   * @param context backend-confirmed control capability; source validation has a separate owner
   */
  public void execute(CollectorLifecycle.AdmittedCycle context) {
    if (context.getCycle().controlId() == null) {
      throw new IllegalArgumentException("A control passage is required");
    }
    Timer.Sample duration = Timer.start(meters);
    PassageOutcome outcome = PassageOutcome.FAILED;
    try {
      new SelectedReads(context).collect();
      outcome = PassageOutcome.COMPLETED;
    } catch (CollectionBackendFailure failure) {
      outcome =
          switch (failure.getKind()) {
            case CONFLICT, REJECTED -> PassageOutcome.REFUSED;
            case UNCONFIRMED -> PassageOutcome.UNCONFIRMED;
          };
      if (failure.getKind() != CollectionBackendFailure.Kind.CONFLICT) {
        throw failure;
      }
      lifecycle.inspectConflict(failure);
      LoggingEventBuilder event =
          log.atWarn()
              .addKeyValue("operation", "collection_passage")
              .addKeyValue("cycleId", context.getCycle().id())
              .addKeyValue("outcome", "refused");
      if (failure.getStage() != null) {
        event.addKeyValue("stage", failure.getStage());
      }
      event.log("Backend refused an operation in the admitted passage");
    } finally {
      duration.stop(
          Timer.builder("collection.passage.duration")
              .description("Admitted control passage duration through closure or failure")
              .tags("mode", context.getCycle().mode().getValue(), "outcome", outcome.tag)
              .register(meters));
    }
  }

  /** Composes the supported readers and routes the snapshot before making supplier reads. */
  private final class SelectedReads {
    private final CollectorLifecycle.AdmittedCycle context;
    private final PassageObservations observations;
    private final FfvbPublications ffvbReads;
    private final Map<CollectionProviderEnum, CompetitionPassage> competitionReads =
        new LinkedHashMap<>();
    private final SeasonlessAcquisition seasonless;
    private final List<CollectionBackend.Target> catalogs = new ArrayList<>();
    private final List<CollectionBackend.Target> clubsAndLocations = new ArrayList<>();
    private final Map<UUID, Set<UUID>> reconciledPools = new LinkedHashMap<>();

    private SelectedReads(CollectorLifecycle.AdmittedCycle context) {
      this.context = context;
      observations =
          new PassageObservations(backend, sporting, context, clock, stageMapper, tracer);
      Runnable active = lifecycle::requireActive;
      LongSupplier nextOrdinal = context::nextReadOrdinal;
      ffvbReads = new FfvbPublications(ffvb, observations, active, nextOrdinal);
      competitionReads.put(CollectionProviderEnum.FFVB, ffvbReads);
      competitionReads.put(
          CollectionProviderEnum.LNV,
          new LnvPassage(lnv, observations, active, nextOrdinal, clock));
      seasonless =
          new SeasonlessAcquisition(
              clubs, geocoder, sporting, clock, stageMapper, observations, active, nextOrdinal);
    }

    private void collect() {
      readSelection();
      boolean periodic = context.getCycle().mode() == CollectionModeEnum.PERIODIC;
      ffvbActivity.run(periodic && ffvbReads.hasFastCalendar(), () -> collectSelected(periodic));
    }

    private void readSelection() {
      long page = 0;
      CollectionBackend.TargetPage targets;
      do {
        targets = backend.targets(context.getCycle().id(), page++);
        for (CollectionBackend.Target target : targets.items()) {
          switch (target.kind()) {
            case DISCOVERY -> catalogs.add(target);
            case CLUB_SHEET, GEOCODING -> clubsAndLocations.add(target);
            case CALENDAR, STANDINGS, DETAILS -> competition(target).add(target);
          }
        }
        for (CollectionBackend.Target target : targets.afterFinalScoreStandings()) {
          competition(target).conditionalStandings(target);
        }
      } while (targets.hasNext());
    }

    private CompetitionPassage competition(CollectionBackend.Target target) {
      CompetitionPassage reader = competitionReads.get(target.provider());
      if (reader == null) {
        throw new IllegalArgumentException("Unsupported publication provider");
      }
      return reader;
    }

    private void collectSelected(boolean periodic) {
      catalogs.forEach(this::collectCatalog);
      competitionReads.values().forEach(reader -> reader.collect(periodic, this::stillPresent));
      clubsAndLocations.stream().filter(this::stillPresent).forEach(seasonless::collect);
      competitionReads.values().forEach(CompetitionPassage::flushEvidence);
      lifecycle.complete(context, clock.instant());
    }

    private void collectCatalog(CollectionBackend.Target target) {
      long ordinal = context.nextReadOrdinal();
      DiscoverSeasonSources.Read read;
      try {
        CompetitionPassage reader = competition(target);
        read =
            discovery.catalog(
                target,
                context.getCycle().mode() == CollectionModeEnum.INITIAL_IMPORT,
                context::nextReadOrdinal,
                reader::reuse);
      } catch (CollectionBackendFailure failure) {
        throw failure;
      } catch (RuntimeException failure) {
        observations.acquisitionFailed(target, ordinal, failure);
        return;
      }
      Set<UUID> present = observations.submitCatalog(target, ordinal, read);
      if (present != null) {
        reconciledPools.put(target.sourceBindingId(), present);
      }
    }

    private boolean stillPresent(CollectionBackend.Target target) {
      Set<UUID> present = reconciledPools.get(target.sourceBindingId());
      return target.poolId() == null || present == null || present.contains(target.poolId());
    }
  }
}
