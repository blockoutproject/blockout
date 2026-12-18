package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.config.AcquisitionProperties.PermitSettings;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.apache.hc.client5.http.impl.DefaultHttpRequestRetryStrategy;
import org.apache.hc.core5.http.EntityDetails;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.HttpResponseInterceptor;
import org.apache.hc.core5.http.HttpStatus;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.util.TimeValue;

/** One collector's FFVB starts and provider pauses, shared by every read and native retry. */
public final class FfvbRequestBudget extends DefaultHttpRequestRetryStrategy
    implements HttpResponseInterceptor {
  static final ScopedValue<Boolean> ACTIVE_SCORE = ScopedValue.newInstance();
  private static final int PRIORITY_RUN = 3;
  // Reuse Apache's delta-seconds and HTTP-date parsing with a longer fallback only for 429.
  private static final DefaultHttpRequestRetryStrategy THROTTLE_DELAY =
      new DefaultHttpRequestRetryStrategy(0, TimeValue.ofMinutes(1));

  // The activity monitor also wakes queued readers when the passage cadence changes.
  private final FfvbPassageActivity activity;
  private final LongSupplier clock;
  private final FfvbStartWindow window;
  private final long timeout;
  private final Map<Thread, Long> connecting = new HashMap<>();
  private final Deque<Thread> scores = new ArrayDeque<>();
  private final Deque<Thread> ordinary = new ArrayDeque<>();
  private long pausedUntil;
  private int consecutiveScores;

  public FfvbRequestBudget(
      FfvbPassageActivity activity,
      int permits,
      Duration peak,
      PermitSettings settings,
      Integer startsPerMinute) {
    this(activity, permits, peak, settings, startsPerMinute, System::nanoTime);
  }

  FfvbRequestBudget(
      FfvbPassageActivity activity,
      int permits,
      Duration peak,
      PermitSettings settings,
      Integer startsPerMinute,
      LongSupplier clock) {
    super(2, TimeValue.ofSeconds(1));
    this.activity = activity;
    this.clock = clock;
    this.pausedUntil = clock.getAsLong();
    this.window = new FfvbStartWindow(permits, peak, settings.refreshPeriod(), startsPerMinute);
    this.timeout = settings.permitTimeout().toNanos();
  }

  /**
   * Queue before borrowing a connection. Leaving an idle connection open for several slots risks
   * losing an export to the peer's keep-alive timeout. Allow one connection setup per available
   * slot and keep the caller's remaining wait until the actual departure.
   */
  public void awaitConnection() {
    synchronized (activity) {
      Deque<Thread> waiting = ACTIVE_SCORE.orElse(false) ? scores : ordinary;
      Thread caller = Thread.currentThread();
      waiting.addLast(caller);
      try {
        long now = clock.getAsLong();
        long deadline = now + timeout;
        long admitted = awaitTurn(now, deadline, false);
        connecting.put(caller, deadline - admitted);
        // A pending connection takes its place in the ordering, without spending a start.
        consecutiveScores = waiting == scores && !ordinary.isEmpty() ? consecutiveScores + 1 : 0;
      } finally {
        waiting.remove(caller);
        activity.notifyAll();
      }
    }
  }

  /**
   * Record the physical start, accounting for a pause or cadence change during connection setup.
   * Release the next caller immediately, before the response or body is available.
   */
  public void start() {
    synchronized (activity) {
      long now = clock.getAsLong();
      long departure = awaitTurn(now, now + connecting.get(Thread.currentThread()), true);
      window.record(departure);
      release();
    }
  }

  /** Also release the turn when setup failed before the transport started. */
  public void release() {
    synchronized (activity) {
      if (connecting.remove(Thread.currentThread()) != null) {
        activity.notifyAll();
      }
    }
  }

  private long awaitTurn(long now, long deadline, boolean departing) {
    Thread caller = Thread.currentThread();
    try {
      while (true) {
        long remaining = deadline - now;
        long pause = pausedUntil - now;
        if (remaining < 0 || pause > remaining) {
          throw FfvbAcquisitionException.permitUnavailable();
        }
        int reserved = departing ? 0 : connecting.size();
        long delay = Math.max(pause, window.delay(now, reserved, activity.isFast()));
        if (delay <= 0 && (departing || next() == caller)) {
          return now;
        }
        if (remaining == 0) {
          throw FfvbAcquisitionException.permitUnavailable();
        }
        TimeUnit.NANOSECONDS.timedWait(
            activity, delay > 0 ? Math.min(delay, remaining) : remaining);
        now = clock.getAsLong();
      }
    } catch (InterruptedException stopped) {
      caller.interrupt();
      throw new CancellationException("FFVB permit wait interrupted");
    }
  }

  private Thread next() {
    if (!scores.isEmpty() && (ordinary.isEmpty() || consecutiveScores < PRIORITY_RUN)) {
      return scores.getFirst();
    }
    return ordinary.getFirst();
  }

  /** Apply a 429 as soon as its headers arrive, before decoding or retry decisions. */
  @Override
  public void process(HttpResponse response, EntityDetails entity, HttpContext context) {
    if (response.getCode() != HttpStatus.SC_TOO_MANY_REQUESTS) {
      return;
    }
    long delay = THROTTLE_DELAY.getRetryInterval(response, 1, context).toNanoseconds();
    synchronized (activity) {
      long now = clock.getAsLong();
      pausedUntil = now + Math.max(pausedUntil - now, delay);
      window.throttled(now);
      activity.notifyAll();
    }
  }

  /** Refuse a retry that would sleep beyond the permit budget. */
  @Override
  public boolean retryRequest(HttpResponse response, int executionCount, HttpContext context) {
    synchronized (activity) {
      if (pausedUntil - clock.getAsLong() > timeout) {
        return false;
      }
    }
    return super.retryRequest(response, executionCount, context);
  }
}
