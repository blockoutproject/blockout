package com.blockout.collector.acquisition.lnv;

import static com.blockout.collector.acquisition.application.PassageObservations.accepted;
import static com.blockout.collector.acquisition.application.PassageObservations.measuredOutcome;
import static com.blockout.collector.acquisition.application.PassageObservations.submissionFailure;

import com.blockout.collector.acquisition.application.AcquisitionFailure;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.CompetitionPassage;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderObservation;
import com.blockout.collector.acquisition.application.PublicationReads;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.acquisition.lnv.LnvAcquisition.DocumentTab;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.openapitools.jackson.nullable.JsonNullable;

/** Collects selected LNV publications and their sporting observations and document references. */
@RequiredArgsConstructor
final class LnvPassage implements CompetitionPassage {
  private final LnvAcquisition lnv;
  private final PassageObservations observations;
  private final Runnable requireActive;
  private final LongSupplier nextReadOrdinal;
  private final Clock clock;
  private final Map<URI, List<Target>> groups = new LinkedHashMap<>();
  private final Set<UUID> readMatches = new LinkedHashSet<>();
  private final Map<UUID, Target> scheduledDetails = new LinkedHashMap<>();
  private final Deque<Runnable> matchForms = new ArrayDeque<>();
  private final Deque<Runnable> sheetIndexes = new ArrayDeque<>();
  // Ordinals start at one. A due table can use the first read, a conditional one needs a change.
  private final Map<UUID, Long> standingsAfter = new HashMap<>();
  private final Map<UUID, Map<CollectionPhaseEnum, DetailTotal>> totals = new LinkedHashMap<>();
  private LnvAcquisition.DocumentIndexes indexes;

  private record Publication(URI url, List<Target> scopes) {}

  @Override
  public void add(Target target) {
    if (target.kind() == CollectionTargetKindEnum.DETAILS) {
      scheduledDetails.put(target.matchId(), target);
    } else if (target.kind() == CollectionTargetKindEnum.CALENDAR
        || target.kind() == CollectionTargetKindEnum.STANDINGS) {
      if (target.kind() == CollectionTargetKindEnum.STANDINGS) {
        standingsAfter.put(target.poolId(), 0L);
      }
      group(target);
    }
  }

  @Override
  public void groupConditionalStandings(Target target) {
    group(target);
  }

  private void group(Target target) {
    groups.computeIfAbsent(target.url(), ignored -> new ArrayList<>()).add(target);
  }

  @Override
  public void reuse(PageRead page) {
    List<Target> group = groups.get(page.url());
    if (group == null) {
      return;
    }
    List<Target> scopes = scopesForRead(group, page.ordinal());
    group.removeIf(target -> target.kind() == CollectionTargetKindEnum.CALENDAR);
    if (!scopes.isEmpty()) {
      consume(scopes, lnv.fromPage(page.document(), page.url(), page.observedAt()), page.ordinal());
    }
  }

  @Override
  public void collect(boolean periodic, Predicate<Target> present) {
    collectCalendars(periodic, present);
    collectDetails(present, false);
    collectDetails(present, true);
    collectRemainingStandings();
    collectDocuments(matchForms);
    // A shared index keeps its original ordinal. Read it after every match form so its
    // information sheets are still current for later groups in the same championship.
    collectDocuments(sheetIndexes);
  }

  private void collectDetails(Predicate<Target> present, boolean pointsFollowUp) {
    for (Target target : scheduledDetails.values()) {
      if (target.pointsFollowUp() == pointsFollowUp && present.test(target)) {
        collectScheduledDetail(target);
      }
    }
  }

  private void collectCalendars(boolean periodic, Predicate<Target> present) {
    List<Publication> calendars = new ArrayList<>();
    for (Map.Entry<URI, List<Target>> group : groups.entrySet()) {
      List<Target> scopes = group.getValue();
      scopes.removeIf(present.negate());
      if (scopes.stream().anyMatch(target -> target.kind() == CollectionTargetKindEnum.CALENDAR)) {
        calendars.add(new Publication(group.getKey(), scopes));
      }
    }
    int readers = periodic && independentPools(calendars) ? 2 : 1;
    // Consuming an LNV calendar may immediately need the available connection for a detail.
    PublicationReads.collect(calendars, readers, this::prepareRead, requireActive);
  }

  /** Keeps a table shared with another calendar page in that pool's existing read order. */
  private static boolean independentPools(List<Publication> publications) {
    Map<UUID, URI> pages = new HashMap<>();
    for (Publication publication : publications) {
      for (Target target : publication.scopes()) {
        URI earlier = pages.putIfAbsent(target.poolId(), publication.url());
        if (earlier != null && !earlier.equals(publication.url())) {
          return false;
        }
      }
    }
    return true;
  }

  /** Reads each remaining official page once, after all admitted match changes. */
  private void collectRemainingStandings() {
    for (Map.Entry<URI, List<Target>> entry : groups.entrySet()) {
      List<Target> scopes =
          entry.getValue().stream()
              .filter(target -> target.kind() == CollectionTargetKindEnum.STANDINGS)
              .filter(target -> standingsAfter.containsKey(target.poolId()))
              .toList();
      if (!scopes.isEmpty()) {
        read(entry.getKey(), scopes, nextReadOrdinal.getAsLong()).run();
      }
    }
  }

  private Supplier<Runnable> prepareRead(Publication publication) {
    long ordinal = nextReadOrdinal.getAsLong();
    List<Target> scopes = scopesForRead(publication.scopes(), ordinal);
    return () -> read(publication.url(), scopes, ordinal);
  }

  private Runnable read(URI url, List<Target> scopes, long ordinal) {
    // The passage thread allocated the ordinal before dispatch to this reader.
    requireActive.run();
    LnvAcquisition.Resource resource;
    try {
      resource = lnv.read(url);
    } catch (CancellationException stopped) {
      throw stopped;
    } catch (RuntimeException failure) {
      return () ->
          scopes.forEach(target -> observations.acquisitionFailed(target, ordinal, failure));
    }
    return () -> consume(scopes, resource, ordinal);
  }

  private void consume(List<Target> scopes, LnvAcquisition.Resource resource, long ordinal) {
    for (Target target : scopes) {
      requireActive.run();
      if (target.kind() == CollectionTargetKindEnum.CALENDAR) {
        calendar(target, resource, ordinal);
      } else {
        standings(target, resource, ordinal);
      }
    }
  }

  private void standings(Target target, LnvAcquisition.Resource resource, long ordinal) {
    ProviderObservation<SportingObservation.Standings> read;
    try {
      read = resource.standings(target);
    } catch (RuntimeException failure) {
      observations.acquisitionFailed(target, ordinal, failure);
      return;
    }
    observations.submitStandings(target, ordinal, read, null);
  }

  /** Claim tables at dispatch so an in-flight read cannot satisfy a later score change. */
  private List<Target> scopesForRead(List<Target> group, long ordinal) {
    List<Target> scopes = new ArrayList<>();
    for (Target target : group) {
      if (target.kind() == CollectionTargetKindEnum.CALENDAR) {
        scopes.add(target);
      } else {
        Long after = standingsAfter.get(target.poolId());
        if (after != null && ordinal > after) {
          standingsAfter.remove(target.poolId());
          scopes.add(target);
        }
      }
    }
    return scopes;
  }

  /**
   * Uses backend-resolved match identities for first details and final-score follow-ups.
   *
   * @param target admitted pool
   * @param resource one shared provider page
   * @param ordinal pre-read order
   */
  private void calendar(Target target, LnvAcquisition.Resource resource, long ordinal) {
    LnvAcquisition.Calendar read;
    try {
      read = resource.calendar(target);
    } catch (RuntimeException failure) {
      observations.acquisitionFailed(target, ordinal, failure);
      return;
    }
    SportingObservation.CalendarOutcome outcome =
        observations.submitCalendar(
            target,
            ordinal,
            read.observation(),
            read.observedAt(),
            () -> standingsAfter.put(target.poolId(), ordinal));
    if (outcome == null) {
      return;
    }
    Map<String, SportingObservation.Match> matches = new LinkedHashMap<>();
    read.observation().matches().forEach(match -> matches.put(match.nativeMatchReference(), match));
    List<SportingObservation.Outcome> resolved = new ArrayList<>();
    for (SportingObservation.Outcome item : outcome.outcomes()) {
      if (!accepted(item) || item.resourceId() == null) {
        continue;
      }
      SportingObservation.Match match = matches.get(item.sourceReference());
      if (match == null) {
        continue;
      }
      resolved.add(item);
      boolean first = Boolean.TRUE.equals(item.created());
      URI detailUrl = first ? match.detailUrl() : item.sportingDetailFollowUpUrl();
      if (detailUrl != null) {
        Target scheduled = scheduledDetails.get(item.resourceId());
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
    }
    if (read.documentCompetition() != null && !resolved.isEmpty()) {
      sheetIndexes.addLast(() -> informationSheets(target, read, resolved));
    }
  }

  private void collectDocuments(Deque<Runnable> documents) {
    while (!documents.isEmpty()) {
      documents.removeFirst().run();
    }
  }

  /**
   * Sends only qualified auxiliary codes, keeping the original index timestamp on reused bytes.
   *
   * @param target admitted calendar owner
   * @param calendar independently acquired sporting identities and dates
   * @param resolved matches with an acknowledged F02 identity
   */
  private void informationSheets(
      Target target, LnvAcquisition.Calendar calendar, List<SportingObservation.Outcome> resolved) {
    requireActive.run();
    if (indexes == null) {
      indexes = lnv.documentIndexes(nextReadOrdinal);
    }
    LnvAcquisition.DocumentRead read = indexes.informationSheets(target, calendar);
    if (read == null) {
      return;
    }
    long ordinal = read.readOrdinal();
    Map<String, SportingObservation.InformationSheet> sheets;
    try {
      sheets = read.sheets().value();
    } catch (RuntimeException failure) {
      for (SportingObservation.Outcome item : resolved) {
        addEvidence(
            item.resourceId(),
            ordinal,
            CollectionPhaseEnum.ACQUISITION,
            CollectionOutcomeEnum.FAILED,
            read.observedAt(),
            AcquisitionFailure.reasonType(failure),
            "Information-sheet index: " + AcquisitionFailure.diagnostic(failure));
      }
      return;
    }
    for (SportingObservation.Outcome item : resolved) {
      SportingObservation.InformationSheet sheet = sheets.get(item.sourceReference());
      if (sheet == null) {
        continue;
      }
      requireActive.run();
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
  private void collectScheduledDetail(Target target) {
    SportingObservation.Outcome outcome = collectDetailOnce(target, !target.pointsFollowUp());
    if (outcome != null && outcome.sportingDetailFollowUpUrl() != null) {
      collectSportingDetail(
          target.toBuilder().url(outcome.sportingDetailFollowUpUrl()).build(), false);
    }
  }

  private SportingObservation.Outcome collectDetailOnce(Target target, boolean includeDocuments) {
    return readMatches.add(target.matchId())
        ? collectSportingDetail(target, includeDocuments)
        : null;
  }

  private SportingObservation.Outcome collectSportingDetail(
      Target target, boolean includeDocuments) {
    long ordinal = nextReadOrdinal.getAsLong();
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
      deferDocument(target, resource, ordinal, DocumentTab.SCORESHEET);
      deferDocument(target, resource, ordinal, DocumentTab.DATA_VOLLEY);
    }
    return outcome;
  }

  private void deferDocument(
      Target target, LnvAcquisition.Resource resource, long pageOrdinal, DocumentTab tab) {
    Supplier<LnvAcquisition.Detail> submission;
    try {
      submission = resource.prepareDocument(target, tab);
    } catch (RuntimeException failure) {
      detailAcquisitionFailed(target, pageOrdinal, failure, false);
      return;
    }
    if (submission != null) {
      matchForms.addLast(
          () -> collectMatchPart(target, nextReadOrdinal.getAsLong(), submission, false));
    }
  }

  private SportingObservation.Outcome collectMatchPart(
      Target target, long ordinal, Supplier<LnvAcquisition.Detail> readPart, boolean sportingRead) {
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
      Target target, long ordinal, RuntimeException failure, boolean sportingRead) {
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
          observations.detail(match, ordinal, observedAt, observation);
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

  /** Publishes each match and phase once so later document successes preserve earlier refusals. */
  @Override
  public void flushEvidence() {
    for (Map.Entry<UUID, Map<CollectionPhaseEnum, DetailTotal>> match : totals.entrySet()) {
      for (Map.Entry<CollectionPhaseEnum, DetailTotal> phase : match.getValue().entrySet()) {
        DetailTotal total = phase.getValue();
        CollectionOutcomeEnum outcome = measuredOutcome(total.obtained, total.rejected);
        if (total.unconfirmed) {
          outcome = CollectionOutcomeEnum.UNCONFIRMED;
        }
        observations.record(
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
                total.sportingDetailAttemptedAt,
                null));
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
}
