package com.blockout.collector.acquisition.application;

import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSeasonStateEnum;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;

/** Native skip-on-overrun ticks; the backend alone admits and freezes due targets. */
@Component
@Slf4j
public class AcquisitionScheduler {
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
    timer.schedule(
        () -> safely(discovery::currentEntries), CronTrigger.forLenientExecution("0 */30 * * * *"));
    timer.schedule(
        () -> safely(() -> poll(false)), CronTrigger.forLenientExecution("0 */5 * * * *"));
    timer.schedule(() -> safely(() -> poll(true)), CronTrigger.forLenientExecution("0 * * * * *"));
  }

  /**
   * Reads fresh intent on each tick; overrun cycles and ineligible work are skipped, never queued.
   *
   * @param requests minute tick for manual, validation and seasonless work; otherwise competition
   *     tick
   */
  private void poll(boolean requests) {
    CollectionBackend.Work work = lifecycle.work();
    if (requests) {
      for (CollectionBackend.ValidationWork candidate : work.validations()) {
        schedule(null, candidate.sourceBindingId(), candidate.revision(), null);
      }
    }
    for (CollectionBackend.ControlWork control : work.controls()) {
      boolean initial =
          control.requestedMode() == CollectionModeEnum.INITIAL_IMPORT
              && control.requestId() != null;
      if (control.seasonState() == CollectionSeasonStateEnum.CLOSED
          || (!initial && !control.enabled())) {
        continue;
      }
      boolean minuteWork = control.requestId() != null || control.seasonId() == null;
      if (minuteWork != requests) {
        continue;
      }
      UUID runningFast = control.runningFastCycleId();
      UUID runningPrimary = control.runningCycleId();
      if (runningFast != null
          || (runningPrimary != null && !eligibleForFollowUp(control, requests))) {
        if (!requests) {
          log.atInfo()
              .addKeyValue("operation", "collection_schedule")
              .addKeyValue("outcome", "skipped")
              .addKeyValue("reason", "running_passage")
              .addKeyValue("provider", control.family().getValue())
              .addKeyValue("collection_control", control.id())
              .addKeyValue("cycleId", runningFast == null ? runningPrimary : runningFast)
              .log("Competition tick skipped while its passage is active");
        }
        continue;
      }
      schedule(control.id(), null, control.revision(), control.requestId());
    }
    if (requests) {
      reconcile(work);
    }
  }

  private boolean eligibleForFollowUp(CollectionBackend.ControlWork control, boolean requests) {
    return !requests
        && (control.family() == CollectionFamilyEnum.FFVB
            || control.family() == CollectionFamilyEnum.LNV)
        && control.seasonState() == CollectionSeasonStateEnum.ACTIVE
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

  /**
   * Submits one opportunity; the backend alone decides whether it can admit work.
   *
   * @param controlId exact control, absent for validation
   * @param sourceBindingId exact candidate, absent for collection
   * @param revision fresh configuration revision
   * @param requestId pending control intent, otherwise absent
   */
  private void schedule(UUID controlId, UUID sourceBindingId, long revision, UUID requestId) {
    try {
      executor.execute(
          () ->
              safely(
                  () ->
                      lifecycle.runCycle(
                          controlId,
                          sourceBindingId,
                          revision,
                          requestId,
                          sourceBindingId == null ? passages::execute : qualification::execute)));
    } catch (TaskRejectedException saturated) {
      log.atWarn()
          .addKeyValue("operation", "collection_schedule")
          .addKeyValue("outcome", "saturated")
          .log("Acquisition capacity is full; this opportunity was skipped");
    }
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
