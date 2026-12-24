package com.blockout.backend.collection.application.service;

import com.blockout.backend.access.application.ActionAuthorization;
import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.port.FfvbAccessStore;
import com.blockout.backend.collection.application.port.FfvbAccessStore.State;
import com.blockout.backend.generated.ingestion.model.FfvbHoldEnum;
import com.blockout.backend.generated.ingestion.model.FfvbOutcomeEnum;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Serializes FFVB departures across families. The reservation spans HTTP, the lock never does. */
@Service
@RequiredArgsConstructor
public class FfvbAccess {
  private static final int SPACING_SECONDS = 14;
  private static final int BACKGROUND_TURN = 5;
  private static final int FAILURE_LIMIT = 3;

  private final FfvbAccessStore access;
  private final CollectionStore collection;
  private final ActionAuthorization authorization;
  private final Clock clock;

  /** A snapshot for selection only. An expired timed hold allows a single due probe. */
  public record Status(
      Instant nextStart,
      int startsUntilBackground,
      boolean reserved,
      FfvbHoldEnum hold,
      Instant retryAfter,
      boolean probe) {}

  @Transactional(readOnly = true)
  public Status status() {
    return status(access.read(), clock.instant());
  }

  private Status status(State state, Instant now) {
    boolean expired =
        state.hold() == FfvbHoldEnum.RATE_LIMITED
            && state.retryAfter() != null
            && !state.retryAfter().isAfter(now);
    return new Status(
        state.nextStart(),
        state.startsUntilBackground(),
        state.reservationId() != null,
        expired ? null : state.hold(),
        expired ? null : state.retryAfter(),
        expired || state.probe());
  }

  /**
   * Called after checking the incarnation, in the same transaction that grants the selected work.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public UUID reserve(UUID incarnationId, UUID validationCycleId) {
    State state = access.lock();
    Instant now = clock.instant();
    Status current = status(state, now);
    if (current.reserved()
        || current.hold() != null
        || (current.nextStart() != null && current.nextStart().isAfter(now))) {
      throw CollectionConflictException.invalidContext();
    }
    UUID reservation = UUID.randomUUID();
    access.update(
        state.toBuilder()
            .reservationId(reservation)
            .incarnationId(incarnationId)
            .validationCycleId(validationCycleId)
            .hold(null)
            .retryAfter(null)
            .probe(current.probe())
            .build());
    return reservation;
  }

  /**
   * Complete the exact outstanding exchange under the runtime fence. A missing send time must
   * identify a known pre-send failure. An uncertain transmission leaves the reservation intact.
   *
   * @return the associated validation cycle, if any
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public UUID complete(
      UUID incarnationId,
      UUID reservationId,
      FfvbOutcomeEnum outcome,
      Instant startedAt,
      Instant retryAfter) {
    State state = access.lock();
    if (!incarnationId.equals(state.incarnationId())
        || !reservationId.equals(state.reservationId())
        || !validReport(state, outcome, startedAt, retryAfter)) {
      throw CollectionConflictException.invalidContext();
    }

    int failures =
        switch (outcome) {
          case TRANSPORT_FAILURE, ROUTE_FAILURE -> state.consecutiveFailures() + 1;
          case LOCAL_REFUSAL -> state.consecutiveFailures();
          default -> 0;
        };
    FfvbHoldEnum hold = restriction(outcome, failures);
    State.StateBuilder next =
        release(state)
            .consecutiveFailures(failures)
            .hold(hold)
            .retryAfter(retryAfter)
            .probe(state.probe() && hold == null && outcome != FfvbOutcomeEnum.VALID);
    if (startedAt != null) {
      next.nextStart(startedAt.plusSeconds(SPACING_SECONDS))
          .startsUntilBackground(
              state.startsUntilBackground() == 1
                  ? BACKGROUND_TURN
                  : state.startsUntilBackground() - 1);
    }
    access.update(next.build());
    return state.validationCycleId();
  }

  private boolean validReport(
      State state, FfvbOutcomeEnum outcome, Instant startedAt, Instant retryAfter) {
    if (startedAt != null
        && (startedAt.isAfter(clock.instant())
            || (state.nextStart() != null && startedAt.isBefore(state.nextStart())))) {
      return false;
    }
    return switch (outcome) {
      case LOCAL_REFUSAL, ROUTE_FAILURE -> startedAt == null && retryAfter == null;
      case TRANSPORT_FAILURE -> retryAfter == null;
      case RATE_LIMITED, UNAVAILABLE, ACCESS_DENIED -> startedAt != null;
      case VALID, INVALID_CONTENT, REDIRECT -> startedAt != null && retryAfter == null;
    };
  }

  private FfvbHoldEnum restriction(FfvbOutcomeEnum outcome, int failures) {
    return switch (outcome) {
      case RATE_LIMITED -> FfvbHoldEnum.RATE_LIMITED;
      case ACCESS_DENIED -> FfvbHoldEnum.ACCESS_DENIED;
      case UNAVAILABLE -> FfvbHoldEnum.UNAVAILABLE;
      case TRANSPORT_FAILURE, ROUTE_FAILURE ->
          failures >= FAILURE_LIMIT ? FfvbHoldEnum.TRANSPORT_FAILURES : null;
      case VALID, INVALID_CONTENT, REDIRECT, LOCAL_REFUSAL -> null;
    };
  }

  /**
   * The operator verifies access and route, and stops a previous sender before clearing an
   * uncertain attempt. Replacement fences late reports. Retain all known time bounds.
   */
  @Transactional
  public Status rearm(UUID operator) {
    UUID current = collection.lockRuntime().incarnationId();
    State state = access.lock();
    authorization.require(operator, Permission.MANAGE_COLLECTION);
    boolean uncertain = state.reservationId() != null;
    if (uncertain ? state.incarnationId().equals(current) : state.hold() == null) {
      throw CollectionConflictException.invalidContext();
    }
    Instant now = clock.instant();
    Instant earliest = latest(state.nextStart(), state.retryAfter());
    if (uncertain) {
      earliest = latest(earliest, now.plusSeconds(SPACING_SECONDS));
    }
    State cleared =
        release(state).hold(null).retryAfter(null).nextStart(earliest).probe(true).build();
    access.update(cleared);
    return status(cleared, now);
  }

  private Instant latest(Instant first, Instant second) {
    return first == null || (second != null && second.isAfter(first)) ? second : first;
  }

  private State.StateBuilder release(State state) {
    return state.toBuilder().reservationId(null).incarnationId(null).validationCycleId(null);
  }
}
