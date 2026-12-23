package com.blockout.backend.sporting.application.service;

import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.ResultStateEnum;
import com.blockout.backend.notifications.application.ProcessResultAnnouncement;
import com.blockout.backend.notifications.application.ProcessResultAnnouncement.Transition;
import com.blockout.backend.shared.validation.HttpUrl;
import com.blockout.backend.sporting.application.MatchDescription;
import com.blockout.backend.sporting.application.SportingProjectionChanges.Kind;
import com.blockout.backend.sporting.application.exception.SportingResourceNotFoundException;
import com.blockout.backend.sporting.application.model.CalendarObservation;
import com.blockout.backend.sporting.application.model.CalendarState;
import com.blockout.backend.sporting.application.model.MatchDetails;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.MatchObservation.Result;
import com.blockout.backend.sporting.application.model.MatchSchedule;
import com.blockout.backend.sporting.application.model.ObservationOrder;
import com.blockout.backend.sporting.application.model.ObservationOutcome;
import com.blockout.backend.sporting.application.model.SportingClassification;
import com.blockout.backend.sporting.application.model.SportingPublicationChange;
import com.blockout.backend.sporting.application.model.SportingViews;
import com.blockout.backend.sporting.application.port.SportingStore;
import com.blockout.backend.sporting.application.service.EstablishMatchIdentity.IdentifiedMatch;
import com.blockout.backend.sporting.domain.MatchFacts;
import com.blockout.backend.sporting.domain.SportingReferences;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/** Applies match observations and result announcements in the caller's admitted transaction. */
@Service
@Slf4j
@RequiredArgsConstructor
public class AcceptMatchObservation {
  private final SportingStore store;
  private final EstablishMatchIdentity identities;
  private final CheckAcquisitionClassification acquisitionClassification;
  private final MatchContributionAccess contributionContext;
  private final ProcessResultAnnouncement announcements;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  /** Classification and source context supplied by the admitted ingestion command. */
  public record Scope(
      SportingClassification classification,
      CollectionProviderEnum provider,
      boolean reconstruction) {}

  /** Accepted sporting outcome and any missing set points to consider for a further detail read. */
  public record MatchAcceptance(ObservationOutcome outcome, FollowUp followUp) {
    private static MatchAcceptance refused(String reference, boolean stale) {
      return new MatchAcceptance(ObservationOutcome.refused(reference, stale), null);
    }
  }

  /** Identifies the affected pool and its match's last accepted detail URL, when known. */
  public record FollowUp(UUID poolId, URI detailUrl) {}

  private record TeamsHiddenByCalendar(
      UUID poolId, MatchObservation.Context context, ObservationOrder order, Set<UUID> teamIds) {}

  private record FinalResultCommitted(
      UUID matchId,
      UUID poolId,
      CollectionProviderEnum provider,
      MatchObservation.Context context,
      MatchDescription description,
      boolean corrected) {}

  /**
   * Advances the pool's calendar order when the admitted envelope is newer.
   *
   * @param poolId addressed admitted pool
   * @param order backend-resolved token for the envelope
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public void begin(UUID poolId, ObservationOrder order) {
    CalendarState state = store.calendarState(poolId);
    if (state.current() == null || order.compareTo(state.current()) > 0) {
      store.beginCalendar(poolId, order);
    }
  }

  /**
   * Accepts one attributable encounter, refusing superseded work before identity creation.
   *
   * @param poolId admitted contextual pool
   * @param context original read attribution
   * @param expected backend-resolved token from admission
   * @param candidate one distinct noncontradictory source encounter
   * @param scope trusted classification and source context
   * @return sporting outcome and any need for a follow-up read
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public MatchAcceptance accept(
      UUID poolId,
      MatchObservation.Context context,
      ObservationOrder expected,
      CalendarObservation.Match candidate,
      Scope scope) {
    CalendarState state = store.calendarState(poolId);
    if (!expected.equals(state.current())) {
      return MatchAcceptance.refused(candidate.nativeMatchReference(), true);
    }
    SportingViews.MatchView existing =
        store.match(poolId, candidate.nativeMatchReference()).orElse(null);
    ObservationOrder previous = existing == null ? null : store.matchOrder(existing.id());
    if (previous != null && expected.compareTo(previous) < 0) {
      return MatchAcceptance.refused(candidate.nativeMatchReference(), true);
    }
    if (expected.equals(state.completed()) && !expected.equals(previous)) {
      return MatchAcceptance.refused(candidate.nativeMatchReference(), true);
    }
    if (!SportingReferences.qualified(candidate.detailUrl())
        || !acquisitionClassification.acceptsObservation(poolId, scope.classification())) {
      return MatchAcceptance.refused(candidate.nativeMatchReference(), false);
    }
    if (previous != null && expected.equals(previous)) {
      return success(existing, false, null, false, null);
    }
    if (store.pool(poolId).orElseThrow().classification() == null) {
      store.correctClassification(List.of(poolId), List.of(), scope.classification());
    }
    contributionContext.lockDivisionForPool(poolId);
    boolean created = existing == null;
    MatchSchedule schedule = created ? null : store.lockMatchSchedule(existing.id());
    IdentifiedMatch identity =
        identities.identifyMatch(
            poolId, candidate.nativeMatchReference(), candidate.home(), candidate.away(), existing);
    SportingViews.MatchView match = identity.match();
    if (created) {
      schedule = store.lockMatchSchedule(match.id());
    }
    boolean restored = store.restoreCalendarPresence(match.id());
    boolean scheduleChanged =
        acceptSchedule(schedule, expected, context, candidate.facts(), candidate.detailUrl());
    return acceptDetails(
        match,
        context,
        candidate.facts(),
        candidate,
        created,
        candidate.detailUrl() == null ? schedule.detailUrl() : candidate.detailUrl().toString(),
        scope,
        identity.changed() || restored || scheduleChanged);
  }

  /**
   * Reconciles absence only after still-current successful processing. Empty initial reconstruction
   * preserves retained history; an already completed token cannot reconcile twice.
   *
   * @param poolId qualified pool
   * @param context original read attribution
   * @param expected original logical token
   * @param presentReferences exact successful native encounter references
   * @param empty whether the qualified calendar has no matches or context slots
   * @param scope trusted classification and reconstruction context
   * @return whether current completion was recorded
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean finish(
      UUID poolId,
      MatchObservation.Context context,
      ObservationOrder expected,
      Set<String> presentReferences,
      boolean empty,
      Scope scope) {
    CalendarState state = store.calendarState(poolId);
    if (!expected.equals(state.current())
        || !acquisitionClassification.acceptsObservation(poolId, scope.classification())) {
      return false;
    }
    if (empty && scope.reconstruction()) {
      return false;
    }
    if (expected.equals(state.completed())) {
      return false;
    }
    Set<UUID> hiddenTeams =
        store.completeCalendar(poolId, expected, context.observedAt(), presentReferences, empty);
    if (!hiddenTeams.isEmpty()) {
      events.publishEvent(
          new TeamsHiddenByCalendar(poolId, context, expected, Set.copyOf(hiddenTeams)));
    }
    return true;
  }

  @TransactionalEventListener
  void logHiddenTeams(TeamsHiddenByCalendar event) {
    for (UUID teamId : event.teamIds()) {
      log.atInfo()
          .addKeyValue("operation", "sporting_team_visibility")
          .addKeyValue("provider", "ffvb")
          .addKeyValue("scope", event.poolId())
          .addKeyValue("team_id", teamId)
          .addKeyValue("cycleId", event.context().cycleId())
          .addKeyValue("collection_cycle_order", event.order().cycleOrder())
          .addKeyValue("collection_read_ordinal", event.order().readOrdinal())
          .addKeyValue("collection_observed_at", event.context().observedAt())
          .addKeyValue("outcome", "hidden")
          .addKeyValue("reason", "last_visible_participation_removed")
          .log("Completed calendar removed the team's last visible participation");
    }
  }

  @TransactionalEventListener
  void logFinalResult(FinalResultCommitted event) {
    event
        .description()
        .describe(log.atInfo())
        .addKeyValue("operation", "sporting_final_result")
        .addKeyValue("provider", event.provider().getValue())
        .addKeyValue("match_id", event.matchId())
        .addKeyValue("scope", event.poolId())
        .addKeyValue("cycleId", event.context().cycleId())
        .addKeyValue("collection_read_ordinal", event.context().readOrdinal())
        .addKeyValue("collection_observed_at", event.context().observedAt())
        .addKeyValue("outcome", event.corrected() ? "corrected_final" : "became_final")
        .log("Final result committed");
  }

  /**
   * Projects actual stable identities with a field-change result.
   *
   * @param match accepted identity
   * @param changed whether owned state changed
   * @param created whether calendar identification created the match, absent for detail or replay
   * @param finalResultChanged whether this transaction accepted a new or corrected final result
   * @param followUp missing points for an established match, if a further read is useful
   * @return successful contract-shaped application outcome
   */
  private MatchAcceptance success(
      SportingViews.MatchView match,
      boolean changed,
      Boolean created,
      boolean finalResultChanged,
      FollowUp followUp) {
    ObservationOutcome outcome =
        new ObservationOutcome(
            match.reference(),
            changed ? ObservationOutcomeEnum.ACCEPTED : ObservationOutcomeEnum.UNCHANGED,
            match.id(),
            null,
            match.homeTeamId(),
            match.awayTeamId(),
            created,
            finalResultChanged,
            null);
    return new MatchAcceptance(outcome, followUp);
  }

  /**
   * Applies only supplied schedule/reference groups; retained groups retain their old attribution.
   *
   * @param previous current schedule obtained under the retained match lock
   * @param order authoritative token
   * @param context actual source timestamps
   * @param facts independent submitted proposals
   * @param detailUrl qualified reference, null preserves
   * @return whether sporting schedule/reference values changed
   */
  private boolean acceptSchedule(
      MatchSchedule previous,
      ObservationOrder order,
      MatchObservation.Context context,
      MatchObservation.Facts facts,
      URI detailUrl) {
    MatchSchedule.MatchScheduleBuilder next =
        previous.toBuilder()
            .acceptedCycleOrder(order.cycleOrder())
            .acceptedReadOrdinal(order.readOrdinal());
    Instant published = context.providerPublishedAt();
    boolean changed = false;
    if (facts.localDate().isPresent()
        || facts.localTime().isPresent()
        || facts.timeZone() != null) {
      LocalDate date =
          facts.localDate().isPresent() ? facts.localDate().get() : previous.localDate();
      String time = facts.localTime().isPresent() ? facts.localTime().get() : previous.localTime();
      String zone = facts.timeZone() != null ? facts.timeZone() : previous.timeZone();
      changed =
          !Objects.equals(date, previous.localDate())
              || !Objects.equals(time, previous.localTime())
              || !Objects.equals(zone, previous.timeZone());
      next.localDate(date)
          .localTime(time)
          .timeZone(zone)
          .reliableStart(MatchFacts.resolveStart(date, time, zone))
          .scheduleObservedAt(context.observedAt())
          .schedulePublishedAt(published);
    }
    if (detailUrl != null) {
      changed |= !detailUrl.toString().equals(previous.detailUrl());
      next.detailUrl(detailUrl.toString())
          .referenceObservedAt(context.observedAt())
          .referencePublishedAt(published);
    }
    store.saveMatchSchedule(next.build());
    return changed;
  }

  /**
   * Enriches only an already-known encounter without identifying teams or restoring participation.
   *
   * @param observation known match and original read attribution
   * @param expected backend-resolved token for this read
   * @param scope trusted classification and source context
   * @return independent logical-order outcome for the supplied schedule and detail proposals
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public MatchAcceptance detail(
      MatchObservation observation, ObservationOrder expected, Scope scope) {
    SportingViews.MatchView match =
        store.match(observation.matchId()).orElseThrow(SportingResourceNotFoundException::new);
    ObservationOrder current = store.calendarState(match.poolId()).current();
    ObservationOrder previous = store.matchOrder(match.id());
    if ((current != null && expected.compareTo(current) < 0)
        || (previous != null && expected.compareTo(previous) < 0)) {
      return MatchAcceptance.refused(match.reference(), true);
    }
    if (!acquisitionClassification.acceptsObservation(match.poolId(), scope.classification())) {
      return MatchAcceptance.refused(match.reference(), false);
    }
    if (expected.equals(previous)) {
      return success(match, false, null, false, null);
    }
    contributionContext.lockDivisionForPool(match.poolId());
    MatchSchedule schedule = store.lockMatchSchedule(match.id());
    boolean scheduleChanged =
        acceptSchedule(schedule, expected, observation.context(), observation.facts(), null);
    return acceptDetails(
        match,
        observation.context(),
        observation.facts(),
        null,
        null,
        schedule.detailUrl(),
        scope,
        scheduleChanged);
  }

  /**
   * Accepts independent enrichment groups; invalid detail never discards an official overall
   * result.
   *
   * @param match encounter already locked by the enclosing transaction
   * @param context source attribution, never precedence
   * @param calendar accepted participants, absent when only detail facts were submitted
   * @param created whether this calendar item identified the encounter, absent on a detail read
   * @param facts supplied proposals with native presence semantics
   * @param detailUrl accepted match detail reference
   * @param scope trusted provider and reconstruction context for result announcements
   * @param changed whether identity, calendar presence or schedule already changed
   * @return the accepted match outcome, independently of refreshed provenance
   */
  private MatchAcceptance acceptDetails(
      SportingViews.MatchView match,
      MatchObservation.Context context,
      MatchObservation.Facts facts,
      CalendarObservation.Match calendar,
      Boolean created,
      String detailUrl,
      Scope scope,
      boolean changed) {
    UUID matchId = match.id();
    MatchDetails previous = store.matchDetails(matchId);
    MatchDetails.MatchDetailsBuilder next = previous.toBuilder();
    Instant observed = context.observedAt();
    Instant published = context.providerPublishedAt();
    Result result = previous.result();
    boolean finalResultChanged = false;
    if (facts.result().isPresent()) {
      Result proposal = facts.result().get();
      if (proposal == null || usableResult(proposal, scope.provider())) {
        result = normalizeFinality(proposal, scope.provider());
        boolean resultChanged = !Objects.equals(previous.result(), result);
        finalResultChanged = resultChanged && Result.isFinal(result);
        changed |= resultChanged || previous.uninterpretedResult() != null;
        next.result(result)
            .uninterpretedResult(null)
            .resultObservedAt(observed)
            .resultPublishedAt(published);
      } else {
        String label = proposal.specialLabel();
        if (label != null) {
          next.uninterpretedResult(label.substring(0, Math.min(label.length(), 256)));
        }
        diagnose(matchId, "uninterpreted-result");
      }
    }
    List<MatchFacts.SetScore> sets = previous.sets();
    boolean withdrawal = facts.result().isPresent() && facts.result().get() == null;
    if (withdrawal || (facts.sets().isPresent() && facts.sets().get() == null)) {
      sets = null;
      next.setsObservedAt(observed).setsPublishedAt(published);
    } else if (facts.sets().isPresent()) {
      List<MatchFacts.SetScore> proposed = facts.sets().get();
      if (compatible(result, proposed, scope.provider())) {
        sets = proposed;
        next.setsObservedAt(observed).setsPublishedAt(published);
      } else {
        diagnose(matchId, "incompatible-sets");
      }
    }
    if (sets != null && !compatible(result, sets, scope.provider())) {
      sets = null;
      next.setsObservedAt(observed).setsPublishedAt(published);
    }
    changed |= !Objects.equals(previous.sets(), sets);
    next.sets(sets);
    boolean reconstruction = scope.reconstruction();
    boolean missingSetPoints =
        sets == null
            && Result.isFinal(result)
            && result.specialLabel() == null
            && MatchFacts.usableResult(result.homeSets(), result.awaySets(), null)
            && (result.homeSets() > 0 || result.awaySets() > 0);
    if (!missingSetPoints) {
      next.missingSetPointsSince(null);
    } else if (finalResultChanged) {
      next.missingSetPointsSince(reconstruction ? null : observed);
    }
    if (facts.venueName().isPresent() || facts.venueAddress().isPresent()) {
      String name = facts.venueName().isPresent() ? facts.venueName().get() : previous.venueName();
      String address =
          facts.venueAddress().isPresent() ? facts.venueAddress().get() : previous.venueAddress();
      changed |=
          !Objects.equals(previous.venueName(), name)
              || !Objects.equals(previous.venueAddress(), address);
      next.venueName(name)
          .venueAddress(address)
          .venueObservedAt(observed)
          .venuePublishedAt(published);
    }
    if (facts.referees().isPresent()) {
      changed |= !Objects.equals(previous.referees(), facts.referees().get());
      next.referees(facts.referees().get())
          .refereesObservedAt(observed)
          .refereesPublishedAt(published);
    }
    if (facts.professionalStreamUrl().isPresent()) {
      URI value = facts.professionalStreamUrl().get();
      if (SportingReferences.qualified(value)) {
        String url = value == null ? null : value.toString();
        changed |= !Objects.equals(previous.professionalStreamUrl(), url);
        next.professionalStreamUrl(url).streamObservedAt(observed).streamPublishedAt(published);
      } else {
        diagnose(matchId, "invalid-stream-reference");
      }
    }
    boolean documents = false;
    // An auxiliary lookup cannot replace an established code; a named withdrawal still removes it.
    boolean establishedProfessionalCode =
        previous.informationSheet() != null
            && "AALNV".equals(previous.informationSheet().organizerReference());
    if (facts.informationSheet().isPresent()
        && (!establishedProfessionalCode
            || facts.informationSheet().get() == null
            || Objects.equals(previous.informationSheet(), facts.informationSheet().get()))) {
      changed |= !Objects.equals(previous.informationSheet(), facts.informationSheet().get());
      next.informationSheet(facts.informationSheet().get());
      documents = true;
    }
    if (facts.scoresheetUrl().isPresent()) {
      URI value = facts.scoresheetUrl().get();
      if (SportingReferences.qualified(value)) {
        String url = value == null ? null : value.toString();
        changed |= !Objects.equals(previous.scoresheetUrl(), url);
        next.scoresheetUrl(url);
        documents = true;
      } else {
        diagnose(matchId, "invalid-scoresheet-reference");
      }
    }
    if (facts.statisticsUrl().isPresent()) {
      URI value = facts.statisticsUrl().get();
      if (SportingReferences.qualified(value)) {
        String url = value == null ? null : value.toString();
        changed |= !Objects.equals(previous.statisticsUrl(), url);
        next.statisticsUrl(url);
        documents = true;
      } else {
        diagnose(matchId, "invalid-statistics-reference");
      }
    }
    if (documents) {
      next.documentsObservedAt(observed).documentsPublishedAt(published);
    }
    store.saveMatchDetails(next.build());
    if (changed) {
      store.recordSportingChange(match.poolId(), observed);
    }
    boolean previousFinal = Result.isFinal(previous.result());
    // An earlier final still needs F07 processing when it is withdrawn or replaced.
    if (previousFinal || Result.isFinal(result)) {
      announcements.process(
          new Transition(
              match,
              previous.result(),
              result,
              Boolean.TRUE.equals(created),
              reconstruction,
              clock.instant()));
    }
    if (finalResultChanged && !reconstruction) {
      events.publishEvent(
          new SportingPublicationChange(
              scope.provider(),
              match.poolId(),
              context,
              SportingPublicationChange.Kind.FINAL_RESULT));
      MatchDescription description = describeResult(match, calendar, result);
      events.publishEvent(
          new FinalResultCommitted(
              matchId, match.poolId(), scope.provider(), context, description, previousFinal));
    }
    FollowUp followUp = null;
    if (finalResultChanged && !Boolean.TRUE.equals(created) && missingSetPoints) {
      followUp = new FollowUp(match.poolId(), HttpUrl.parse(detailUrl));
    }
    return success(match, changed, created, finalResultChanged, followUp);
  }

  private MatchDescription describeResult(
      SportingViews.MatchView match, CalendarObservation.Match calendar, Result result) {
    String score =
        MatchDescription.score(result.homeSets(), result.awaySets(), result.specialLabel());
    if (calendar != null) {
      return new MatchDescription(
          calendar.home().sourceName(), calendar.away().sourceName(), score);
    }
    // A detail-only correction has no participant labels. Read both in one existing projection.
    var teams = store.presentations(Kind.TEAM, Set.of(match.homeTeamId(), match.awayTeamId()));
    return new MatchDescription(
        teams.get(match.homeTeamId()).names().sourceName(),
        teams.get(match.awayTeamId()).names().sourceName(),
        score);
  }

  private boolean usableResult(Result result, CollectionProviderEnum provider) {
    String notation = result.specialLabel();
    if (notation != null && provider == CollectionProviderEnum.FFVB) {
      return result.homeSets() == null
          && result.awaySets() == null
          && MatchFacts.recognizesFfvbAdministrativeResult(notation);
    }
    return MatchFacts.usableResult(result.homeSets(), result.awaySets(), notation);
  }

  private Result normalizeFinality(Result verified, CollectionProviderEnum provider) {
    // Older FFVB collectors submitted exact administrative scores as unconfirmed.
    if (verified != null
        && provider == CollectionProviderEnum.FFVB
        && verified.specialLabel() != null
        && verified.state() == ResultStateEnum.UNCONFIRMED) {
      return new Result(ResultStateEnum.FINAL, null, null, verified.specialLabel());
    }
    return verified;
  }

  /**
   * Keeps published FFVB set points with a final administrative score, whose winners need not be
   * the winners on court. Ordinary results still require matching totals.
   *
   * @param result current authoritative result, possibly absent or special
   * @param sets supplied or retained detail
   * @param provider trusted sporting authority
   * @return whether the detail may accompany the score
   */
  private boolean compatible(
      Result result, List<MatchFacts.SetScore> sets, CollectionProviderEnum provider) {
    if (result == null) {
      return false;
    }
    return result.specialLabel() == null
        ? MatchFacts.compatibleSets(result.homeSets(), result.awaySets(), sets)
        : provider == CollectionProviderEnum.FFVB
            && Result.isFinal(result)
            && MatchFacts.usableSetScores(sets);
  }

  /**
   * Records an isolated degraded group without logging provider values or personal details.
   *
   * @param matchId safe affected identity
   * @param reason fixed bounded diagnostic category
   */
  private void diagnose(UUID matchId, String reason) {
    log.atWarn()
        .addKeyValue("operation", "sporting_fact_acceptance")
        .addKeyValue("scope", matchId)
        .addKeyValue("reason", reason)
        .log("Invalid secondary facts preserve usable accepted state");
  }
}
