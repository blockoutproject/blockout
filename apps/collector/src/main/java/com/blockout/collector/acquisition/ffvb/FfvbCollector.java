package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectPassage;
import com.blockout.collector.acquisition.application.CollectPassage.PassageOutcome;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.Access;
import com.blockout.collector.acquisition.application.CollectionBackend.ControlWork;
import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.ReserveExchange;
import com.blockout.collector.acquisition.application.CollectionBackend.ValidationWork;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.CollectionMetrics;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Qualification;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Read;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.acquisition.application.QualifySource;
import com.blockout.collector.acquisition.application.SportingObservation.Club;
import com.blockout.collector.acquisition.ffvb.FfvbRequestBudget.Turn;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Group;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Plan;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.collector.generated.ingestion.model.ExchangeHoldEnum;
import com.blockout.collector.generated.ingestion.model.ExchangePurposeEnum;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

/**
 * One scheduled decision for every FFVB family. No thread or database transaction waits for a slot.
 */
@Component
@ConditionalOnBooleanProperty("blockout.acquisition.ffvb-enabled")
@Slf4j
final class FfvbCollector {
  private static final Duration POLL = Duration.ofMinutes(1);
  private final CollectorLifecycle lifecycle;
  private final CollectionBackend backend;
  private final FfvbSourceDiscovery source;
  private final DiscoverSeasonSources discovery;
  private final QualifySource qualification;
  private final CollectPassage passages;
  private final FfvbClubSheets clubs;
  private final FfvbRequestBudget budget;
  private final @Nullable FfvbPilot pilot;
  private final FfvbDemand demand;
  private final FfvbCycles cycles;
  private final TaskScheduler timer;
  private final TaskExecutor executor;
  private final Clock clock;
  private final List<FfvbRead> pending = new ArrayList<>();
  private Instant nextClubPoll = Instant.MIN;

  FfvbCollector(
      CollectorLifecycle lifecycle,
      CollectionBackend backend,
      FfvbSourceDiscovery source,
      DiscoverSeasonSources discovery,
      QualifySource qualification,
      CollectPassage passages,
      FfvbClubSheets clubs,
      FfvbRequestBudget budget,
      MeterRegistry meters,
      TaskScheduler timer,
      @Qualifier("acquisitionExecutor") TaskExecutor executor,
      Clock clock) {
    this.lifecycle = lifecycle;
    this.backend = backend;
    this.source = source;
    this.discovery = discovery;
    this.qualification = qualification;
    this.passages = passages;
    this.clubs = clubs;
    this.budget = budget;
    pilot = budget.getPilot();
    demand = new FfvbDemand(backend, meters);
    cycles = new FfvbCycles(lifecycle, backend, passages, clock);
    this.timer = timer;
    this.executor = executor;
    this.clock = clock;
  }

  @EventListener(ApplicationReadyEvent.class)
  void start() {
    wake(clock.instant());
  }

  @EventListener(ContextClosedEvent.class)
  void closePilot() {
    if (pilot != null) {
      pilot.close();
    }
  }

  private void wake(Instant at) {
    if (lifecycle.isActive()) {
      timer.schedule(
          () -> {
            try {
              executor.execute(this::run);
            } catch (TaskRejectedException busy) {
              if (pilot != null) {
                stopPilot(busy);
                return;
              }
              log.atWarn()
                  .addKeyValue("operation", "collection_schedule")
                  .addKeyValue("outcome", "saturated")
                  .addKeyValue("provider", CollectionProviderEnum.FFVB.getValue())
                  .addKeyValue("collection_deferred_count", 1)
                  .log("Acquisition capacity is full, deferring FFVB selection");
              wake(clock.instant().plus(POLL));
            }
          },
          at);
    }
  }

  private void run() {
    try {
      Instant next = step();
      if (pilot == null || pilot.canStartAt(next)) {
        wake(next);
      } else if (!pilot.getScope().done()) {
        stopPilot(new IllegalStateException("FFVB qualification limit reached"));
      }
    } catch (CancellationException stopped) {
      closePilot();
      abandon(PassageOutcome.CANCELLED);
    } catch (RuntimeException failure) {
      if (pilot != null) {
        stopPilot(failure);
        return;
      }
      reportFailure(failure, "FFVB selection stopped until the next work poll");
      wake(clock.instant().plus(POLL));
    }
  }

  /** Hand off each retained GET at most once, and only while its original owner is current. */
  private void stopPilot(RuntimeException failure) {
    closePilot();
    try {
      reportFailure(failure, "FFVB qualification stopped");
      if (lifecycle.isActive()
          && !(failure instanceof CollectionBackendFailure)
          && pending.stream()
              .anyMatch(visit -> visit.supplement instanceof FfvbPassage.PendingExport)
          && !reservationPending()) {
        lifecycle.work().controls().stream()
            .filter(control -> control.id().equals(pilot.getControlId()))
            .findFirst()
            .ifPresent(control -> pending.forEach(visit -> retainPendingHtml(visit, control)));
      }
    } catch (RuntimeException unconfirmed) {
      reportFailure(unconfirmed, "FFVB retained observations unconfirmed");
    } finally {
      abandon(PassageOutcome.failure(failure));
    }
  }

  private boolean reservationPending() {
    Access access = backend.access(lifecycle.getIncarnationId(), CollectionProviderEnum.FFVB);
    CollectionMetrics.record(
        () -> budget.observe(access, clock.instant().plus(budget.delay(access))));
    return access.reserved();
  }

  private void reportFailure(RuntimeException failure, String message) {
    if (failure instanceof CollectionBackendFailure backendFailure) {
      lifecycle.inspectConflict(backendFailure);
    }
    log.atWarn()
        .addKeyValue("operation", "collection_schedule")
        .addKeyValue("provider", CollectionProviderEnum.FFVB.getValue())
        .addKeyValue(
            "outcome",
            failure instanceof CollectionBackendFailure problem ? problem.getKind() : "failed")
        .addKeyValue("exceptionType", failure.getClass().getSimpleName())
        .log(message);
  }

  private void abandon(PassageOutcome outcome) {
    for (FfvbRead visit : pending) {
      if (visit.candidate != null) {
        lifecycle.release(visit.candidate.getCycle().id());
      }
    }
    cycles.abandon(null, outcome);
    pending.clear();
  }

  /** Reconstruct proposals from complete, current facts. Only admitted continuations survive. */
  Instant step() {
    lifecycle.requireActive();
    UUID incarnation = lifecycle.getIncarnationId();
    Access access = backend.access(incarnation, CollectionProviderEnum.FFVB);
    if (access.minimumSpacingMillis() < Duration.ofSeconds(14).toMillis()) {
      throw new IllegalStateException("The FFVB access profile is below the authorized minimum");
    }
    Instant now = clock.instant();
    Duration wait = budget.delay(access);
    budget.observe(access, now.plus(wait));
    if (pilot != null) {
      pilot.check(backend, incarnation, access);
    }
    if (!wait.isZero()) {
      return now.plus(wait.compareTo(POLL) < 0 ? wait : POLL);
    }
    CollectionBackend.Work work = lifecycle.work();
    Map<UUID, ControlWork> controls = new LinkedHashMap<>();
    for (ControlWork control : work.controls()) {
      if (source.schedules(control.family())) {
        controls.put(control.id(), control);
      }
    }
    boolean blocked = access.reserved() || access.hold() != null;
    List<ControlWork> periodic =
        controls.values().stream()
            .filter(
                c ->
                    c.family() == CollectionFamilyEnum.FFVB
                        && c.enabled()
                        && c.seasonState() != CollectionSeasonStateEnum.CLOSED
                        && c.requestId() == null
                        && !cycles.explicit(c.runningCycleId()))
            .toList();
    if (pilot != null) {
      ControlWork selected = controls.get(pilot.getControlId());
      pilot.requireControl(selected);
      FfvbPilot.require(eligible(selected));
    }
    Map<UUID, Plan> plans = demand.evaluate(incarnation, periodic, now, pilot);
    if (blocked) {
      if (!access.reserved()
          && access.hold() == ExchangeHoldEnum.TEMPORARY
          && access.retryAfter() != null) {
        return access.retryAfter().isBefore(now.plus(POLL)) ? access.retryAfter() : now.plus(POLL);
      }
      try {
        if (!access.reserved() && access.hold() == ExchangeHoldEnum.REVIEW) {
          pending.forEach(visit -> retainPendingHtml(visit, controls.get(visit.control)));
        }
      } finally {
        abandon(PassageOutcome.REFUSED);
      }
      return now.plus(POLL);
    }
    // A failed read-only poll grants nothing and leaves existing continuations intact.
    // Once admission or delivery starts, an uncertain outcome requires reconciliation.
    try {
      if (pilot == null) {
        refresh(work, controls, now);
      }
      return select(controls, plans, access, now);
    } catch (RuntimeException failure) {
      if (pilot == null) {
        abandon(PassageOutcome.failure(failure));
      }
      throw failure;
    }
  }

  /**
   * A pause or hold forbids new starts. Only the original, still admitted GET can be handed off.
   */
  private static void retainPendingHtml(FfvbRead visit, ControlWork control) {
    if (visit.supplement instanceof FfvbPassage.PendingExport export
        && control != null
        && visit.initial.stream()
            .allMatch(
                grant ->
                    grant.cycleId().equals(control.runningCycleId())
                        || grant.cycleId().equals(control.runningFastCycleId()))) {
      export.retainHtml().run();
    }
  }

  private void refresh(CollectionBackend.Work work, Map<UUID, ControlWork> controls, Instant now) {
    pending.removeIf(
        visit -> {
          ControlWork control = controls.get(visit.control);
          if (visit.control != null && !eligible(control)) {
            retainPendingHtml(visit, control);
            return true;
          }
          return visit.validation != null
              && visit.candidate == null
              && !work.validations().contains(visit.validation);
        });
    for (ControlWork control : controls.values()) {
      if (!eligible(control)) {
        cycles.close(control.runningCycleId());
        cycles.close(control.runningFastCycleId());
        continue;
      }
      boolean club = control.family() == CollectionFamilyEnum.CLUB_SHEETS;
      boolean requested = control.requestId() != null;
      if (control.runningCycleId() == null && (requested || club && !now.isBefore(nextClubPoll))) {
        pending.addAll(cycles.frozen(control, now));
        if (club) {
          nextClubPoll = now.plus(POLL);
        }
      }
    }
    for (ValidationWork validation : work.validations()) {
      if (validation.provider() == CollectionProviderEnum.FFVB
          && pending.stream().noneMatch(v -> validation.equals(v.validation))) {
        pending.add(new FfvbRead(validation, now));
      }
    }
    if (pending.stream().noneMatch(v -> v.directory != null)) {
      source
          .directories(discovery.entries(CollectionProviderEnum.FFVB), now)
          .forEach(entry -> pending.add(new FfvbRead(entry)));
    }
  }

  private Instant select(
      Map<UUID, ControlWork> controls, Map<UUID, Plan> plans, Access access, Instant now) {
    List<FfvbRead> choices = new ArrayList<>(pending);
    Instant wake = now.plus(POLL);
    for (Map.Entry<UUID, Plan> proposed : plans.entrySet()) {
      if (!eligible(controls.get(proposed.getKey()))) {
        continue;
      }
      Plan plan = proposed.getValue();
      for (Group group : plan.groups()) {
        choices.add(new FfvbRead(proposed.getKey(), group));
      }
      if (plan.nextDue() != null && plan.nextDue().isBefore(wake)) {
        wake = plan.nextDue();
      }
      if (plan.selection().isEmpty()
          && pending.stream().noneMatch(v -> proposed.getKey().equals(v.control))) {
        cycles.close(controls.get(proposed.getKey()).runningCycleId());
      }
    }
    FfvbSelection selection = new FfvbSelection(access.scopeFailures());
    FfvbRead visit = selection.next(choices, clock.instant(), access.starts());
    if (pilot != null) {
      pilot.requireSlot();
      FfvbPilot.require(visit != null);
    }
    if (visit == null) {
      return selection.wake(choices, now, wake);
    }
    ControlWork control = controls.get(visit.control);
    UUID follow = null;
    boolean periodic = !pending.contains(visit);
    if (periodic) {
      if (control.runningCycleId() == null && control.runningFastCycleId() == null) {
        cycles.begin(control, plans.get(visit.control).selection());
      } else if (control.runningFastCycleId() == null) {
        follow = lifecycle.proposeFollowUp();
      }
      pending.add(visit);
    }
    execute(visit, access, control, follow, periodic);
    return clock.instant().plus(budget.delay(access));
  }

  private boolean eligible(ControlWork control) {
    return control != null
        && (control.enabled()
            || control.requestedMode() == CollectionModeEnum.INITIAL_IMPORT
            || cycles.initial(control.runningCycleId()))
        && control.seasonState() != CollectionSeasonStateEnum.CLOSED
        && cycles.owns(control.runningCycleId())
        && cycles.owns(control.runningFastCycleId());
  }

  private void execute(
      FfvbRead visit, Access access, ControlWork control, UUID follow, boolean periodic) {
    Turn turn = null;
    try {
      ReserveExchange command = request(visit, control, follow);
      turn = budget.reserve(backend, access, command, visit.redirect, visit.scopeKey());
      turn.run(current -> advance(visit, current));
      if (pilot != null) {
        FfvbPilot.require(turn.startedAt() != null && !turn.suspended() && !turn.failed());
        if (visit.done && visit.traversal == null) {
          pilot.getScope().served(visit.group);
        }
      }
      visit.redirect = turn.redirect();
      if (visit.done) {
        finish(visit);
        if (visit.periodicGetStartedAt != null && !turn.suspended() && !turn.failed()) {
          demand.released(
              visit.control, visit.initial, visit.periodicGetStartedAt, clock.instant());
        }
      }
    } catch (CollectionBackendFailure failure) {
      if (pilot != null
          || turn != null
          || control == null
          || failure.getKind() != CollectionBackendFailure.Kind.CONFLICT) {
        throw failure;
      }
      // A refused reservation issued no right. Reconcile only the affected control.
      pending.removeIf(other -> control.id().equals(other.control));
      cycles.abandon(control.id(), PassageOutcome.REFUSED);
      reportFailure(failure, "FFVB reservation refused for the selected control");
    } catch (PermitUnavailable refused) {
      if (pilot != null) {
        throw refused;
      }
      if (visit.directory == null) {
        finish(visit);
      }
    } finally {
      if (periodic && turn != null) {
        demand.started(visit.group, turn.startedAt());
      }
      if (follow != null && !cycles.owns(follow)) {
        lifecycle.release(follow);
      }
    }
  }

  private void finish(FfvbRead visit) {
    pending.remove(visit);
    if (visit.initial != null) {
      cycles.finished(visit.initial);
    }
    if (visit.candidate != null) {
      lifecycle.release(visit.candidate.getCycle().id());
    }
  }

  private ReserveExchange request(FfvbRead visit, ControlWork control, UUID follow) {
    UUID incarnation = lifecycle.getIncarnationId();
    if (visit.directory != null) {
      return new ReserveExchange(
          incarnation,
          CollectionProviderEnum.FFVB,
          ExchangePurposeEnum.DIRECTORY,
          null,
          null,
          null,
          null,
          null,
          null);
    }
    if (visit.validation != null) {
      if (visit.candidate == null) {
        visit.candidate =
            lifecycle.begin(
                null, visit.validation.sourceBindingId(), visit.validation.revision(), null, null);
      }
      return new ReserveExchange(
          incarnation,
          CollectionProviderEnum.FFVB,
          ExchangePurposeEnum.VALIDATION,
          null,
          null,
          null,
          visit.candidate.getCycle().id(),
          null,
          null);
    }
    // Only admission advances this decision's revision. Keep the selected revision otherwise
    // so the reservation can reject a concurrent change instead of silently adopting it.
    if (control.runningCycleId() == null && control.runningFastCycleId() == null) {
      control =
          lifecycle.work().controls().stream()
              .filter(c -> c.id().equals(visit.control))
              .filter(c -> c.runningCycleId() != null && eligible(c))
              .findFirst()
              .orElseThrow();
    }
    if (pilot != null) {
      pilot.requireControl(control);
    }
    boolean first = visit.previous == null;
    return new ReserveExchange(
        incarnation,
        CollectionProviderEnum.FFVB,
        first ? ExchangePurposeEnum.PUBLICATION : ExchangePurposeEnum.CONTINUATION,
        visit.control,
        control.revision(),
        follow,
        null,
        visit.previous,
        first ? visit.group.roles() : null);
  }

  private void advance(FfvbRead visit, Turn turn) {
    if (visit.directory != null) {
      visit.done = visit.directory.next();
      return;
    }
    if (visit.candidate != null) {
      validate(visit);
      return;
    }
    visit.previous = turn.reservation().reservationId();
    List<Grant> grants = turn.reservation().grants();
    if (pilot != null) {
      pilot.requireSlot();
      FfvbPilotScope.checkGrants(visit, grants);
      FfvbPilot.require(cycles.ownsGrant(grants.getFirst()));
    }
    if (visit.initial == null) {
      cycles.assign(visit.control, grants);
      visit.initial = grants;
    }
    if (visit.supplement != null) {
      if (pilot == null) {
        visit.supplement.run();
      } else {
        pilot.export(visit, turn);
        FfvbPilot.require(!cycles.observations(grants.getFirst().cycleId()).isIncomplete());
      }
      visit.done = true;
      return;
    }
    Grant grant = grants.getFirst();
    PassageObservations owner = cycles.observations(grant.cycleId());
    Set<UUID> present = null;
    boolean valid = true;
    try {
      switch (grant.target().kind()) {
        case DISCOVERY -> {
          if (visit.traversal == null) {
            visit.traversal = source.traversal(grant.target());
          }
          Read read = visit.traversal.next(grant::readOrdinal);
          if (read != null) {
            present =
                owner.submitCatalog(
                    grant.target(),
                    grant.readOrdinal(),
                    read,
                    pairs -> visit.traversal.register(grant.target().sourceBindingId(), pairs));
            pending.addAll(cycles.afterMenu(visit, grant.cycleId(), present));
            visit.done = true;
          }
        }
        case CLUB_SHEET -> {
          Supplier<Club> post = clubs.lookup(grant.target().clubReference());
          visit.supplement =
              () -> passages.collectSheet(grant.target(), owner, grant.readOrdinal(), post);
        }
        case CALENDAR, STANDINGS -> valid = readPage(visit, turn, grants);
        default -> throw new IllegalStateException("Unsupported FFVB work");
      }
    } catch (CancellationException | CollectionBackendFailure | PermitUnavailable stopped) {
      throw stopped;
    } catch (RuntimeException failed) {
      owner.acquisitionFailed(grant.target(), grant.readOrdinal(), failed);
      pending.addAll(cycles.afterMenu(visit, grant.cycleId(), null));
      visit.done = true;
    }
    if (pilot != null) {
      FfvbPilot.require(
          valid && !owner.isIncomplete() && (visit.traversal == null || !visit.traversal.failed()));
      if (visit.done && visit.traversal != null) {
        pilot.getScope().catalogue(grant.target().sourceBindingId(), present);
      }
    }
  }

  private boolean readPage(FfvbRead visit, Turn turn, List<Grant> grants) {
    URI url = FfvbPage.complete(URI.create(visit.group.reference()));
    FfvbPassage reader = source.passage();
    FfvbPassage.PendingExport export =
        reader.begin(url, grants, visit.group.points(), cycles::observations, turn::confirm);
    if (export == null) {
      visit.done = true;
    } else {
      visit.supplement = export;
      // Only calendars still awaiting evidence retain their owners across the next turn.
      Map<Boolean, List<Grant>> pendingByRole =
          grants.stream()
              .collect(Collectors.partitioningBy(grant -> export.requires(grant.target())));
      visit.initial = pendingByRole.get(true);
      if (!cycles.explicit(visit.initial.getFirst().cycleId())) {
        visit.periodicGetStartedAt = turn.startedAt();
      }
      cycles.finished(pendingByRole.get(false));
    }
    if (turn.failed() || turn.suspended()) {
      return false;
    }
    Instant now = clock.instant();
    boolean valid = true;
    for (Grant grant : grants) {
      if (!grant.optional()) {
        boolean structure = reader.validStructure(grant.target());
        demand.structure(grant.target(), structure, now);
        valid &= structure;
      }
    }
    return valid;
  }

  private void validate(FfvbRead visit) {
    CollectionBackend.Candidate candidate = visit.candidate.getCycle().candidate();
    Qualification evidence;
    try {
      if (visit.traversal == null) {
        visit.traversal = source.traversal(candidate);
      }
      Read read = visit.traversal.next(() -> 0);
      if (read == null) {
        return;
      }
      evidence = source.qualification(candidate, read);
    } catch (CancellationException | CollectionBackendFailure | PermitUnavailable stopped) {
      throw stopped;
    } catch (RuntimeException failure) {
      evidence = new Qualification(failure, "Unavailable or unsupported source context");
    }
    qualification.submit(visit.candidate, evidence);
    visit.done = true;
  }
}
