package com.blockout.collector.acquisition.application;

import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.ObservationOutcomeEnum;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.ScopedSpan;
import io.micrometer.tracing.Tracer;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.openapitools.jackson.nullable.JsonNullable;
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
   * Executes supported stages from the frozen selection and attempts ordinary completion. Provider
   * pages are consumed in scope. LNV optional requests keep only interpreted inputs and detached
   * forms. An acknowledged closure can include partial or failed target results.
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
      SeasonalResources resources = new SeasonalResources(context);
      List<CollectionBackend.Target> selected = resources.frozenSelection();
      boolean periodic = context.getCycle().mode() == CollectionModeEnum.PERIODIC;
      boolean fastFfvb =
          periodic
              && selected.stream()
                  .anyMatch(
                      target ->
                          target.provider() == CollectionProviderEnum.FFVB
                              && isFastCalendar(target));
      ffvbActivity.run(fastFfvb, () -> resources.collect(selected, periodic));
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

  private record Publication(URI url, List<CollectionBackend.Target> scopes) {}

  /** Groups only frozen scopes and reuses their qualified discovery responses. */
  private final class SeasonalResources {
    private final CollectorLifecycle.AdmittedCycle context;
    private final Map<UUID, Set<UUID>> reconciledPools = new LinkedHashMap<>();
    private final Map<URI, List<CollectionBackend.Target>> ffvbGroups = new LinkedHashMap<>();
    private final Map<URI, DiscoverSeasonSources.PageRead> deferredFfvbPages =
        new LinkedHashMap<>();
    private final Map<URI, List<CollectionBackend.Target>> lnvGroups = new LinkedHashMap<>();
    private final Map<UUID, CollectionBackend.Target> lnvStandings = new LinkedHashMap<>();
    private final LnvEnrichment enrichment;

    private SeasonalResources(CollectorLifecycle.AdmittedCycle context) {
      this.context = context;
      enrichment = new LnvEnrichment(context);
    }

    private void collect(List<CollectionBackend.Target> selected, boolean periodic) {
      for (CollectionBackend.Target target : selected) {
        if (target.kind() == CollectionTargetKindEnum.DISCOVERY) {
          // A shared page can submit sporting data before either catalogue phase is recorded.
          Set<UUID> present =
              readAndSubmitCatalog(
                  context, target, page -> consumeSharedPage(target.provider(), page));
          if (present != null) {
            reconciledPools.put(target.sourceBindingId(), present);
          }
        }
      }
      collectRemaining(periodic);
      collectLnvDetails(selected, false);
      collectLnvDetails(selected, true);
      collectRemainingStandings();
      enrichment.collectOptional();
      for (CollectionBackend.Target target : selected) {
        if ((target.kind() == CollectionTargetKindEnum.CLUB_SHEET
                || target.kind() == CollectionTargetKindEnum.GEOCODING)
            && remainsPresent(target, reconciledPools)) {
          seasonless(context, target);
        }
      }
      enrichment.flushEvidence();
      lifecycle.complete(context, clock.instant());
    }

    private void collectLnvDetails(
        List<CollectionBackend.Target> selected, boolean pointsFollowUp) {
      for (CollectionBackend.Target target : selected) {
        if (target.provider() == CollectionProviderEnum.LNV
            && target.kind() == CollectionTargetKindEnum.DETAILS
            && target.pointsFollowUp() == pointsFollowUp
            && remainsPresent(target, reconciledPools)) {
          enrichment.collectScheduledDetail(target);
        }
      }
    }

    private List<CollectionBackend.Target> frozenSelection() {
      List<CollectionBackend.Target> selected = new ArrayList<>();
      long page = 0;
      CollectionBackend.TargetPage targets;
      do {
        targets = backend.targets(context.getCycle().id(), page++);
        selected.addAll(targets.items());
        targets.items().forEach(this::addOrdinary);
        targets
            .afterFinalScoreStandings()
            .forEach(target -> lnvStandings.put(target.poolId(), target));
      } while (targets.hasNext());
      return selected;
    }

    private void addOrdinary(CollectionBackend.Target target) {
      if (target.kind() == CollectionTargetKindEnum.DETAILS
          && target.provider() == CollectionProviderEnum.LNV) {
        enrichment.scheduledDetails.put(target.matchId(), target);
      }
      if (target.kind() != CollectionTargetKindEnum.CALENDAR
          && target.kind() != CollectionTargetKindEnum.STANDINGS) {
        return;
      }
      List<CollectionBackend.Target> scopes =
          switch (target.provider()) {
            case FFVB ->
                ffvbGroups.computeIfAbsent(ffvb.resourceUrl(target), key -> new ArrayList<>());
            case LNV -> {
              if (target.kind() == CollectionTargetKindEnum.STANDINGS) {
                lnvStandings.put(target.poolId(), target);
              }
              yield lnvGroups.computeIfAbsent(target.url(), key -> new ArrayList<>());
            }
          };
      scopes.add(target);
    }

    private void consumeSharedPage(
        CollectionProviderEnum provider, DiscoverSeasonSources.PageRead page) {
      URI url = page.url();
      switch (provider) {
        case FFVB -> {
          List<CollectionBackend.Target> scopes = ffvbGroups.get(url);
          if (scopes != null) {
            if (onlyPointsFollowUps(scopes)) {
              deferredFfvbPages.putIfAbsent(url, page);
            } else {
              ffvbGroups.remove(url);
              FfvbAcquisition.Resource resource =
                  ffvb.fromPage(page.document(), url, page.observedAt());
              prepareFfvb(resource, scopes);
              consumeFfvb(context, scopes, resource, page.ordinal());
            }
          }
        }
        case LNV -> {
          List<CollectionBackend.Target> scopes = lnvGroups.remove(url);
          if (scopes != null) {
            enrichment.standingsAttempted(scopes, page.ordinal());
            consumeLnv(
                context,
                scopes,
                lnv.fromPage(page.document(), url, page.observedAt()),
                page.ordinal(),
                enrichment);
          }
        }
      }
    }

    private void collectRemaining(boolean periodic) {
      List<Publication> ffvbPublications = new ArrayList<>();
      List<Publication> ordinary = new ArrayList<>();
      List<Publication> followUps = new ArrayList<>();
      ffvbGroups.forEach(
          (url, targets) -> {
            List<CollectionBackend.Target> scopes = stillPresent(targets);
            if (!scopes.isEmpty()) {
              Publication publication = new Publication(url, scopes);
              if (scopes.stream().anyMatch(CollectPassage::isFastCalendar)) {
                ffvbPublications.add(publication);
              } else if (onlyPointsFollowUps(scopes)) {
                followUps.add(publication);
              } else {
                ordinary.add(publication);
              }
            }
          });
      ffvbPublications.addAll(ordinary);
      int ffvbReaders = periodic ? FfvbPassageActivity.MAX_CONCURRENT_READS : 1;
      Function<Publication, Supplier<Runnable>> ffvbRead =
          publication -> () -> readFfvb(publication);
      collectPublications(ffvbPublications, ffvbReaders, ffvbRead, true);
      collectPublications(followUps, ffvbReaders, ffvbRead, true);
      List<Publication> lnvCalendars = new ArrayList<>();
      Iterator<Map.Entry<URI, List<CollectionBackend.Target>>> pending =
          lnvGroups.entrySet().iterator();
      while (pending.hasNext()) {
        Map.Entry<URI, List<CollectionBackend.Target>> group = pending.next();
        List<CollectionBackend.Target> scopes = stillPresent(group.getValue());
        if (scopes.stream()
            .anyMatch(target -> target.kind() == CollectionTargetKindEnum.CALENDAR)) {
          pending.remove();
          lnvCalendars.add(new Publication(group.getKey(), scopes));
        }
      }
      int lnvReaders = periodic && independentPools(lnvCalendars) ? 2 : 1;
      // Consuming an LNV calendar may immediately need the available connection for a detail.
      collectPublications(lnvCalendars, lnvReaders, this::prepareLnvRead, false);
    }

    /** Keeps a table shared with another calendar page in that pool's existing read order. */
    private static boolean independentPools(List<Publication> publications) {
      Set<UUID> seen = new LinkedHashSet<>();
      for (Publication publication : publications) {
        List<UUID> pools =
            publication.scopes().stream().map(CollectionBackend.Target::poolId).toList();
        if (pools.stream().anyMatch(seen::contains)) {
          return false;
        }
        seen.addAll(pools);
      }
      return true;
    }

    private boolean onlyPointsFollowUps(List<CollectionBackend.Target> scopes) {
      return scopes.stream().allMatch(CollectionBackend.Target::pointsFollowUp);
    }

    /** Reads each remaining official page once, after all admitted match changes. */
    private void collectRemainingStandings() {
      for (UUID pool : enrichment.standingsAfter.keySet()) {
        CollectionBackend.Target target = lnvStandings.get(pool);
        if (target != null) {
          List<CollectionBackend.Target> scopes =
              lnvGroups.computeIfAbsent(target.url(), key -> new ArrayList<>());
          if (!scopes.contains(target)) {
            scopes.add(target);
          }
        }
      }
      for (Map.Entry<URI, List<CollectionBackend.Target>> entry : lnvGroups.entrySet()) {
        List<CollectionBackend.Target> scopes = stillPresent(entry.getValue());
        if (!scopes.isEmpty()) {
          prepareLnvRead(new Publication(entry.getKey(), scopes)).get().run();
        }
      }
    }

    private List<CollectionBackend.Target> stillPresent(List<CollectionBackend.Target> scopes) {
      return scopes.stream().filter(target -> remainsPresent(target, reconciledPools)).toList();
    }

    /**
     * Keeps a bounded number of independent publications in flight. Only the passage thread submits
     * results. A failed submission closes the readers before the passage can finish.
     */
    private void collectPublications(
        List<Publication> publications,
        int width,
        Function<Publication, Supplier<Runnable>> prepareRead,
        boolean refillBeforeSubmitting) {
      if (width == 1 || publications.size() <= 1) {
        publications.forEach(publication -> prepareRead.apply(publication).get().run());
        return;
      }
      try (ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor()) {
        ExecutorCompletionService<Runnable> completed = new ExecutorCompletionService<>(readers);
        Consumer<Publication> schedule =
            publication -> completed.submit(prepareRead.apply(publication)::get);
        Iterator<Publication> pending = publications.iterator();
        Runnable refill =
            () -> {
              if (pending.hasNext()) {
                schedule.accept(pending.next());
              }
            };
        try {
          for (int i = 0; i < width && pending.hasNext(); i++) {
            schedule.accept(pending.next());
          }
          for (int i = 0; i < publications.size(); i++) {
            Runnable submit = completed.take().get();
            lifecycle.requireActive();
            if (refillBeforeSubmitting) {
              refill.run();
            }
            submit.run();
            if (!refillBeforeSubmitting) {
              refill.run();
            }
          }
        } finally {
          readers.shutdownNow();
        }
      } catch (InterruptedException stopped) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("Publication collection interrupted", stopped);
      } catch (ExecutionException failed) {
        throw new IllegalStateException("Publication reader failed", failed.getCause());
      }
    }

    /** Captures the read or failure for this publication under its original pre-read order. */
    private Runnable readFfvb(Publication publication) {
      DiscoverSeasonSources.PageRead shared = deferredFfvbPages.get(publication.url());
      long ordinal = shared == null ? context.nextReadOrdinal() : shared.ordinal();
      FfvbAcquisition.Resource resource;
      try {
        resource =
            shared == null
                ? ffvb.read(publication.url())
                : ffvb.fromPage(shared.document(), publication.url(), shared.observedAt());
      } catch (RuntimeException failure) {
        return () -> {
          lifecycle.requireActive();
          publication
              .scopes()
              .forEach(target -> acquisitionFailed(context, target, ordinal, failure));
        };
      }
      prepareFfvb(resource, publication.scopes());
      return () -> consumeFfvb(context, publication.scopes(), resource, ordinal);
    }

    private void prepareFfvb(
        FfvbAcquisition.Resource resource, List<CollectionBackend.Target> scopes) {
      lifecycle.requireActive();
      if (Thread.currentThread().isInterrupted()) {
        throw new CancellationException("FFVB publication read cancelled");
      }
      resource.prepareExport(scopes);
    }

    private Supplier<Runnable> prepareLnvRead(Publication publication) {
      long ordinal = context.nextReadOrdinal();
      enrichment.standingsAttempted(publication.scopes(), ordinal);
      return () -> readLnv(publication, ordinal);
    }

    private Runnable readLnv(Publication publication, long ordinal) {
      LnvAcquisition.Resource resource;
      try {
        resource = lnv.read(publication.url());
      } catch (RuntimeException failure) {
        return () ->
            publication
                .scopes()
                .forEach(target -> acquisitionFailed(context, target, ordinal, failure));
      }
      return () -> consumeLnv(context, publication.scopes(), resource, ordinal, enrichment);
    }
  }

  /**
   * Acquires one seasonless target with its original current locality revision. A null permitted
   * municipality means no provider call or attempt evidence; technical failures submit no F02
   * withdrawal and independent clubs may still proceed. Reports acquisition and F02 acceptance
   * separately, preserving partial field refusals and never replaying an uncertain mutation.
   *
   * @param context admitted seasonless capability
   * @param target exact club and currently permitted context from the target read
   */
  private void seasonless(
      CollectorLifecycle.AdmittedCycle context, CollectionBackend.Target target) {
    if (target.kind() == CollectionTargetKindEnum.GEOCODING && target.municipality() == null) {
      return;
    }
    lifecycle.requireActive();
    long ordinal = context.nextReadOrdinal();
    SportingObservation.Club sheet;
    SportingObservation.Locality point;
    try {
      if (target.kind() == CollectionTargetKindEnum.CLUB_SHEET) {
        sheet = clubs.read(target.clubReference());
        point = null;
      } else {
        sheet = null;
        point =
            geocoder.read(
                target.address(),
                target.municipality(),
                target.postalCode(),
                target.localityRevision());
      }
    } catch (RuntimeException failure) {
      acquisitionFailed(context, target, ordinal, failure);
      return;
    }
    Instant observedAt = clock.instant();
    record(
        context,
        target,
        ordinal,
        CollectionPhaseEnum.ACQUISITION,
        CollectionOutcomeEnum.SUCCESS,
        null,
        null,
        observedAt,
        point == null ? null : "IGN location: " + point.outcome().getValue());
    SportingObservation.Context evidence = sourceContext(context, ordinal, observedAt);
    lifecycle.requireActive();
    CollectionStageEnum stage = stageMapper.toStage(target.kind());
    SportingObservation.Outcome outcome =
        submitOnce(
            context,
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
      recordIntegration(context, target.scopeId(), stage, ordinal, result, null, null, reasonType);
    } else {
      record(
          context,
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

  /**
   * Applies newly confirmed absence to all remaining reads in the frozen selection.
   *
   * @param target originally admitted scope
   * @param presentPools only successfully reconciled seasonal catalogs
   * @return whether no complete catalog has removed this scope
   */
  private boolean remainsPresent(
      CollectionBackend.Target target, Map<UUID, Set<UUID>> presentPools) {
    Set<UUID> present = presentPools.get(target.sourceBindingId());
    return target.poolId() == null || present == null || present.contains(target.poolId());
  }

  /**
   * Consumes selected FFVB scopes immediately, discarding the shared page afterward.
   *
   * @param context admitted passage
   * @param scopes already eligible targets only
   * @param resource shared provider read
   * @param ordinal original pre-read order
   */
  private void consumeFfvb(
      CollectorLifecycle.AdmittedCycle context,
      List<CollectionBackend.Target> scopes,
      FfvbAcquisition.Resource resource,
      long ordinal) {
    List<CollectionBackend.Target> ordered =
        scopes.stream().sorted(Comparator.comparing(target -> !isFastCalendar(target))).toList();
    for (CollectionBackend.Target target : ordered) {
      lifecycle.requireActive();
      if (target.kind() == CollectionTargetKindEnum.CALENDAR) {
        calendar(context, target, resource, ordinal);
      } else {
        collectStandings(context, target, ordinal, resource::standings);
      }
    }
  }

  private static boolean isFastCalendar(CollectionBackend.Target target) {
    return target.kind() == CollectionTargetKindEnum.CALENDAR && target.fastWindow();
  }

  /**
   * Consumes selected professional scopes without retaining other groups' sporting rows.
   *
   * @param context admitted passage
   * @param scopes already eligible targets only
   * @param resource shared provider read
   * @param ordinal original pre-read order
   * @param enrichment optional LNV work owned by this passage
   */
  private void consumeLnv(
      CollectorLifecycle.AdmittedCycle context,
      List<CollectionBackend.Target> scopes,
      LnvAcquisition.Resource resource,
      long ordinal,
      LnvEnrichment enrichment) {
    for (CollectionBackend.Target target : scopes) {
      lifecycle.requireActive();
      if (target.kind() == CollectionTargetKindEnum.CALENDAR) {
        enrichment.calendar(target, resource, ordinal);
      } else {
        collectStandings(context, target, ordinal, resource::standings);
      }
    }
  }

  /**
   * Acquires and submits one calendar without replaying sporting writes.
   *
   * @param context admitted capability
   * @param target exact pool context retained through both phases
   * @param resource one shared read, discarded after its selected scopes
   * @param ordinal order allocated before this resource was read
   */
  private void calendar(
      CollectorLifecycle.AdmittedCycle context,
      CollectionBackend.Target target,
      FfvbAcquisition.Resource resource,
      long ordinal) {
    ProviderObservation<SportingObservation.Calendar> read;
    try {
      read = resource.calendar(target);
    } catch (RuntimeException failure) {
      acquisitionFailed(context, target, ordinal, failure);
      return;
    }
    SportingObservation.Calendar observation = read.observation();
    Instant observedAt = read.observedAt();
    // Keep supplier reads outside the correlation scope for the internal submission.
    ScopedSpan submission = tracer.startScopedSpan("collection.calendar.submit");
    try {
      log.atInfo()
          .addKeyValue("operation", "collection_calendar_read")
          .addKeyValue("provider", target.provider().getValue())
          .addKeyValue("stage", CollectionStageEnum.CALENDAR.getValue())
          .addKeyValue("phase", CollectionPhaseEnum.ACQUISITION.getValue())
          .addKeyValue("scope", target.scopeId())
          .addKeyValue("cycleId", context.getCycle().id())
          .addKeyValue("collection_read_ordinal", ordinal)
          .addKeyValue("collection_observed_at", observedAt)
          .addKeyValue("collection_fast_window", target.fastWindow())
          .addKeyValue(
              "outcome",
              (observation.acquisitionSuccessful()
                      ? CollectionOutcomeEnum.SUCCESS
                      : CollectionOutcomeEnum.PARTIAL)
                  .getValue())
          .addKeyValue("affected_count", observation.matches().size())
          .addKeyValue("partial_count", observation.failures().size())
          .log("FFVB calendar observation read");
      submitCalendar(context, target, ordinal, observation, observedAt);
    } finally {
      submission.end();
    }
  }

  /**
   * Submits independent calendar acquisition and integration evidence without a write retry.
   *
   * @param context admitted passage
   * @param target selected pool
   * @param ordinal original read order
   * @param observation interpreted calendar
   * @param observedAt actual source read time
   * @return confirmed resolved identities, or null after unconfirmed/refused transport
   */
  private SportingObservation.CalendarOutcome submitCalendar(
      CollectorLifecycle.AdmittedCycle context,
      CollectionBackend.Target target,
      long ordinal,
      SportingObservation.Calendar observation,
      Instant observedAt) {
    record(
        context,
        target,
        ordinal,
        CollectionPhaseEnum.ACQUISITION,
        observation.acquisitionSuccessful()
            ? CollectionOutcomeEnum.SUCCESS
            : CollectionOutcomeEnum.PARTIAL,
        (long) observation.matches().size(),
        (long) observation.failures().size(),
        observedAt,
        observation.failures().isEmpty()
            ? null
            : observation.failures().getFirst().reasonType().toString());
    CollectionStageEnum stage = stageMapper.toStage(target.kind());
    SportingObservation.CalendarOutcome outcome =
        submitOnce(
            context,
            target.scopeId(),
            stage,
            ordinal,
            () ->
                sporting.calendar(
                    target.poolId(), sourceContext(context, ordinal, observedAt), observation));
    if (outcome != null) {
      long accepted = outcome.acceptedCount() + outcome.unchangedCount();
      long rejected = outcome.rejectedCount() + outcome.staleCount();
      recordIntegration(
          context,
          target.scopeId(),
          stage,
          ordinal,
          measuredOutcome(accepted, rejected),
          accepted,
          rejected,
          firstRefusal(outcome.outcomes()));
    }
    return outcome;
  }

  /**
   * Acquires official standings independently from calendar success.
   *
   * @param context admitted capability
   * @param target independently selected standings scope
   * @param ordinal order allocated before this resource was read
   * @param readStandings reads the selected table from the provider's shared publication
   */
  private void collectStandings(
      CollectorLifecycle.AdmittedCycle context,
      CollectionBackend.Target target,
      long ordinal,
      Function<CollectionBackend.Target, ProviderObservation<SportingObservation.Standings>>
          readStandings) {
    ProviderObservation<SportingObservation.Standings> read;
    try {
      read = readStandings.apply(target);
    } catch (RuntimeException failure) {
      acquisitionFailed(context, target, ordinal, failure);
      return;
    }
    submitStandings(context, target, ordinal, read.observation(), read.observedAt());
  }

  /**
   * Retains independent official standings evidence and acceptance.
   *
   * @param context admitted passage
   * @param target selected table
   * @param ordinal original read order
   * @param observation official publication
   * @param observedAt actual source read time
   */
  private void submitStandings(
      CollectorLifecycle.AdmittedCycle context,
      CollectionBackend.Target target,
      long ordinal,
      SportingObservation.Standings observation,
      Instant observedAt) {
    record(
        context,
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
            context,
            target.scopeId(),
            stage,
            ordinal,
            () ->
                sporting.standings(
                    target.poolId(), sourceContext(context, ordinal, observedAt), observation));
    if (outcome != null) {
      recordIntegration(
          context,
          target.scopeId(),
          stage,
          ordinal,
          accepted(outcome) ? CollectionOutcomeEnum.SUCCESS : CollectionOutcomeEnum.FAILED,
          null,
          null,
          outcome.reasonType());
    }
  }

  /**
   * Integrates catalog presence before remaining reads; shared pages serve admitted scopes inline.
   *
   * @param context admitted passage
   * @param target selected binding
   * @param consume immediate shared-page consumer for already admitted scopes
   * @return reconciled present pool IDs, or null when absence is not established
   */
  private Set<UUID> readAndSubmitCatalog(
      CollectorLifecycle.AdmittedCycle context,
      CollectionBackend.Target target,
      Consumer<DiscoverSeasonSources.PageRead> consume) {
    long ordinal = context.nextReadOrdinal();
    DiscoverSeasonSources.Read read;
    try {
      read =
          discovery.catalog(
              target,
              context.getCycle().mode() == CollectionModeEnum.INITIAL_IMPORT,
              context::nextReadOrdinal,
              consume);
    } catch (CollectionBackendFailure failure) {
      throw failure;
    } catch (RuntimeException failure) {
      acquisitionFailed(context, target, ordinal, failure);
      return null;
    }
    record(
        context,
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
            context,
            target.scopeId(),
            CollectionStageEnum.DISCOVERY,
            ordinal,
            () ->
                sporting.catalog(
                    target.sourceBindingId(),
                    sourceContext(context, ordinal, read.observedAt()),
                    read.catalog()));
    if (outcome == null) {
      return null;
    }
    long accepted = outcome.outcomes().stream().filter(this::accepted).count();
    long rejected = outcome.outcomes().size() - accepted;
    recordIntegration(
        context,
        target.scopeId(),
        CollectionStageEnum.DISCOVERY,
        ordinal,
        measuredOutcome(accepted, rejected),
        accepted,
        rejected,
        firstRefusal(outcome.outcomes()));
    if (!outcome.absenceReconciled()) {
      return null;
    }
    Set<UUID> pools = new LinkedHashSet<>();
    outcome.outcomes().stream()
        .filter(this::accepted)
        .map(SportingObservation.Outcome::resourceId)
        .filter(Objects::nonNull)
        .forEach(pools::add);
    return pools;
  }

  private URI firstRefusal(List<SportingObservation.Outcome> outcomes) {
    return outcomes.stream()
        .map(SportingObservation.Outcome::reasonType)
        .filter(Objects::nonNull)
        .findFirst()
        .orElse(null);
  }

  /** Owns LNV sporting reads, optional requests and evidence for one passage. */
  private final class LnvEnrichment {
    private final CollectorLifecycle.AdmittedCycle context;
    private final Set<UUID> readTeams = new LinkedHashSet<>();
    private final Set<UUID> readMatches = new LinkedHashSet<>();
    private final Map<UUID, CollectionBackend.Target> scheduledDetails = new LinkedHashMap<>();
    private final Deque<Runnable> optional = new ArrayDeque<>();
    private final Map<UUID, Long> standingsAfter = new LinkedHashMap<>();
    private final Map<UUID, Map<CollectionPhaseEnum, DetailTotal>> totals = new LinkedHashMap<>();
    private LnvAcquisition.DocumentIndexes indexes;

    private LnvEnrichment(CollectorLifecycle.AdmittedCycle context) {
      this.context = context;
    }

    /** A scheduled attempt can satisfy only changes that preceded the actual supplier read. */
    private void standingsAttempted(List<CollectionBackend.Target> scopes, long ordinal) {
      for (CollectionBackend.Target target : scopes) {
        if (target.kind() == CollectionTargetKindEnum.STANDINGS) {
          standingsAfter.computeIfPresent(
              target.poolId(), (pool, after) -> ordinal > after ? null : after);
        }
      }
    }

    /**
     * Uses only backend-resolved identities for first details and once-per-team media reads.
     *
     * @param target admitted pool
     * @param resource one shared provider page
     * @param ordinal pre-read order
     */
    private void calendar(
        CollectionBackend.Target target, LnvAcquisition.Resource resource, long ordinal) {
      LnvAcquisition.Calendar read;
      try {
        read = resource.calendar(target);
      } catch (RuntimeException failure) {
        acquisitionFailed(context, target, ordinal, failure);
        return;
      }
      SportingObservation.CalendarOutcome outcome =
          submitCalendar(context, target, ordinal, read.observation(), read.observedAt());
      if (outcome == null) {
        return;
      }
      if (outcome.outcomes().stream().anyMatch(SportingObservation.Outcome::finalResultChanged)) {
        standingsAfter.put(target.poolId(), ordinal);
      }
      Map<String, SportingObservation.Match> matches = new LinkedHashMap<>();
      read.observation()
          .matches()
          .forEach(match -> matches.put(match.nativeMatchReference(), match));
      for (SportingObservation.Outcome item : outcome.outcomes()) {
        if (!accepted(item)) {
          continue;
        }
        SportingObservation.Match match = matches.get(item.sourceReference());
        if (match == null) {
          continue;
        }
        boolean first = Boolean.TRUE.equals(item.created());
        URI detailUrl = first ? match.detailUrl() : item.sportingDetailFollowUpUrl();
        if (item.resourceId() != null && detailUrl != null) {
          CollectionBackend.Target scheduled = scheduledDetails.get(item.resourceId());
          if (scheduled != null) {
            collectDetailOnce(scheduled, !scheduled.pointsFollowUp());
          } else {
            collectDetailOnce(
                target.toBuilder()
                    .scopeId(item.resourceId())
                    .matchId(item.resourceId())
                    .kind(CollectionTargetKindEnum.DETAILS)
                    .nativeMatchReference(match.nativeMatchReference())
                    .url(detailUrl)
                    .build(),
                first);
          }
        }
        deferImage(item.homeTeamId(), read.logos().get(match.home().nativeTeamReference()));
        deferImage(item.awayTeamId(), read.logos().get(match.away().nativeTeamReference()));
      }
      if (read.documentCompetition() != null) {
        optional.addLast(() -> informationSheets(target, read, outcome));
      }
    }

    private void deferImage(UUID team, URI url) {
      if (team != null && url != null && readTeams.add(team)) {
        optional.addLast(() -> image(team, url));
      }
    }

    private void collectOptional() {
      while (!optional.isEmpty()) {
        lifecycle.requireActive();
        optional.removeFirst().run();
      }
    }

    /**
     * Sends only qualified auxiliary codes, keeping the original index timestamp on reused bytes.
     *
     * @param target admitted calendar owner
     * @param calendar independently acquired sporting identities and dates
     * @param outcome actual F02 identity resolutions
     */
    private void informationSheets(
        CollectionBackend.Target target,
        LnvAcquisition.Calendar calendar,
        SportingObservation.CalendarOutcome outcome) {
      long ordinal = context.nextReadOrdinal();
      LnvAcquisition.DocumentRead read;
      try {
        if (indexes == null) {
          indexes = lnv.documentIndexes(context::nextReadOrdinal);
        }
        read = indexes.informationSheets(target, calendar);
      } catch (RuntimeException failure) {
        for (SportingObservation.Outcome item : outcome.outcomes()) {
          if (accepted(item) && item.resourceId() != null) {
            addEvidence(
                item.resourceId(),
                ordinal,
                CollectionPhaseEnum.ACQUISITION,
                CollectionOutcomeEnum.FAILED,
                clock.instant(),
                AcquisitionFailure.reasonType(failure),
                "Information-sheet index: " + AcquisitionFailure.diagnostic(failure));
          }
        }
        return;
      }
      if (read == null) {
        return;
      }
      ordinal = read.readOrdinal();
      for (SportingObservation.Outcome item : outcome.outcomes()) {
        SportingObservation.InformationSheet sheet = read.observation().get(item.sourceReference());
        if (!accepted(item) || item.resourceId() == null || sheet == null) {
          continue;
        }
        lifecycle.requireActive();
        addEvidence(
            item.resourceId(),
            ordinal,
            CollectionPhaseEnum.ACQUISITION,
            CollectionOutcomeEnum.SUCCESS,
            read.observedAt(),
            null,
            null);
        submitDetail(
            item.resourceId(),
            ordinal,
            read.observedAt(),
            SportingObservation.Facts.builder().informationSheet(JsonNullable.of(sheet)).build(),
            "Information-sheet association: ");
      }
    }

    /** A direct detail can discover a new total. Give it one later sporting-only read. */
    private void collectScheduledDetail(CollectionBackend.Target target) {
      SportingObservation.Outcome outcome = collectDetailOnce(target, !target.pointsFollowUp());
      if (outcome != null && outcome.sportingDetailFollowUpUrl() != null) {
        collectSportingDetail(
            target.toBuilder().url(outcome.sportingDetailFollowUpUrl()).build(), false);
      }
    }

    private SportingObservation.Outcome collectDetailOnce(
        CollectionBackend.Target target, boolean includeDocuments) {
      return readMatches.add(target.matchId())
          ? collectSportingDetail(target, includeDocuments)
          : null;
    }

    private SportingObservation.Outcome collectSportingDetail(
        CollectionBackend.Target target, boolean includeDocuments) {
      lifecycle.requireActive();
      long ordinal = context.nextReadOrdinal();
      LnvAcquisition.Resource resource;
      try {
        resource = lnv.read(target.url());
      } catch (RuntimeException failure) {
        detailAcquisitionFailed(target, ordinal, failure, true);
        return null;
      }
      SportingObservation.Outcome outcome =
          collectMatchPart(target, ordinal, () -> resource.detail(target), true);
      if (outcome != null && outcome.finalResultChanged()) {
        standingsAfter.put(target.poolId(), ordinal);
      }
      if (includeDocuments) {
        deferDocument(target, resource, ordinal, "Scoresheet");
        deferDocument(target, resource, ordinal, "DataVolley");
      }
      return outcome;
    }

    private void deferDocument(
        CollectionBackend.Target target,
        LnvAcquisition.Resource resource,
        long pageOrdinal,
        String label) {
      Supplier<LnvAcquisition.Detail> submission;
      try {
        submission = resource.prepareDocument(target, label);
      } catch (RuntimeException failure) {
        detailAcquisitionFailed(target, pageOrdinal, failure, false);
        return;
      }
      if (submission != null) {
        optional.addLast(
            () -> collectMatchPart(target, context.nextReadOrdinal(), submission, false));
      }
    }

    private SportingObservation.Outcome collectMatchPart(
        CollectionBackend.Target target,
        long ordinal,
        Supplier<LnvAcquisition.Detail> readPart,
        boolean sportingRead) {
      LnvAcquisition.Detail read;
      try {
        read = readPart.get();
      } catch (RuntimeException failure) {
        detailAcquisitionFailed(target, ordinal, failure, sportingRead);
        return null;
      }
      if (read == null) {
        return null;
      }
      DetailTotal total =
          addEvidence(
              target.matchId(),
              ordinal,
              CollectionPhaseEnum.ACQUISITION,
              read.complete() ? CollectionOutcomeEnum.SUCCESS : CollectionOutcomeEnum.PARTIAL,
              read.observedAt(),
              read.complete() ? null : URI.create("urn:blockout:acquisition:structure"),
              read.complete() ? null : "Invalid independent detail fields");
      if (sportingRead) {
        total.sportingDetailAttemptedAt = read.observedAt();
      }
      return submitDetail(target.matchId(), ordinal, read.observedAt(), read.observation(), "");
    }

    private void detailAcquisitionFailed(
        CollectionBackend.Target target,
        long ordinal,
        RuntimeException failure,
        boolean sportingRead) {
      Instant attemptedAt = clock.instant();
      DetailTotal total =
          addEvidence(
              target.matchId(),
              ordinal,
              CollectionPhaseEnum.ACQUISITION,
              CollectionOutcomeEnum.FAILED,
              attemptedAt,
              AcquisitionFailure.reasonType(failure),
              AcquisitionFailure.diagnostic(failure));
      if (sportingRead) {
        total.sportingDetailAttemptedAt = attemptedAt;
      }
    }

    /** Records one detail write and retains its acknowledged sporting outcome. */
    private SportingObservation.Outcome submitDetail(
        UUID match,
        long ordinal,
        Instant observedAt,
        SportingObservation.Facts observation,
        String diagnosticPrefix) {
      try {
        SportingObservation.Outcome outcome =
            sporting.detail(match, sourceContext(context, ordinal, observedAt), observation);
        boolean accepted = accepted(outcome);
        URI reasonType = outcome.reasonType();
        String reason = reasonType == null ? null : reasonType.toString();
        if (!accepted && !diagnosticPrefix.isEmpty()) {
          reason = diagnosticPrefix + (reason == null ? outcome.outcome().toString() : reason);
        }
        addEvidence(
            match,
            ordinal,
            CollectionPhaseEnum.INTEGRATION,
            accepted ? CollectionOutcomeEnum.SUCCESS : CollectionOutcomeEnum.FAILED,
            clock.instant(),
            reasonType,
            reason);
        return outcome;
      } catch (CollectionBackendFailure failure) {
        addEvidence(
            match,
            ordinal,
            CollectionPhaseEnum.INTEGRATION,
            submissionFailure(failure),
            clock.instant(),
            null,
            diagnosticPrefix + AcquisitionFailure.diagnostic(failure));
        return null;
      }
    }

    /**
     * Reports cumulative measured parts through the existing per-match DETAILS stage.
     *
     * @param match resolved F02 match identity
     * @param ordinal original source-read order
     * @param phase independent acquisition or integration phase
     * @param outcome one actual part's outcome
     * @param observedAt original observation or integration completion time
     * @param reasonType original typed refusal, absent for unclassified failures
     * @param reason safe failure diagnostic, retained across later successes
     * @return the aggregate for the addressed match and phase
     */
    private DetailTotal addEvidence(
        UUID match,
        long ordinal,
        CollectionPhaseEnum phase,
        CollectionOutcomeEnum outcome,
        Instant observedAt,
        URI reasonType,
        String reason) {
      DetailTotal total =
          totals
              .computeIfAbsent(match, ignored -> new LinkedHashMap<>())
              .computeIfAbsent(phase, ignored -> new DetailTotal());
      if (outcome == CollectionOutcomeEnum.SUCCESS || outcome == CollectionOutcomeEnum.PARTIAL) {
        total.obtained++;
      }
      if (outcome != CollectionOutcomeEnum.SUCCESS) {
        total.rejected++;
        total.reason = reason;
        if (reasonType != null) {
          total.reasonType = reasonType;
        }
      }
      total.unconfirmed |= outcome == CollectionOutcomeEnum.UNCONFIRMED;
      if (ordinal > total.readOrdinal) {
        total.readOrdinal = ordinal;
        total.observedAt = observedAt;
      }
      return total;
    }

    /**
     * Publishes each stable match/phase once after its independent parts have completed, so reused
     * older XML cannot hide a refusal behind an already recorded newer detail ordinal.
     */
    private void flushEvidence() {
      for (Map.Entry<UUID, Map<CollectionPhaseEnum, DetailTotal>> match : totals.entrySet()) {
        for (Map.Entry<CollectionPhaseEnum, DetailTotal> phase : match.getValue().entrySet()) {
          DetailTotal total = phase.getValue();
          CollectionOutcomeEnum outcome = measuredOutcome(total.obtained, total.rejected);
          if (total.unconfirmed) {
            outcome = CollectionOutcomeEnum.UNCONFIRMED;
          }
          record(
              context,
              new CollectionBackend.Result(
                  match.getKey(),
                  CollectionStageEnum.DETAILS,
                  phase.getKey(),
                  total.readOrdinal,
                  total.observedAt,
                  outcome,
                  total.reasonType,
                  total.reason,
                  total.obtained,
                  total.rejected,
                  total.sportingDetailAttemptedAt));
        }
      }
    }

    /**
     * Uploads only a new supplier image read, using its original bounded bytes directly.
     *
     * @param team backend-resolved team selected once for this passage
     * @param url published native image
     */
    private void image(UUID team, URI url) {
      long ordinal = context.nextReadOrdinal();
      ProviderObservation<byte[]> read;
      try {
        read = lnv.image(url);
      } catch (RuntimeException failure) {
        record(
            context,
            team,
            CollectionStageEnum.LOGO,
            ordinal,
            CollectionPhaseEnum.ACQUISITION,
            CollectionOutcomeEnum.FAILED,
            null,
            null,
            clock.instant(),
            AcquisitionFailure.diagnostic(failure));
        return;
      }
      if (read == null) {
        return;
      }
      record(
          context,
          team,
          CollectionStageEnum.LOGO,
          ordinal,
          CollectionPhaseEnum.ACQUISITION,
          CollectionOutcomeEnum.SUCCESS,
          null,
          null,
          read.observedAt(),
          null);
      SportingObservation.Outcome outcome =
          submitOnce(
              context,
              team,
              CollectionStageEnum.LOGO,
              ordinal,
              () ->
                  sporting.logo(
                      team,
                      sourceContext(context, ordinal, read.observedAt()),
                      read.observation()));
      if (outcome != null) {
        recordIntegration(
            context,
            team,
            CollectionStageEnum.LOGO,
            ordinal,
            accepted(outcome) ? CollectionOutcomeEnum.SUCCESS : CollectionOutcomeEnum.FAILED,
            null,
            null,
            outcome.reasonType());
      }
    }
  }

  /** Measured independent parts for one match and one phase, discarded at passage completion. */
  private static final class DetailTotal {
    private long readOrdinal;
    private Instant observedAt;
    private Instant sportingDetailAttemptedAt;
    private long obtained;
    private long rejected;
    private boolean unconfirmed;
    private URI reasonType;
    private String reason;
  }

  /**
   * Recognizes only explicit F02 acceptance or unchanged identity outcomes.
   *
   * @param outcome actual F02 response
   * @return whether this identity was accepted
   */
  private boolean accepted(SportingObservation.Outcome outcome) {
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
  private CollectionOutcomeEnum measuredOutcome(long obtained, long rejected) {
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
   * @param context admitted capability
   * @param target affected stage and scope
   * @param ordinal original pre-read order
   * @param failure absorbed failure; raw messages and causes are never logged
   */
  private void acquisitionFailed(
      CollectorLifecycle.AdmittedCycle context,
      CollectionBackend.Target target,
      long ordinal,
      RuntimeException failure) {
    record(
        context,
        new CollectionBackend.Result(
            target.scopeId(),
            stageMapper.toStage(target.kind()),
            CollectionPhaseEnum.ACQUISITION,
            ordinal,
            clock.instant(),
            CollectionOutcomeEnum.FAILED,
            AcquisitionFailure.reasonType(failure),
            AcquisitionFailure.reason(failure),
            null,
            null),
        failure);
  }

  /** A context conflict stops the passage. Other failures remain scoped integration evidence. */
  private CollectionOutcomeEnum submissionFailure(CollectionBackendFailure failure) {
    return switch (failure.getKind()) {
      case CONFLICT -> throw failure;
      case REJECTED -> CollectionOutcomeEnum.FAILED;
      case UNCONFIRMED -> CollectionOutcomeEnum.UNCONFIRMED;
    };
  }

  private SportingObservation.Context sourceContext(
      CollectorLifecycle.AdmittedCycle context, long ordinal, Instant observedAt) {
    return new SportingObservation.Context(context.getCycle().id(), ordinal, observedAt, null);
  }

  /**
   * Attempts one sporting write. Only loss of the admitted context stops independent work.
   *
   * @return confirmed response, or null after recording a refused or unconfirmed exchange
   */
  private <T> T submitOnce(
      CollectorLifecycle.AdmittedCycle context,
      UUID scope,
      CollectionStageEnum stage,
      long ordinal,
      Supplier<T> submit) {
    try {
      return submit.get();
    } catch (CollectionBackendFailure failure) {
      record(
          context,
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
   * @param context admitted passage
   * @param scope actual sporting or source owner
   * @param stage independently integrated role
   * @param ordinal original source-read order
   * @param outcome measured F02 acceptance or refusal
   * @param obtained accepted items, or unknown
   * @param rejected refused items, or unknown
   * @param reasonType original safe F02 problem type; no diagnostic wording is parsed
   */
  private void recordIntegration(
      CollectorLifecycle.AdmittedCycle context,
      UUID scope,
      CollectionStageEnum stage,
      long ordinal,
      CollectionOutcomeEnum outcome,
      Long obtained,
      Long rejected,
      URI reasonType) {
    record(
        context,
        new CollectionBackend.Result(
            scope,
            stage,
            CollectionPhaseEnum.INTEGRATION,
            ordinal,
            clock.instant(),
            outcome,
            reasonType,
            reasonType == null ? null : reasonType.toString(),
            obtained,
            rejected));
  }

  /**
   * Records only actual attempt evidence; reporting failure cannot replay the underlying operation.
   *
   * @param context admitted context
   * @param target stable owner scope
   * @param ordinal original pre-read ordinal
   * @param phase independently reported phase
   * @param outcome actual phase result
   * @param obtained measured accepted/usable items, or null
   * @param rejected measured unusable items, or null
   * @param observedAt actual completion of this phase
   * @param reason safe provider or integration diagnostic, absent on success
   */
  private void record(
      CollectorLifecycle.AdmittedCycle context,
      CollectionBackend.Target target,
      long ordinal,
      CollectionPhaseEnum phase,
      CollectionOutcomeEnum outcome,
      Long obtained,
      Long rejected,
      Instant observedAt,
      String reason) {
    record(
        context,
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
   * @param context admitted passage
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
  private void record(
      CollectorLifecycle.AdmittedCycle context,
      UUID scope,
      CollectionStageEnum stage,
      long ordinal,
      CollectionPhaseEnum phase,
      CollectionOutcomeEnum outcome,
      Long obtained,
      Long rejected,
      Instant observedAt,
      String reason) {
    record(
        context,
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
   * @param context admitted control capability
   * @param result safe typed evidence including its original reason category
   */
  private void record(CollectorLifecycle.AdmittedCycle context, CollectionBackend.Result result) {
    record(context, result, null);
  }

  private void record(
      CollectorLifecycle.AdmittedCycle context,
      CollectionBackend.Result result,
      RuntimeException acquisitionFailure) {
    try {
      backend.record(context.getCycle().id(), result);
    } catch (CollectionBackendFailure failure) {
      String outcome =
          switch (failure.getKind()) {
            case CONFLICT -> throw failure;
            case REJECTED -> "rejected";
            case UNCONFIRMED -> "unconfirmed";
          };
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
    }
  }
}
