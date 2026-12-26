package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.Access;
import com.blockout.collector.acquisition.application.CollectionBackend.ReportExchange;
import com.blockout.collector.acquisition.application.CollectionBackend.Reservation;
import com.blockout.collector.acquisition.application.CollectionBackend.ReserveExchange;
import com.blockout.collector.acquisition.application.CollectionMetrics;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient.Attempt;
import com.blockout.collector.generated.ingestion.model.ExchangeHoldEnum;
import com.blockout.collector.generated.ingestion.model.ExchangeOutcomeEnum;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jspecify.annotations.Nullable;

/**
 * Enforce one grant per physical transfer. The scheduler, never a waiting reader, owns the delay.
 */
public class FfvbRequestBudget {
  private final Clock clock;
  private final MeterRegistry meters;
  private final ScopedValue<Turn> current = ScopedValue.newInstance();
  private long lastStart;
  private boolean started;
  private volatile double nextStart = Double.NaN;
  private volatile @Nullable String suspension;

  @Getter(AccessLevel.PACKAGE)
  private final @Nullable FfvbPilot pilot;

  /** The optional qualification restriction shares the ordinary FFVB budget. */
  public FfvbRequestBudget(
      Clock clock, MeterRegistry meters, @Nullable FfvbPilotProperties settings) {
    this.clock = clock;
    this.meters = meters;
    pilot = settings == null ? null : new FfvbPilot(clock, settings);
    CollectionMetrics.record(
        () -> {
          Gauge.builder("collection.ffvb.access.next.start.time", this, budget -> budget.nextStart)
              .description(
                  "Earliest possible FFVB start at the last access check or confirmed outcome, in Unix time")
              .baseUnit("seconds")
              .register(meters);
          for (String reason : List.of("reserved", "temporary", "review")) {
            Gauge.builder(
                    "collection.ffvb.access.suspended", this, budget -> budget.suspended(reason))
                .tag("reason", reason)
                .register(meters);
          }
        });
  }

  private double suspended(String reason) {
    String current = suspension;
    if (current == null) {
      return Double.NaN;
    }
    return reason.equals(current) ? 1 : 0;
  }

  void observe(Access access, Instant earliest) {
    if (access.reserved()) {
      suspension = "reserved";
      nextStart = Double.NaN;
      return;
    }
    observe(access.hold(), access.retryAfter(), earliest);
  }

  // A bounded session can end at this report, without a subsequent access check.
  private void observeReport(Access access, ReportExchange report) {
    Instant earliest = clock.instant().plus(delay(access));
    if (report.startedAt() != null) {
      Instant bound = report.startedAt().plusMillis(access.minimumSpacingMillis());
      if (bound.isAfter(earliest)) {
        earliest = bound;
      }
    }
    observe(report.hold(), report.retryAfter(), earliest);
  }

  private void observe(@Nullable ExchangeHoldEnum hold, @Nullable Instant retry, Instant earliest) {
    suspension = hold == null ? "" : hold.getValue();
    if (hold == ExchangeHoldEnum.REVIEW) {
      nextStart = Double.NaN;
      return;
    }
    nextStart =
        retry != null && retry.isAfter(earliest)
            ? retry.getEpochSecond()
            : earliest.getEpochSecond();
  }

  /** Use elapsed time as well as the durable bound across restarts and wall-clock changes. */
  Duration delay(Access access) {
    Duration remaining =
        started
            ? Duration.ofMillis(access.minimumSpacingMillis())
                .minusNanos(System.nanoTime() - lastStart)
            : Duration.ZERO;
    if (access.nextStart() != null) {
      Duration persisted = Duration.between(clock.instant(), access.nextStart());
      if (persisted.compareTo(remaining) > 0) {
        remaining = persisted;
      }
    }
    return remaining.isNegative() ? Duration.ZERO : remaining;
  }

  Turn reserve(
      CollectionBackend backend,
      Access access,
      ReserveExchange request,
      @Nullable FfvbExchange redirect,
      UUID scopeKey) {
    if (access.reserved() || access.hold() != null || !delay(access).isZero()) {
      throw refused();
    }
    if (pilot != null) {
      pilot.requireSlot();
    }
    // An unconfirmed reservation or report must not leave the previous open state visible.
    suspension = null;
    nextStart = Double.NaN;
    Reservation reservation = backend.reserve(request);
    suspension = "reserved";
    return new Turn(backend, access, request, reservation, redirect, scopeKey);
  }

  /** Called after connection establishment, immediately before sending to the provider. */
  public void beforeStart(Runnable requireActive) {
    Turn turn = authorized();
    if (turn.sent || !delay(turn.access).isZero()) {
      throw refused();
    }
    requireActive.run();
    if (pilot != null) {
      pilot.consume();
    }
    turn.sent = true;
    started = true;
    lastStart = System.nanoTime();
    CollectionMetrics.record(
        () ->
            meters
                .timer("collection.ffvb.permit.wait", "outcome", "started")
                .record(lastStart - turn.admitted, TimeUnit.NANOSECONDS));
  }

  private Turn authorized() {
    if (!current.isBound()) {
      throw refused();
    }
    return current.get();
  }

  PermitUnavailable refused() {
    CollectionMetrics.record(
        () ->
            meters
                .timer("collection.ffvb.permit.wait", "outcome", "refused")
                .record(Duration.ZERO));
    return new PermitUnavailable(null);
  }

  /** A request cannot invoke the transport outside its own grant or reuse a spent grant. */
  public ProviderResponse read(Attempt request, int maxRedirects) {
    Turn turn = authorized();
    if (turn.exchange != null) {
      throw refused();
    }
    if (pilot != null) {
      pilot.requireSlot();
      maxRedirects = 0;
    }
    FfvbExchange exchange =
        turn.redirect == null ? new FfvbExchange(request, maxRedirects) : turn.redirect;
    turn.exchange = exchange;
    turn.redirect = null;
    ProviderResponse response;
    try {
      response = exchange.send(meters, clock);
    } catch (RuntimeException failure) {
      turn.failed =
          !(failure instanceof PermitUnavailable || failure instanceof CancellationException);
      turn.confirm(
          turn.reservation.grants().stream()
              .filter(CollectionBackend.Grant::optional)
              .map(grant -> grant.target().scopeId())
              .toList());
      if (turn.failed && exchange.startedAt() == null) {
        throw new PermitUnavailable(failure);
      }
      throw failure;
    }
    turn.redirect = exchange.next();
    if (turn.redirect != null) {
      throw new NextHop();
    }
    Instant receivedAt = clock.instant();
    if (turn.reservation.grants().stream().noneMatch(CollectionBackend.Grant::optional)) {
      turn.confirm(List.of());
    }
    return new ProviderResponse(response.body(), response.url(), receivedAt);
  }

  static final class NextHop extends CancellationException {}

  /** One correlated report, including refusal or cancellation before transmission. */
  @Accessors(fluent = true)
  final class Turn {
    private final CollectionBackend backend;
    private final Access access;
    private final ReserveExchange request;
    private final UUID scopeKey;
    @Getter private final Reservation reservation;
    private final long admitted = System.nanoTime();
    @Getter private @Nullable FfvbExchange redirect;
    private @Nullable FfvbExchange exchange;
    private boolean sent;
    private boolean reported;
    @Getter private boolean failed;
    @Getter private boolean suspended;

    private Turn(
        CollectionBackend backend,
        Access access,
        ReserveExchange request,
        Reservation reservation,
        @Nullable FfvbExchange redirect,
        UUID scopeKey) {
      this.backend = backend;
      this.access = access;
      this.request = request;
      this.scopeKey = scopeKey;
      this.reservation = reservation;
      this.redirect = redirect;
    }

    void run(Consumer<Turn> read) {
      if (reported) {
        throw refused();
      }
      try {
        ScopedValue.where(current, this).run(() -> read.accept(this));
      } catch (NextHop next) {
        // Only the scheduler can authorize this destination on another physical turn.
      } finally {
        confirm(List.of());
      }
    }

    @Nullable Instant startedAt() {
      return exchange == null ? null : exchange.startedAt();
    }

    void confirm(List<UUID> unused) {
      if (reported) {
        return;
      }
      reported = true;
      Instant start = startedAt();
      Instant after = exchange == null ? null : exchange.retryAfter();
      boolean redirected = exchange != null && exchange.redirected();
      boolean review = exchange != null && exchange.review();
      boolean restricted = review || after != null;
      failed = failed && !restricted;
      ExchangeOutcomeEnum outcome;
      if (failed) {
        outcome = ExchangeOutcomeEnum.FAILURE;
      } else if (start == null) {
        outcome = ExchangeOutcomeEnum.NOT_SENT;
      } else if (restricted || redirected) {
        outcome = ExchangeOutcomeEnum.INCONCLUSIVE;
      } else {
        outcome = ExchangeOutcomeEnum.VALID;
      }
      ExchangeHoldEnum hold = null;
      if (review || failed && (access.probe() || access.consecutiveFailures() >= 2)) {
        hold = ExchangeHoldEnum.REVIEW;
      } else if (after != null) {
        hold = ExchangeHoldEnum.TEMPORARY;
      }
      suspended = hold != null;
      ReportExchange report =
          new ReportExchange(
              request.incarnationId(),
              request.provider(),
              reservation.reservationId(),
              outcome,
              start,
              hold,
              after,
              redirected,
              unused,
              scopeKey);
      suspension = null;
      backend.report(report);
      CollectionMetrics.record(() -> observeReport(access, report));
    }
  }
}
