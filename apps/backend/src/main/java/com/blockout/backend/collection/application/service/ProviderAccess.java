package com.blockout.backend.collection.application.service;

import com.blockout.backend.access.application.ActionAuthorization;
import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionExchange.ScopeFailure;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.port.ProviderAccessStore;
import com.blockout.backend.collection.application.port.ProviderAccessStore.Hold;
import com.blockout.backend.collection.application.port.ProviderAccessStore.State;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Serializes departures for each configured provider across seasons and control families. */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(ProviderAccessProperties.class)
public class ProviderAccess {
  private final ProviderAccessProperties profiles;
  private final ProviderAccessStore access;
  private final CollectorRuntimeAccess runtime;
  private final CollectionStore collection;
  private final ActionAuthorization authorization;
  private final Clock clock;

  public record Status(
      Duration minimumSpacing,
      Instant nextStart,
      long starts,
      int consecutiveFailures,
      boolean reserved,
      Hold hold,
      Instant retryAfter,
      boolean probe,
      List<ScopeFailure> scopeFailures) {
    public Status {
      scopeFailures = List.copyOf(scopeFailures);
    }
  }

  /** A provider decides whether a response verifies access and whether it requires a hold. */
  public enum Outcome {
    VALID,
    INCONCLUSIVE,
    FAILURE,
    NOT_SENT
  }

  /**
   * Only a proven non-send can omit startedAt. A failure can precede transmission. A local non-send
   * preserves the failure count. An uncertain transfer leaves the reservation open.
   */
  public record Report(
      UUID reservationId,
      Instant startedAt,
      Outcome outcome,
      Hold hold,
      Instant retryAfter,
      UUID scopeKey) {
    private boolean validFor(State state, Instant now) {
      if (reservationId == null
          || !reservationId.equals(state.reservationId())
          || outcome == null) {
        return false;
      }
      if ((hold == Hold.TEMPORARY && retryAfter == null) || (hold == null && retryAfter != null)) {
        return false;
      }
      if (startedAt != null && (startedAt.isBefore(state.reservedAt()) || startedAt.isAfter(now))) {
        return false;
      }
      return switch (outcome) {
        case VALID -> startedAt != null && hold == null;
        case INCONCLUSIVE -> startedAt != null;
        case FAILURE -> true;
        case NOT_SENT -> startedAt == null && hold == null;
      };
    }

    private int failures(int previous) {
      return switch (outcome) {
        case FAILURE -> previous + 1;
        case NOT_SENT -> previous;
        case VALID, INCONCLUSIVE -> 0;
      };
    }
  }

  /** For selection only. Expiry permits a probe, never ordinary service on its own. */
  @Transactional(readOnly = true)
  public Status status(CollectionProviderEnum provider) {
    Duration spacing = profiles.spacing(provider);
    return status(access.read(provider), spacing, clock.instant(), access.scopeFailures(provider));
  }

  private Status status(
      State state, Duration spacing, Instant now, List<ScopeFailure> scopeFailures) {
    boolean expired =
        state.hold() == Hold.TEMPORARY
            && state.retryAfter() != null
            && !state.retryAfter().isAfter(now);
    return new Status(
        spacing,
        state.nextStart(),
        state.starts(),
        state.consecutiveFailures(),
        state.reservationId() != null,
        expired ? null : state.hold(),
        expired ? null : state.retryAfter(),
        expired || state.probe(),
        scopeFailures);
  }

  /**
   * Reserve in the same short transaction as the selected work. Only the reservation survives while
   * the collector performs the exchange. No database lock spans a provider call.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public UUID reserve(CollectionProviderEnum provider, UUID incarnationId) {
    return reserve(provider, incarnationId, null);
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public UUID reserve(CollectionProviderEnum provider, UUID incarnationId, UUID validationCycleId) {
    runtime.requireCurrent(incarnationId);
    Duration spacing = profiles.spacing(provider);
    State state = access.lock(provider);
    Instant now = clock.instant();
    // Reservation needs the provider guard only. Scope selection belongs to the reader.
    Status current = status(state, spacing, now, List.of());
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
            .reservedAt(now)
            .validationCycleId(validationCycleId)
            .hold(null)
            .retryAfter(null)
            .probe(current.probe())
            .build());
    return reservation;
  }

  /** Reject stale and backdated reports without discharging the outstanding reservation. */
  @Transactional(propagation = Propagation.MANDATORY)
  public UUID complete(CollectionProviderEnum provider, UUID incarnationId, Report report) {
    runtime.requireCurrent(incarnationId);
    Duration spacing = profiles.spacing(provider);
    State state = access.lock(provider);
    Instant now = clock.instant();
    if (!incarnationId.equals(state.incarnationId()) || !report.validFor(state, now)) {
      throw CollectionConflictException.invalidContext();
    }
    State.StateBuilder next =
        release(state)
            .consecutiveFailures(report.failures(state.consecutiveFailures()))
            .hold(report.hold())
            .retryAfter(report.retryAfter())
            .probe(state.probe() && report.hold() == null && report.outcome() != Outcome.VALID);
    if (report.startedAt() != null) {
      next.nextStart(report.startedAt().plus(spacing)).starts(state.starts() + 1);
    }
    if (report.scopeKey() != null) {
      if (report.outcome() == Outcome.FAILURE) {
        access.recordFailure(provider, report.scopeKey(), now);
      } else if (report.outcome() == Outcome.VALID) {
        access.clearFailure(provider, report.scopeKey());
      }
    }
    access.update(next.build());
    return state.validationCycleId();
  }

  /**
   * The operator verifies access and stops the former sender before clearing an uncertain exchange.
   * Runtime replacement fences late reports. Retain every known time bound.
   */
  @Transactional
  public Status rearm(CollectionProviderEnum provider, UUID operator) {
    UUID current = collection.lockRuntime().incarnationId();
    Duration spacing = profiles.spacing(provider);
    State state = access.lock(provider);
    authorization.require(operator, Permission.MANAGE_COLLECTION);
    boolean uncertain = state.reservationId() != null;
    if (uncertain ? state.incarnationId().equals(current) : state.hold() == null) {
      throw CollectionConflictException.invalidContext();
    }
    Instant now = clock.instant();
    Instant earliest = latest(state.nextStart(), state.retryAfter());
    if (uncertain) {
      earliest = latest(earliest, now.plus(spacing));
    }
    State cleared =
        release(state).hold(null).retryAfter(null).nextStart(earliest).probe(true).build();
    access.update(cleared);
    return status(cleared, spacing, now, access.scopeFailures(provider));
  }

  private Instant latest(Instant first, Instant second) {
    return first == null || (second != null && second.isAfter(first)) ? second : first;
  }

  private State.StateBuilder release(State state) {
    return state.toBuilder()
        .reservationId(null)
        .incarnationId(null)
        .reservedAt(null)
        .validationCycleId(null);
  }
}
