package com.blockout.collector.acquisition.application;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.SportingObservation.Club;
import com.blockout.collector.acquisition.application.SportingObservation.Locality;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Tracer;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;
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
      case CLUB_SHEETS -> sources.values().stream().anyMatch(source -> source.schedules(family));
      case GEOCODING -> geocoder != null;
      default -> sources.values().stream().anyMatch(source -> source.family() == family);
    };
  }

  /** Share the existing handoff and evidence rules with readers that yield between exchanges. */
  public PassageObservations observations(CollectorLifecycle.AdmittedCycle context) {
    return new PassageObservations(backend, sporting, context, clock, stageMapper, meters, tracer);
  }

  /** A previously authorized sheet keeps its assigned read order. */
  public void collectSheet(
      Target target, PassageObservations observations, long ordinal, Supplier<Club> post) {
    Club sheet = readSeasonless(target, observations, ordinal, post);
    if (sheet != null) {
      observations.submitSeasonless(
          target, ordinal, null, context -> sporting.club(target.clubId(), context, sheet));
    }
  }

  private static <T> @Nullable T readSeasonless(
      Target target, PassageObservations observations, long ordinal, Supplier<T> request) {
    try {
      return request.get();
    } catch (CancellationException | CollectionBackendFailure stopped) {
      throw stopped;
    } catch (RuntimeException failure) {
      // An unsent reserved form returns to selection without recording a failed attempt.
      if (failure instanceof ProviderException.PermitUnavailable refused
          && !refused.isExchangeStarted()
          && target.kind() == CollectionTargetKindEnum.CLUB_SHEET) {
        throw refused;
      }
      observations.acquisitionFailed(target, ordinal, failure);
      return null;
    }
  }

  /** One terminal outcome per admitted control passage, including readers that yield. */
  public enum PassageOutcome {
    COMPLETED,
    CANCELLED,
    REFUSED,
    UNCONFIRMED,
    FAILED;

    private final String tag = name().toLowerCase(Locale.ROOT);

    public static PassageOutcome failure(RuntimeException failure) {
      return switch (failure) {
        case CancellationException _ -> CANCELLED;
        case CollectionBackendFailure rejected ->
            switch (rejected.getKind()) {
              case CONFLICT, REJECTED -> REFUSED;
              case UNCONFIRMED -> UNCONFIRMED;
            };
        default -> FAILED;
      };
    }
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
    } catch (RuntimeException failure) {
      outcome = PassageOutcome.failure(failure);
      if (!(failure instanceof CollectionBackendFailure conflict)
          || conflict.getKind() != CollectionBackendFailure.Kind.CONFLICT) {
        throw failure;
      }
      lifecycle.inspectConflict(conflict);
      log.atWarn()
          .addKeyValue("operation", "collection_passage")
          .addKeyValue("cycleId", context.getCycle().id())
          .addKeyValue("outcome", "refused")
          .log("Backend refused an operation in the admitted passage");
    } finally {
      recordDuration(context, duration, outcome);
    }
  }

  /** Record closure once, independently of the success of individual observations. */
  public void recordDuration(
      CollectorLifecycle.AdmittedCycle context, Timer.Sample duration, PassageOutcome outcome) {
    CollectionMetrics.record(
        () ->
            duration.stop(
                Timer.builder("collection.passage.duration")
                    .description("Admitted control passage duration through closure or failure")
                    .tags("mode", context.getCycle().mode().getValue(), "outcome", outcome.tag)
                    .register(meters)));
  }

  /** Composes the supported readers and routes the snapshot before making supplier reads. */
  private final class SelectedReads {
    private final CollectorLifecycle.AdmittedCycle context;
    private final PassageObservations observations;
    private final Map<CollectionProviderEnum, CompetitionPassage> competitionReads =
        new LinkedHashMap<>();
    private final List<Target> catalogs = new ArrayList<>();
    private final List<Target> locations = new ArrayList<>();
    private final Map<UUID, Set<UUID>> reconciledPools = new HashMap<>();

    private SelectedReads(CollectorLifecycle.AdmittedCycle context) {
      this.context = context;
      observations = observations(context);
    }

    private void collect() {
      readSelection();
      boolean periodic = context.getCycle().mode() == CollectionModeEnum.PERIODIC;
      catalogs.forEach(this::collectCatalog);
      competitionReads.values().forEach(reader -> reader.collect(periodic, this::stillPresent));
      if (!locations.isEmpty()) {
        if (geocoder == null) {
          throw new IllegalArgumentException("Unsupported geocoding target");
        }
        for (Target target : locations) {
          if (target.municipality() != null) {
            geocode(target, context.nextReadOrdinal());
          }
        }
      }
      competitionReads.values().forEach(CompetitionPassage::flushEvidence);
      observations.requireConditionalEvidence();
      lifecycle.complete(context, clock.instant());
    }

    private void geocode(Target target, long ordinal) {
      Locality point =
          readSeasonless(
              target,
              observations,
              ordinal,
              () ->
                  geocoder.read(
                      target.address(),
                      target.municipality(),
                      target.postalCode(),
                      target.localityRevision()));
      if (point != null) {
        observations.submitSeasonless(
            target,
            ordinal,
            geocoder.reason(point.outcome()),
            evidence -> sporting.locality(target.clubId(), evidence, point));
      }
    }

    private void readSelection() {
      long page = 0;
      CollectionBackend.TargetPage targets;
      do {
        targets = backend.targets(context.activeId(), page++);
        for (Target target : targets.items()) {
          switch (target.kind()) {
            case DISCOVERY -> catalogs.add(target);
            case GEOCODING -> locations.add(target);
            case CLUB_SHEET ->
                throw new IllegalArgumentException("Club sheets require a reserved request");
            case CALENDAR, STANDINGS, DETAILS -> competition(target).add(target);
          }
        }
        for (Target target : targets.afterFinalScoreStandings()) {
          observations.registerConditionalStandings(target);
          competition(target).groupConditionalStandings(target);
        }
      } while (targets.hasNext());
    }

    private CompetitionPassage competition(Target target) {
      return competitionReads.computeIfAbsent(
          target.provider(),
          provider ->
              CompetitionSource.ordinary(sources, provider)
                  .passage(observations, context::nextReadOrdinal));
    }

    private void collectCatalog(Target target) {
      long ordinal = context.nextReadOrdinal();
      DiscoverSeasonSources.Read read;
      try {
        CompetitionPassage reader = competition(target);
        read =
            CompetitionSource.ordinary(sources, target.provider())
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
      Set<UUID> present = observations.submitCatalog(target, ordinal, read);
      if (present != null) {
        reconciledPools.put(target.sourceBindingId(), present);
      }
    }

    private boolean stillPresent(Target target) {
      if (target.poolId() == null || target.sourceBindingId() == null) {
        return true;
      }
      Set<UUID> present = reconciledPools.get(target.sourceBindingId());
      return present == null || present.contains(target.poolId());
    }
  }
}
