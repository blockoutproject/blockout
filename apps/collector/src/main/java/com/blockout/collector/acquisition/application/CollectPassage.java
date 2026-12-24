package com.blockout.collector.acquisition.application;

import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Tracer;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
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
  private final Map<CollectionProviderEnum, CompetitionSource> sources;
  private final @Nullable ClubSheets clubs;
  private final @Nullable ClubGeocoder geocoder;
  private final CollectorLifecycle lifecycle;
  private final Clock clock;
  private final CollectionStageMapper stageMapper;
  private final MeterRegistry meters;
  private final Tracer tracer;

  @PostConstruct
  void registerEnabledFamilies() {
    for (CollectionFamilyEnum family : CollectionFamilyEnum.values()) {
      Gauge.builder("collection.family.enabled", this, passage -> passage.supports(family) ? 1 : 0)
          .description("Whether this collector has a reader for the collection family")
          .tag("family", family.getValue())
          .register(meters);
    }
  }

  boolean supports(CollectionFamilyEnum family) {
    return switch (family) {
      case CLUB_SHEETS -> clubs != null;
      case GEOCODING -> geocoder != null;
      default -> sources.values().stream().anyMatch(source -> source.family() == family);
    };
  }

  /** Share the existing handoff and evidence rules with readers that yield between exchanges. */
  public PassageObservations observations(CollectorLifecycle.AdmittedCycle context) {
    return new PassageObservations(backend, sporting, context, clock, stageMapper, tracer);
  }

  /** A previously authorized sheet keeps its assigned read order. */
  public void collectSheet(
      CollectionBackend.Target target,
      PassageObservations observations,
      long ordinal,
      ClubSheets reader) {
    new SeasonlessAcquisition(
            reader, null, sporting, clock, stageMapper, observations, () -> ordinal)
        .collect(target);
  }

  private enum PassageOutcome {
    COMPLETED,
    CANCELLED,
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
    } catch (CancellationException stopped) {
      outcome = PassageOutcome.CANCELLED;
      throw stopped;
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
      log.atWarn()
          .addKeyValue("operation", "collection_passage")
          .addKeyValue("cycleId", context.getCycle().id())
          .addKeyValue("outcome", "refused")
          .log("Backend refused an operation in the admitted passage");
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
    private final Map<CollectionProviderEnum, CompetitionPassage> competitionReads =
        new LinkedHashMap<>();
    private final SeasonlessAcquisition seasonless;
    private final List<CollectionBackend.Target> catalogs = new ArrayList<>();
    private final List<CollectionBackend.Target> clubsAndLocations = new ArrayList<>();
    private final Map<UUID, Set<UUID>> reconciledPools = new ConcurrentHashMap<>();

    private SelectedReads(CollectorLifecycle.AdmittedCycle context) {
      this.context = context;
      observations = observations(context);
      LongSupplier nextOrdinal = context::nextReadOrdinal;
      sources.forEach(
          (provider, source) ->
              competitionReads.put(provider, source.passage(observations, nextOrdinal)));
      seasonless =
          new SeasonlessAcquisition(
              clubs, geocoder, sporting, clock, stageMapper, observations, nextOrdinal);
    }

    private void collect() {
      readSelection();
      boolean periodic = context.getCycle().mode() == CollectionModeEnum.PERIODIC;
      try {
        for (CollectionBackend.Target target : catalogs) {
          competition(target).discover(target, () -> collectCatalog(target));
        }
        competitionReads.values().forEach(reader -> reader.collect(periodic, this::stillPresent));
        clubsAndLocations.stream().filter(this::stillPresent).forEach(seasonless::collect);
        competitionReads.values().forEach(CompetitionPassage::flushEvidence);
        observations.requireConditionalEvidence();
        lifecycle.complete(context, clock.instant());
      } finally {
        competitionReads.values().forEach(CompetitionPassage::finish);
      }
    }

    private void readSelection() {
      long page = 0;
      CollectionBackend.TargetPage targets;
      do {
        targets = backend.targets(context.activeId(), page++);
        for (CollectionBackend.Target target : targets.items()) {
          switch (target.kind()) {
            case DISCOVERY -> catalogs.add(target);
            case CLUB_SHEET, GEOCODING -> clubsAndLocations.add(target);
            case CALENDAR, STANDINGS, DETAILS -> competition(target).add(target);
          }
        }
        for (CollectionBackend.Target target : targets.afterFinalScoreStandings()) {
          observations.registerConditionalStandings(target);
          competition(target).groupConditionalStandings(target);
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

    private void collectCatalog(CollectionBackend.Target target) {
      long ordinal = context.nextReadOrdinal();
      DiscoverSeasonSources.Read read;
      CompetitionPassage reader;
      try {
        reader = competition(target);
        read =
            sources
                .get(target.provider())
                .catalog(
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
      Set<UUID> present = observations.submitCatalog(target, ordinal, read, reader);
      if (present != null) {
        reconciledPools.put(target.sourceBindingId(), present);
      }
    }

    private boolean stillPresent(CollectionBackend.Target target) {
      if (target.poolId() == null || target.sourceBindingId() == null) {
        return true;
      }
      Set<UUID> present = reconciledPools.get(target.sourceBindingId());
      return present == null || present.contains(target.poolId());
    }
  }
}
