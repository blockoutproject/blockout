package com.blockout.collector.acquisition.application;

import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSeasonStateEnum;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;

/** Ordinary ticks skip overruns and leave provider-owned scheduling to its dispatcher. */
@Component
@Slf4j
public class AcquisitionScheduler {
  // An intervening hourly poll must not consume the next two-hour turn.
  private static final int SLOTS_PER_HOUR = 12;
  private static final int COMPETITION_SLOTS = 2 * SLOTS_PER_HOUR;
  private static final Comparator<Scope> SCOPE_ORDER =
      Comparator.comparing(Scope::id).thenComparing(scope -> scope.sourceBindingId() != null);

  private record Scope(UUID controlId, UUID sourceBindingId) {
    private UUID id() {
      return controlId == null ? sourceBindingId : controlId;
    }
  }

  private record Opportunity(
      Scope scope, long revision, UUID requestId, CollectionFamilyEnum family, UUID seasonId) {
    private Opportunity(CollectionBackend.ControlWork control) {
      this(
          new Scope(control.id(), null),
          control.revision(),
          control.requestId(),
          control.family(),
          control.seasonId());
    }

    private Opportunity(CollectionBackend.ValidationWork candidate) {
      this(new Scope(null, candidate.sourceBindingId()), candidate.revision(), null, null, null);
    }
  }

  private final Scope[] lastSubmitted = new Scope[COMPETITION_SLOTS + 1];
  private final TaskScheduler timer;
  private final TaskExecutor executor;
  private final CollectorLifecycle lifecycle;
  private final DiscoverSeasonSources discovery;
  private final CollectPassage passages;
  private final QualifySource qualification;
  // Only the minute trigger reconciles, and it schedules its next firing after it returns.
  private final Map<UUID, Instant> unconfirmedInterruptions = new HashMap<>();

  /**
   * Wires managed native scheduling and bounded execution, without starting provider work.
   *
   * @param timer lenient scheduling clock
   * @param executor bounded passage executor with no pending queue
   * @param lifecycle once-registered startup and backend admission
   * @param discovery current entry discovery independent of seasons
   * @param passages existing admitted passage implementation
   * @param qualification exact admitted candidate qualification
   */
  public AcquisitionScheduler(
      TaskScheduler timer,
      @Qualifier("acquisitionExecutor") TaskExecutor executor,
      CollectorLifecycle lifecycle,
      DiscoverSeasonSources discovery,
      CollectPassage passages,
      QualifySource qualification) {
    this.timer = timer;
    this.executor = executor;
    this.lifecycle = lifecycle;
    this.discovery = discovery;
    this.passages = passages;
    this.qualification = qualification;
  }

  /**
   * Starts only after successful startup registration; native scheduler shutdown owns cancellation.
   */
  public void start() {
    for (CollectionProviderEnum provider : discovery.getSources().keySet()) {
      if (ordinary(provider)) {
        timer.schedule(
            () -> safely(() -> discovery.currentEntries(provider)),
            CronTrigger.forLenientExecution("0 */30 * * * *"));
      }
    }
    timer.schedule(
        () -> safely(() -> poll(false)), CronTrigger.forLenientExecution("0 */5 * * * *"));
    timer.schedule(() -> safely(() -> poll(true)), CronTrigger.forLenientExecution("0 * * * * *"));
  }

  private boolean ordinary(CollectionProviderEnum provider) {
    CompetitionSource source = discovery.getSources().get(provider);
    return source != null && !source.schedules(source.family());
  }

  /**
   * Reads fresh intent on each tick; overrun cycles and ineligible work are skipped, never queued.
   *
   * @param minute true for requests, validation, seasonless work and ownership reconciliation. The
   *     five-minute tick reports active controls for every provider.
   */
  private void poll(boolean minute) {
    CollectionBackend.Work work = lifecycle.work();
    int slot =
        minute
            ? COMPETITION_SLOTS
            : Math.floorMod(
                Math.floorDiv(timer.getClock().instant().getEpochSecond(), 5 * 60),
                COMPETITION_SLOTS);
    List<Opportunity> opportunities = new ArrayList<>();
    if (minute) {
      for (CollectionBackend.ValidationWork candidate : work.validations()) {
        if (ordinary(candidate.provider())) {
          opportunities.add(new Opportunity(candidate));
        }
      }
    }
    Map<CollectionFamilyEnum, Integer> active = new EnumMap<>(CollectionFamilyEnum.class);
    for (CollectionBackend.ControlWork control : work.controls()) {
      if (!minute
          && control.enabled()
          && control.seasonState() == CollectionSeasonStateEnum.ACTIVE) {
        active.merge(control.family(), 1, Integer::sum);
      }
      if (passages.supports(control.family()) && eligible(control, minute)) {
        opportunities.add(new Opportunity(control));
      }
    }
    if (!minute) {
      // Backend demand remains observable even when a provider is disabled locally.
      for (CollectionProviderEnum provider : CollectionProviderEnum.values()) {
        CollectionFamilyEnum family = CollectionFamilyEnum.fromValue(provider.getValue());
        reportActiveControls(provider, active.getOrDefault(family, 0));
      }
    }
    submit(opportunities, slot);
    if (minute) {
      reconcile(work);
    }
  }

  private void reportActiveControls(CollectionProviderEnum provider, int count) {
    log.atInfo()
        .addKeyValue("operation", "collection_schedule")
        .addKeyValue("outcome", "observed")
        .addKeyValue("provider", provider.getValue())
        .addKeyValue("affected_count", count)
        .log("Enabled competition controls in active seasons");
  }

  private boolean eligible(CollectionBackend.ControlWork control, boolean minute) {
    boolean initial =
        control.requestedMode() == CollectionModeEnum.INITIAL_IMPORT && control.requestId() != null;
    boolean periodicCompetition = control.requestId() == null && control.seasonId() != null;
    if (periodicCompetition == minute
        || discovery.getSources().values().stream()
            .anyMatch(source -> source.schedules(control.family()))
        || control.seasonState() == CollectionSeasonStateEnum.CLOSED
        || (!initial && !control.enabled())) {
      return false;
    }
    UUID fast = control.runningFastCycleId();
    UUID primary = control.runningCycleId();
    if (fast == null && (primary == null || periodicCompetition && eligibleForFollowUp(control))) {
      return true;
    }
    if (periodicCompetition) {
      log.atInfo()
          .addKeyValue("operation", "collection_schedule")
          .addKeyValue("outcome", "skipped")
          .addKeyValue("reason", "running_passage")
          .addKeyValue("provider", control.family().getValue())
          .addKeyValue("collection_control", control.id())
          .addKeyValue("collection_season", control.seasonId())
          .addKeyValue("cycleId", fast == null ? primary : fast)
          .log("Competition tick skipped while its passage is active");
    }
    return false;
  }

  /**
   * Continues after the last worker submission for this slot, even if that scope has disappeared.
   */
  private void submit(List<Opportunity> opportunities, int slot) {
    opportunities.sort(Comparator.comparing(Opportunity::scope, SCOPE_ORDER));
    boolean minute = slot == COMPETITION_SLOTS;
    Scope cursor = lastSubmitted[slot];
    if (cursor == null && !minute) {
      cursor = lastSubmitted[Math.floorMod(slot - SLOTS_PER_HOUR, COMPETITION_SLOTS)];
      if (cursor == null) {
        cursor = lastSubmitted[Math.floorMod(slot - 1, COMPETITION_SLOTS)];
      }
    }
    int start = 0;
    while (cursor != null
        && start < opportunities.size()
        && SCOPE_ORDER.compare(opportunities.get(start).scope(), cursor) <= 0) {
      start++;
    }
    for (int i = 0; i < opportunities.size(); i++) {
      Opportunity opportunity = opportunities.get((start + i) % opportunities.size());
      try {
        schedule(opportunity);
        lastSubmitted[slot] = opportunity.scope();
      } catch (TaskRejectedException saturated) {
        log.atWarn()
            .addKeyValue("operation", "collection_schedule")
            .addKeyValue("outcome", "saturated")
            .addKeyValue("collection_tick", minute ? "minute" : "competition")
            .addKeyValue("collection_slot", minute ? SLOTS_PER_HOUR : slot % SLOTS_PER_HOUR)
            .addKeyValue("collection_deferred_count", opportunities.size() - i)
            .addKeyValue("scope", opportunity.scope().id())
            .addKeyValue("collection_control", opportunity.scope().controlId())
            .addKeyValue("collection_season", opportunity.seasonId())
            .addKeyValue(
                "provider", opportunity.family() == null ? null : opportunity.family().getValue())
            .log("Acquisition capacity is full; remaining opportunities were skipped");
        return;
      }
    }
    // A fully served slot has no deferred turn and can follow the next adjacent saturated poll.
    if (!minute && !opportunities.isEmpty()) {
      lastSubmitted[slot] = null;
    }
  }

  private boolean eligibleForFollowUp(CollectionBackend.ControlWork control) {
    return control.seasonState() == CollectionSeasonStateEnum.ACTIVE
        && lifecycle.ownsCycle(control.runningCycleId());
  }

  private void reconcile(CollectionBackend.Work work) {
    Set<UUID> running = new LinkedHashSet<>(work.runningValidationCycleIds());
    for (CollectionBackend.ControlWork control : work.controls()) {
      if (control.runningCycleId() != null) {
        running.add(control.runningCycleId());
      }
      if (control.runningFastCycleId() != null) {
        running.add(control.runningFastCycleId());
      }
    }
    unconfirmedInterruptions.keySet().retainAll(running);
    for (UUID cycleId : running) {
      // The UUID was owned before its POST could commit and can never acquire a new worker.
      if (!lifecycle.ownsCycle(cycleId)) {
        safely(() -> interrupt(cycleId));
      }
    }
  }

  private void interrupt(UUID cycleId) {
    Instant time = unconfirmedInterruptions.get(cycleId);
    if (time == null) {
      Optional<Instant> startedAt = lifecycle.runningCycleStartedAt(cycleId);
      if (startedAt.isEmpty()) {
        return;
      }
      Instant observedAt = timer.getClock().instant();
      time = observedAt.isBefore(startedAt.get()) ? startedAt.get() : observedAt;
      unconfirmedInterruptions.put(cycleId, time);
    }
    try {
      lifecycle.interrupt(cycleId, time);
      unconfirmedInterruptions.remove(cycleId);
    } catch (CollectionBackendFailure failure) {
      if (failure.getKind() != CollectionBackendFailure.Kind.UNCONFIRMED) {
        unconfirmedInterruptions.remove(cycleId);
      }
      throw failure;
    }
  }

  /** Submits the fresh revision and intent, leaving admission to the backend. */
  private void schedule(Opportunity opportunity) {
    Scope scope = opportunity.scope();
    executor.execute(
        () ->
            safely(
                () ->
                    lifecycle.runCycle(
                        scope.controlId(),
                        scope.sourceBindingId(),
                        opportunity.revision(),
                        opportunity.requestId(),
                        scope.sourceBindingId() == null
                            ? passages::execute
                            : qualification::execute)));
  }

  /**
   * Keeps future ordinary ticks after a failed opportunity without replay or raw exception data.
   *
   * @param work one current read, admission or independently scheduled discovery
   */
  private void safely(Runnable work) {
    if (!lifecycle.isActive()) {
      return;
    }
    try {
      lifecycle.requireActive();
      work.run();
    } catch (CancellationException stopped) {
      // Supersession is already reported by the lifecycle. A cancelled worker needs no retry.
      return;
    } catch (CollectionBackendFailure failure) {
      log.atWarn()
          .addKeyValue("operation", "collection_schedule")
          .addKeyValue("outcome", failure.getKind())
          .log("Acquisition opportunity failed; no mutation was replayed");
    } catch (RuntimeException failure) {
      log.atError()
          .addKeyValue("operation", "collection_schedule")
          .addKeyValue("outcome", "failed")
          .addKeyValue("exceptionType", failure.getClass().getSimpleName())
          .log("Acquisition opportunity failed; the next tick reads current backend state");
    }
  }
}
