package com.blockout.collector.acquisition.application;

import com.blockout.collector.acquisition.application.CollectionBackend.Publication;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import com.blockout.collector.generated.ingestion.model.ObservationOutcomeEnum;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.ScopedSpan;
import io.micrometer.tracing.Tracer;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * Submits observations and evidence for a single admitted passage using its original attribution.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public final class PassageObservations {
  private final CollectionBackend backend;
  private final SportingBackend sporting;
  private final CollectorLifecycle.AdmittedCycle context;
  private final Clock clock;
  private final CollectionStageMapper stageMapper;
  private final MeterRegistry meters;
  private final Tracer tracer;
  private final Set<UUID> conditionalStandings = new HashSet<>();
  private volatile CollectionBackendFailure missingEvidence;

  /** True if any phase failed or lacked confirmation, including a rejected evidence write. */
  @Getter private volatile boolean incomplete;

  /** An unused conditional table legitimately has no evidence at completion. */
  void registerConditionalStandings(Target table) {
    conditionalStandings.add(table.scopeId());
  }

  /**
   * Let independent work finish before leaving the cycle to ordinary recovery. Otherwise a lost
   * report for an attempted table could look like an unused role and qualify a complete success.
   */
  void requireConditionalEvidence() {
    if (missingEvidence != null) {
      throw missingEvidence;
    }
  }

  /**
   * Submits detail facts once. The caller collects their acknowledgement with other match parts.
   */
  public SportingObservation.Outcome detail(
      UUID match, long ordinal, Instant observedAt, SportingObservation.Facts observation) {
    return sporting.detail(match, sourceContext(ordinal, observedAt), observation);
  }

  /**
   * Submits independent calendar acquisition and integration evidence without a write retry.
   *
   * @param target selected pool
   * @param ordinal original read order
   * @param observation interpreted calendar
   * @param observedAt actual source read time
   * @param onFinalChange handles any committed final changes once for the pool, before integration
   *     evidence releases the publication
   * @return confirmed resolved identities, or null after unconfirmed/refused transport
   */
  public SportingObservation.CalendarOutcome submitCalendar(
      Target target,
      long ordinal,
      Calendar observation,
      Instant observedAt,
      Runnable onFinalChange) {
    return submitCalendar(target, ordinal, observation, observedAt, onFinalChange, null, null);
  }

  /** A failed supplement affects acquisition evidence only. Keep independently verified rows. */
  public SportingObservation.CalendarOutcome submitCalendar(
      Target target,
      long ordinal,
      Calendar observation,
      Instant observedAt,
      Runnable onFinalChange,
      @Nullable RuntimeException supplementFailure,
      @Nullable Publication comparison) {
    CollectionOutcomeEnum acquisition =
        supplementFailure == null && observation.acquisitionSuccessful()
            ? CollectionOutcomeEnum.SUCCESS
            : CollectionOutcomeEnum.PARTIAL;
    // The internal submission scope starts only after the supplier read.
    ScopedSpan submission = tracer.startScopedSpan("collection.calendar.submit");
    try {
      submission.tag("provider", target.provider().getValue());
      log.atInfo()
          .addKeyValue("operation", "collection_calendar_read")
          .addKeyValue("provider", target.provider().getValue())
          .addKeyValue("stage", CollectionStageEnum.CALENDAR.getValue())
          .addKeyValue("phase", CollectionPhaseEnum.ACQUISITION.getValue())
          .addKeyValue("scope", target.scopeId())
          .addKeyValue("cycleId", context.getCycle().id())
          .addKeyValue("collection_control", context.getCycle().controlId())
          .addKeyValue("collection_read_ordinal", ordinal)
          .addKeyValue("collection_observed_at", observedAt)
          .addKeyValue("outcome", acquisition.getValue())
          .addKeyValue("affected_count", observation.matches().size())
          .addKeyValue("partial_count", observation.failures().size())
          .log("Calendar observation read");
      boolean acquired = false;
      if (supplementFailure == null) {
        acquired =
            record(
                target,
                ordinal,
                CollectionPhaseEnum.ACQUISITION,
                acquisition,
                (long) observation.matches().size(),
                (long) observation.failures().size(),
                observedAt,
                AcquisitionFailure.calendarReason(observation.failures()));
      } else {
        recordFailure(target, ordinal, observedAt, supplementFailure, observation, null);
      }
      CollectionStageEnum stage = stageMapper.toStage(target.kind());
      SportingObservation.CalendarOutcome outcome =
          submitOnce(
              target.scopeId(),
              stage,
              ordinal,
              () ->
                  sporting.calendar(
                      target.poolId(), sourceContext(ordinal, observedAt), observation));
      if (outcome != null) {
        Instant integratedAt = clock.instant();
        if (outcome.outcomes().stream().anyMatch(SportingObservation.Outcome::finalResultChanged)) {
          onFinalChange.run();
        }
        long accepted = outcome.acceptedCount() + outcome.unchangedCount();
        long rejected = outcome.rejectedCount() + outcome.staleCount();
        if (rejected == 0 && !outcome.absenceReconciled() && requiresReconciliation(observation)) {
          record(
              target,
              ordinal,
              CollectionPhaseEnum.INTEGRATION,
              CollectionOutcomeEnum.UNCONFIRMED,
              accepted,
              rejected,
              integratedAt,
              "Calendar absence reconciliation was not confirmed");
          return outcome;
        }
        if (accepted > 0 && rejected == 0) {
          acceptedDelay(target, observedAt, integratedAt);
        }
        recordIntegration(
            target.scopeId(),
            stage,
            ordinal,
            integratedAt,
            measuredOutcome(accepted, rejected),
            accepted,
            rejected,
            firstRefusal(outcome.outcomes()),
            acquired
                    && acquisition == CollectionOutcomeEnum.SUCCESS
                    && rejected == 0
                    && comparison != null
                ? List.of(comparison)
                : List.of());
      }
      return outcome;
    } finally {
      submission.end();
    }
  }

  /** F02 preserves history for a wholly empty reconstruction, including no context slots. */
  private boolean requiresReconciliation(Calendar observation) {
    boolean emptyReconstruction =
        context.getCycle().mode() == CollectionModeEnum.INITIAL_IMPORT
            && observation.matches().isEmpty()
            && observation.contextSlots().isEmpty();
    return observation.complete() && !emptyReconstruction;
  }

  /**
   * Acquires official standings independently from calendar success.
   *
   * @param target independently selected standings scope
   * @param ordinal order allocated before this resource was read
   * @param readStandings reads the selected table from the provider's shared publication
   */
  public void collectStandings(
      Target target,
      long ordinal,
      Function<Target, ProviderObservation<SportingObservation.Standings>> readStandings) {
    collectStandings(target, ordinal, readStandings, null);
  }

  /** Receipt to confirmed F02 response, once per handoff, including unchanged observations. */
  private void acceptedDelay(Target target, Instant observedAt, Instant integratedAt) {
    if (integratedAt.isBefore(observedAt)) {
      return;
    }
    CollectionMetrics.record(
        () ->
            meters
                .timer(
                    "collection.integration.delay",
                    "provider",
                    target.provider().getValue(),
                    "role",
                    target.kind().getValue())
                .record(Duration.between(observedAt, integratedAt)));
  }

  /** Only accepted, independently compared tables can confirm a shared reference. */
  public void collectStandings(
      Target target,
      long ordinal,
      Function<Target, ProviderObservation<SportingObservation.Standings>> readStandings,
      @Nullable Publication comparison) {
    ProviderObservation<SportingObservation.Standings> read;
    try {
      read = readStandings.apply(target);
    } catch (RuntimeException failure) {
      acquisitionFailed(target, ordinal, failure);
      return;
    }
    SportingObservation.Standings observation = read.observation();
    Instant observedAt = read.observedAt();
    boolean acquired =
        record(
            target,
            ordinal,
            CollectionPhaseEnum.ACQUISITION,
            CollectionOutcomeEnum.SUCCESS,
            (long) observation.rows().size(),
            0L,
            observedAt,
            null);
    CollectionStageEnum stage = stageMapper.toStage(target.kind());
    SportingObservation.Outcome outcome =
        submitOnce(
            target.scopeId(),
            stage,
            ordinal,
            () ->
                sporting.standings(
                    target.poolId(), sourceContext(ordinal, observedAt), observation));
    if (outcome != null) {
      Instant integratedAt = clock.instant();
      if (accepted(outcome)) {
        acceptedDelay(target, observedAt, integratedAt);
      }
      recordIntegration(
          target.scopeId(),
          stage,
          ordinal,
          integratedAt,
          accepted(outcome) ? CollectionOutcomeEnum.SUCCESS : CollectionOutcomeEnum.FAILED,
          null,
          null,
          outcome.reasonType(),
          acquired && accepted(outcome) && comparison != null ? List.of(comparison) : List.of());
    }
  }

  /** Submits the qualified catalog and returns pools only after F02 reconciles absence. */
  public Set<UUID> submitCatalog(Target target, long ordinal, DiscoverSeasonSources.Read read) {
    return submitCatalog(target, ordinal, read, ignored -> {});
  }

  /** Expose eligible comparisons only after both discovery acknowledgements. */
  public Set<UUID> submitCatalog(
      Target target,
      long ordinal,
      DiscoverSeasonSources.Read read,
      Consumer<List<Publication>> registered) {
    boolean acquired =
        record(
            new CollectionBackend.Result(
                target.scopeId(),
                CollectionStageEnum.DISCOVERY,
                CollectionPhaseEnum.ACQUISITION,
                ordinal,
                read.observedAt(),
                read.catalog().complete()
                    ? CollectionOutcomeEnum.SUCCESS
                    : CollectionOutcomeEnum.PARTIAL,
                read.reasonType(),
                read.reason(),
                (long) read.catalog().pools().size(),
                null));
    SportingObservation.CatalogOutcome outcome =
        submitOnce(
            target.scopeId(),
            CollectionStageEnum.DISCOVERY,
            ordinal,
            () ->
                sporting.catalog(
                    target.sourceBindingId(),
                    sourceContext(ordinal, read.observedAt()),
                    read.catalog()));
    if (outcome == null) {
      return null;
    }
    long accepted = outcome.outcomes().stream().filter(PassageObservations::accepted).count();
    long rejected = outcome.outcomes().size() - accepted;
    Set<UUID> pools =
        outcome.outcomes().stream()
            .filter(PassageObservations::accepted)
            .map(SportingObservation.Outcome::resourceId)
            .filter(Objects::nonNull)
            .collect(Collectors.toUnmodifiableSet());
    List<Publication> pairs = acquired ? sharedPublications(read, outcome, pools) : List.of();
    boolean integrated =
        recordIntegration(
            target.scopeId(),
            CollectionStageEnum.DISCOVERY,
            ordinal,
            clock.instant(),
            measuredOutcome(accepted, rejected),
            accepted,
            rejected,
            firstRefusal(outcome.outcomes()),
            pairs);
    if (acquired && integrated && outcome.absenceReconciled() && rejected == 0) {
      registered.accept(pairs);
    }
    return outcome.absenceReconciled() ? pools : null;
  }

  /** A pool code can recur in other rounds. Correlate a complete acknowledgement by position. */
  private static List<Publication> sharedPublications(
      DiscoverSeasonSources.Read read,
      SportingObservation.CatalogOutcome outcome,
      Set<UUID> acceptedPools) {
    List<SportingObservation.Pool> pools = read.catalog().pools();
    if (read.sharedPages().isEmpty()
        || !outcome.absenceReconciled()
        || outcome.outcomes().size() != pools.size()
        || acceptedPools.size() != pools.size()) {
      return List.of();
    }
    List<Publication> publications = new ArrayList<>();
    for (int i = 0; i < pools.size(); i++) {
      SportingObservation.Pool pool = pools.get(i);
      SportingObservation.Outcome item = outcome.outcomes().get(i);
      if (!pool.poolReference().equals(item.sourceReference())) {
        return List.of();
      }
      URI individual = pool.calendarUrl();
      URI shared = read.sharedPages().get(individual);
      if (shared != null) {
        // Discovery alone can retain an identical pair, never establish a comparison.
        publications.add(new Publication(item.resourceId(), individual, shared, false, null));
      }
    }
    return publications;
  }

  private static URI firstRefusal(List<SportingObservation.Outcome> outcomes) {
    return outcomes.stream()
        .map(SportingObservation.Outcome::reasonType)
        .filter(Objects::nonNull)
        .findFirst()
        .orElse(null);
  }

  /**
   * Recognizes only explicit F02 acceptance or unchanged identity outcomes.
   *
   * @param outcome actual F02 response
   * @return whether this identity was accepted
   */
  public static boolean accepted(SportingObservation.Outcome outcome) {
    return outcome.outcome() == ObservationOutcomeEnum.ACCEPTED
        || outcome.outcome() == ObservationOutcomeEnum.UNCHANGED;
  }

  /**
   * Classifies measured parts consistently for catalogs, calendars and cumulative detail evidence.
   *
   * @param obtained usable or unchanged parts
   * @param rejected unusable or refused parts
   * @return success with no rejection, otherwise failure or partial success according to usable
   *     parts
   */
  public static CollectionOutcomeEnum measuredOutcome(long obtained, long rejected) {
    if (rejected == 0) {
      return CollectionOutcomeEnum.SUCCESS;
    }
    if (obtained == 0) {
      return CollectionOutcomeEnum.FAILED;
    }
    return CollectionOutcomeEnum.PARTIAL;
  }

  /**
   * Records the failed observation through its backend owner. A failed evidence write carries the
   * original safe acquisition diagnostic for investigation.
   *
   * @param target affected stage and scope
   * @param ordinal original pre-read order
   * @param failure absorbed failure; raw messages and causes are never logged
   */
  public void acquisitionFailed(Target target, long ordinal, RuntimeException failure) {
    acquisitionFailed(target, ordinal, failure, null);
  }

  /** A proven contradiction is distinct from an unavailable comparison or transport failure. */
  public void acquisitionFailed(
      Target target, long ordinal, RuntimeException failure, @Nullable Publication contradiction) {
    recordFailure(target, ordinal, clock.instant(), failure, null, contradiction);
  }

  private void recordFailure(
      Target target,
      long ordinal,
      Instant observedAt,
      RuntimeException failure,
      @Nullable Calendar partial,
      @Nullable Publication contradiction) {
    record(
        new CollectionBackend.Result(
            target.scopeId(),
            stageMapper.toStage(target.kind()),
            CollectionPhaseEnum.ACQUISITION,
            ordinal,
            observedAt,
            partial == null ? CollectionOutcomeEnum.FAILED : CollectionOutcomeEnum.PARTIAL,
            AcquisitionFailure.reasonType(failure),
            AcquisitionFailure.reason(failure),
            partial == null ? null : (long) partial.matches().size(),
            partial == null ? null : (long) partial.failures().size(),
            null,
            contradiction == null ? List.of() : List.of(contradiction)),
        failure);
  }

  /** A context conflict stops the passage. Other failures remain scoped integration evidence. */
  public static CollectionOutcomeEnum submissionFailure(CollectionBackendFailure failure) {
    return switch (failure.getKind()) {
      case CONFLICT -> throw failure;
      case REJECTED -> CollectionOutcomeEnum.FAILED;
      case UNCONFIRMED -> CollectionOutcomeEnum.UNCONFIRMED;
    };
  }

  SportingObservation.Context sourceContext(long ordinal, Instant observedAt) {
    return new SportingObservation.Context(context.activeId(), ordinal, observedAt, null);
  }

  /**
   * Attempts one sporting write. Only loss of the admitted context stops independent work.
   *
   * @return confirmed response, or null after recording a refused or unconfirmed exchange
   */
  <T> T submitOnce(UUID scope, CollectionStageEnum stage, long ordinal, Supplier<T> submit) {
    try {
      return submit.get();
    } catch (CollectionBackendFailure failure) {
      record(
          scope,
          stage,
          ordinal,
          CollectionPhaseEnum.INTEGRATION,
          submissionFailure(failure),
          null,
          null,
          clock.instant(),
          AcquisitionFailure.diagnostic(failure));
      return null;
    }
  }

  /**
   * Preserves F02's typed content refusal independently from unavailable integration transport.
   *
   * @param scope actual sporting or source owner
   * @param stage independently integrated role
   * @param ordinal original source-read order
   * @param integratedAt F02 acknowledgement time, independent of subsequent work
   * @param outcome measured F02 acceptance or refusal
   * @param obtained accepted items, or unknown
   * @param rejected refused items, or unknown
   * @param reasonType original safe F02 problem type; no diagnostic wording is parsed
   */
  void recordIntegration(
      UUID scope,
      CollectionStageEnum stage,
      long ordinal,
      Instant integratedAt,
      CollectionOutcomeEnum outcome,
      Long obtained,
      Long rejected,
      URI reasonType) {
    recordIntegration(
        scope, stage, ordinal, integratedAt, outcome, obtained, rejected, reasonType, null);
  }

  private boolean recordIntegration(
      UUID scope,
      CollectionStageEnum stage,
      long ordinal,
      Instant integratedAt,
      CollectionOutcomeEnum outcome,
      Long obtained,
      Long rejected,
      URI reasonType,
      List<Publication> sharedPublications) {
    return record(
        new CollectionBackend.Result(
            scope,
            stage,
            CollectionPhaseEnum.INTEGRATION,
            ordinal,
            integratedAt,
            outcome,
            reasonType,
            reasonType == null ? null : reasonType.toString(),
            obtained,
            rejected,
            null,
            sharedPublications));
  }

  /**
   * Records only actual attempt evidence; reporting failure cannot replay the underlying operation.
   *
   * @param target stable owner scope
   * @param ordinal original pre-read ordinal
   * @param phase independently reported phase
   * @param outcome actual phase result
   * @param obtained measured accepted/usable items, or null
   * @param rejected measured unusable items, or null
   * @param observedAt actual completion of this phase
   * @param reason safe provider or integration diagnostic, absent on success
   */
  boolean record(
      Target target,
      long ordinal,
      CollectionPhaseEnum phase,
      CollectionOutcomeEnum outcome,
      Long obtained,
      Long rejected,
      Instant observedAt,
      String reason) {
    return record(
        target.scopeId(),
        stageMapper.toStage(target.kind()),
        ordinal,
        phase,
        outcome,
        obtained,
        rejected,
        observedAt,
        reason);
  }

  /**
   * Records a frozen or backend-resolved child scope without inventing a collection target kind.
   *
   * @param scope stable backend owner
   * @param stage actual stage
   * @param ordinal original read order
   * @param phase actual phase
   * @param outcome measured result
   * @param obtained usable count or null
   * @param rejected rejected count or null
   * @param observedAt actual phase time
   * @param reason safe diagnostic
   */
  private boolean record(
      UUID scope,
      CollectionStageEnum stage,
      long ordinal,
      CollectionPhaseEnum phase,
      CollectionOutcomeEnum outcome,
      Long obtained,
      Long rejected,
      Instant observedAt,
      String reason) {
    return record(
        new CollectionBackend.Result(
            scope,
            stage,
            phase,
            ordinal,
            observedAt,
            outcome,
            outcome == CollectionOutcomeEnum.SUCCESS
                ? null
                : URI.create("urn:blockout:acquisition:" + outcome.getValue()),
            reason,
            obtained,
            rejected));
  }

  /**
   * The backend diagnoses committed results. The collector reports a rejected or uncertain evidence
   * exchange once, with the original acquisition diagnostic when available.
   *
   * @param result safe typed evidence including its original reason category
   * @return whether the backend acknowledged this evidence
   */
  public boolean record(CollectionBackend.Result result) {
    return record(result, null);
  }

  private boolean record(
      CollectionBackend.Result result, @Nullable RuntimeException acquisitionFailure) {
    if (result.outcome() != CollectionOutcomeEnum.SUCCESS) {
      incomplete = true;
    }
    try {
      backend.record(context.activeId(), result);
      return true;
    } catch (CollectionBackendFailure failure) {
      incomplete = true;
      String outcome =
          switch (failure.getKind()) {
            case CONFLICT -> throw failure;
            case REJECTED -> "rejected";
            case UNCONFIRMED -> "unconfirmed";
          };
      if (missingEvidence == null
          && result.stage() == CollectionStageEnum.STANDINGS
          && conditionalStandings.contains(result.scopeId())) {
        missingEvidence = failure;
      }
      log.atError()
          .addKeyValue("operation", "collection_result")
          .addKeyValue("cycleId", context.getCycle().id())
          .addKeyValue("collection_control", context.getCycle().controlId())
          .addKeyValue("scope", result.scopeId())
          .addKeyValue("stage", result.stage().getValue())
          .addKeyValue("phase", result.phase().getValue())
          .addKeyValue("outcome", outcome)
          .addKeyValue(
              "reason",
              acquisitionFailure == null ? null : AcquisitionFailure.diagnostic(acquisitionFailure))
          .log("Collection evidence write failed");
      return false;
    }
  }
}
