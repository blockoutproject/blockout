package com.blockout.collector.acquisition.application;

import com.blockout.collector.generated.ingestion.model.CollectionCycleStateEnum;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * One startup incarnation, acknowledged admission and pre-read ordinals; no restart/replay loop.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CollectorLifecycle {
  private static final long MAX_SAFE_INTEGER = 9_007_199_254_740_991L;
  private final CollectionBackend backend;
  private final Set<UUID> ownedCycles = ConcurrentHashMap.newKeySet();
  @Getter private final UUID incarnationId = UUID.randomUUID();
  private boolean registrationAttempted;
  @Getter private volatile boolean active;

  /**
   * Reads then conditionally registers once. Failure ends startup without confirming or replaying
   * registration; an operator may explicitly restart the process.
   */
  public synchronized void start() {
    if (registrationAttempted) {
      throw new IllegalStateException("Collector startup was already attempted");
    }
    registrationAttempted = true;
    CollectionBackend.Runtime current = backend.current();
    CollectionBackend.Runtime registered = backend.register(current.revision(), incarnationId);
    if (!incarnationId.equals(registered.incarnationId())) {
      throw new IllegalStateException("Collector startup is not current");
    }
    active = true;
  }

  /**
   * Reads fresh work for this startup, inspecting a conflicting runtime once without registration.
   *
   * @return current backend intent; no remembered configuration authorizes provider work
   * @throws CollectionBackendFailure when the read is refused or unavailable
   */
  public CollectionBackend.Work work() {
    requireActive();
    try {
      return backend.work(incarnationId);
    } catch (CollectionBackendFailure failure) {
      inspectConflict(failure);
      throw failure;
    }
  }

  /**
   * Allocates one cycle UUID and attempts admission once. Only its successful response permits
   * provider reads. This standalone admission leaves the cycle unowned. Scheduled work must use
   * {@link #runCycle} so reconciliation can distinguish a live worker from an abandoned cycle.
   *
   * @param controlId selected control, absent for validation
   * @param sourceBindingId selected candidate, absent for collection
   * @param revision current control/candidate revision
   * @param requestId exact pending intent, otherwise absent
   * @return runnable current capability, never an unconfirmed admission
   */
  public AdmittedCycle admit(UUID controlId, UUID sourceBindingId, long revision, UUID requestId) {
    return admit(controlId, sourceBindingId, revision, requestId, null);
  }

  /** Admit a provider's finite selection without converting absence into an empty proposal. */
  public AdmittedCycle admit(
      UUID controlId,
      UUID sourceBindingId,
      long revision,
      UUID requestId,
      List<CollectionBackend.Role> selection) {
    return admit(newAdmission(controlId, sourceBindingId, revision, requestId, selection));
  }

  /**
   * Owns one cycle from before sending admission until the worker has finished its last operation.
   *
   * @param controlId selected control, absent for validation
   * @param sourceBindingId selected candidate, absent for collection
   * @param revision current control or candidate revision
   * @param requestId exact pending intent, otherwise absent
   * @param execute worker for the confirmed capability
   */
  void runCycle(
      UUID controlId,
      UUID sourceBindingId,
      long revision,
      UUID requestId,
      Consumer<AdmittedCycle> execute) {
    runCycle(controlId, sourceBindingId, revision, requestId, null, execute);
  }

  /** Keep ownership until the selected passage exits, including uncertain admission. */
  void runCycle(
      UUID controlId,
      UUID sourceBindingId,
      long revision,
      UUID requestId,
      List<CollectionBackend.Role> selection,
      Consumer<AdmittedCycle> execute) {
    AdmittedCycle context;
    try {
      context = begin(controlId, sourceBindingId, revision, requestId, selection);
    } catch (CollectionBackendFailure alreadyReported) {
      return;
    }
    try {
      execute.accept(context);
    } finally {
      release(context.getCycle().id());
    }
  }

  /** Keep a scheduled admission owned between wakes. A lost reply leaves it to reconciliation. */
  public AdmittedCycle begin(
      UUID controlId,
      UUID sourceBindingId,
      long revision,
      UUID requestId,
      List<CollectionBackend.Role> selection) {
    CollectionBackend.StartCycle command =
        newAdmission(controlId, sourceBindingId, revision, requestId, selection);
    ownedCycles.add(command.cycleId());
    try {
      return admit(command);
    } catch (RuntimeException failure) {
      release(command.cycleId());
      throw failure;
    }
  }

  /** Protect this candidate identity before the reservation can commit a new cycle. */
  public UUID proposeFollowUp() {
    requireActive();
    UUID id = UUID.randomUUID();
    ownedCycles.add(id);
    return id;
  }

  /** A follow-up only exists if a returned grant confirms its identity and order. */
  public AdmittedCycle followUp(UUID controlId, CollectionBackend.Grant grant) {
    requireActive();
    if (!ownsCycle(grant.cycleId())) {
      throw new IllegalStateException("Unowned collection grant");
    }
    return new AdmittedCycle(
        new CollectionBackend.Cycle(
            grant.cycleId(),
            incarnationId,
            controlId,
            null,
            grant.cycleOrder(),
            com.blockout.collector.generated.ingestion.model.CollectionModeEnum.PERIODIC,
            CollectionCycleStateEnum.RUNNING,
            null));
  }

  /** Allow ordinary reconciliation after completion, cancellation or an unconfirmed response. */
  public void release(UUID cycleId) {
    ownedCycles.remove(cycleId);
  }

  boolean ownsCycle(UUID cycleId) {
    return ownedCycles.contains(cycleId);
  }

  private CollectionBackend.StartCycle newAdmission(
      UUID controlId,
      UUID sourceBindingId,
      long revision,
      UUID requestId,
      List<CollectionBackend.Role> selection) {
    requireActive();
    if ((controlId == null) == (sourceBindingId == null)) {
      throw new IllegalArgumentException("Exactly one collection purpose is required");
    }
    return new CollectionBackend.StartCycle(
        UUID.randomUUID(),
        incarnationId,
        controlId,
        sourceBindingId,
        revision,
        requestId,
        selection);
  }

  private AdmittedCycle admit(CollectionBackend.StartCycle command) {
    requireActive();
    UUID controlId = command.controlId();
    UUID sourceBindingId = command.sourceBindingId();
    CollectionBackend.Cycle cycle;
    try {
      cycle = backend.admit(command);
    } catch (CollectionBackendFailure failure) {
      log.atWarn()
          .addKeyValue("operation", "collection_admission")
          .addKeyValue("cycleId", command.cycleId())
          .addKeyValue("scope", controlId == null ? sourceBindingId : controlId)
          .addKeyValue("outcome", failure.getKind())
          .log("Admission did not confirm runnable work");
      inspectConflict(failure);
      throw failure;
    }
    if (!incarnationId.equals(cycle.incarnationId())) {
      stop();
    }
    requireActive();
    if (!cycle.id().equals(command.cycleId())
        || !Objects.equals(cycle.controlId(), controlId)
        || !Objects.equals(cycle.sourceBindingId(), sourceBindingId)
        || cycle.state() != CollectionCycleStateEnum.RUNNING
        || (controlId != null && (cycle.mode() == null || cycle.candidate() != null))
        || (sourceBindingId != null && (cycle.mode() != null || cycle.candidate() == null))) {
      throw new IllegalStateException("Backend did not confirm the requested runnable context");
    }
    return new AdmittedCycle(cycle);
  }

  /**
   * Checks for supersession once while the worker is active, preserving the original refusal.
   *
   * @param failure original work, admission or execution failure; only conflicts need inspection
   */
  public void inspectConflict(CollectionBackendFailure failure) {
    if (failure.getKind() != CollectionBackendFailure.Kind.CONFLICT
        || !active
        || Thread.currentThread().isInterrupted()) {
      return;
    }
    try {
      if (!incarnationId.equals(backend.current().incarnationId())) {
        stop();
      }
    } catch (CollectionBackendFailure unavailable) {
      log.atWarn()
          .addKeyValue("operation", "collector_runtime")
          .addKeyValue("outcome", "unconfirmed")
          .log("Runtime could not be confirmed; the original refusal remains definitive");
    }
  }

  /** Stops new reads/admission after supersession; no automatic re-registration is possible. */
  public void stop() {
    active = false;
    log.atWarn()
        .addKeyValue("operation", "collector_runtime")
        .addKeyValue("outcome", "stopped")
        .log("Collector incarnation is no longer current; restart requires operator action");
  }

  /**
   * Attempts to close the admitted control once. Earlier sporting writes and phase evidence have
   * independent commits. A later work poll reads the actual cycle state after a lost response.
   *
   * @param context original admitted control capability
   * @param completedAt actual passage end
   * @throws CollectionBackendFailure if completion is refused or its outcome is uncertain
   */
  public void complete(AdmittedCycle context, Instant completedAt) {
    if (context.getCycle().controlId() == null) {
      throw new IllegalArgumentException("Control completion requires a control passage");
    }
    backend.complete(context.activeId(), completedAt);
  }

  /** Reads the start of the exact cycle before forming its recovery intent. */
  Optional<Instant> runningCycleStartedAt(UUID cycleId) {
    requireActive();
    return backend.runningCycleStartedAt(cycleId, incarnationId);
  }

  /** Records the exact abandoned cycle seen running on an ordinary work poll. */
  void interrupt(UUID cycleId, Instant interruptedAt) {
    requireActive();
    try {
      backend.interrupt(cycleId, incarnationId, interruptedAt);
    } catch (CollectionBackendFailure failure) {
      inspectConflict(failure);
      throw failure;
    }
  }

  /**
   * Publishes candidate evidence once, independently of control completion.
   *
   * @param context original admitted candidate capability
   * @param result interpretation owned by source qualification
   */
  public void validate(AdmittedCycle context, CollectionBackend.Validation result) {
    if (context.getCycle().sourceBindingId() == null
        || !context.getCycle().id().equals(result.cycleId())) {
      throw new IllegalArgumentException("Candidate result requires its admitted context");
    }
    requireActive();
    try {
      backend.validate(context.getCycle().sourceBindingId(), result);
    } catch (CollectionBackendFailure failure) {
      inspectConflict(failure);
      throw failure;
    }
  }

  /** Requires confirmed startup and refuses new work after supersession or worker cancellation. */
  public void requireActive() {
    if (!active) {
      throw new CancellationException("Collector is not active");
    }
    if (Thread.currentThread().isInterrupted()) {
      throw new CancellationException("Collection worker interrupted");
    }
  }

  /** One confirmed context owns its monotonic pre-read ordinal, not observation arrival time. */
  @Getter
  public final class AdmittedCycle {
    private final CollectionBackend.Cycle cycle;

    @Getter(AccessLevel.NONE)
    private final AtomicLong ordinal = new AtomicLong();

    /**
     * Creates a capability only from a confirmed running context.
     *
     * @param cycle current backend-confirmed purpose
     */
    private AdmittedCycle(CollectionBackend.Cycle cycle) {
      this.cycle = cycle;
    }

    /**
     * Rechecks local authority before a new exchange. The backend still fences each transaction.
     */
    UUID activeId() {
      requireActive();
      return cycle.id();
    }

    /**
     * Checks local activity and allocates the next safe ordinal before a provider read.
     *
     * @return next safe logical ordinal, allocated immediately before a provider read
     */
    public long nextReadOrdinal() {
      requireActive();
      return ordinal.updateAndGet(
          value -> {
            if (value >= MAX_SAFE_INTEGER) {
              throw new IllegalStateException("Collection read ordinal is exhausted");
            }
            return value + 1;
          });
    }
  }
}
