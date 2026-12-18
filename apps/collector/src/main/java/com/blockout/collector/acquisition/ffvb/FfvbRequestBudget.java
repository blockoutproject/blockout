package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.config.AcquisitionProperties.PermitSettings;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.apache.hc.client5.http.impl.DefaultHttpRequestRetryStrategy;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.HttpStatus;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.util.TimeValue;

/** One collector's FFVB starts and provider pauses, shared by every read and native retry. */
public final class FfvbRequestBudget extends DefaultHttpRequestRetryStrategy {
  static final ScopedValue<Boolean> ACTIVE_SCORE = ScopedValue.newInstance();
  private static final int PRIORITY_RUN = 3;
  // Reuse Apache's delta-seconds and HTTP-date parsing with a longer fallback only for 429.
  private static final DefaultHttpRequestRetryStrategy THROTTLE_DELAY =
      new DefaultHttpRequestRetryStrategy(0, TimeValue.ofMinutes(1));

  private final FfvbPassageActivity activity;
  private static final long MINUTE = Duration.ofMinutes(1).toNanos();
  private static final int RECOVERY_RATE = 15;

  private final LongSupplier clock;
  private final boolean rolling;
  private int permits;
  private int capacity;
  private long fullAt;
  private final long peakPeriod;
  private final long ordinaryPeriod;
  private final long timeout;
  private final List<Long> starts = new ArrayList<>();
  private final Map<Thread, Long> connecting = new HashMap<>();
  private final Deque<Thread> scores = new ArrayDeque<>();
  private final Deque<Thread> ordinary = new ArrayDeque<>();
  private long pausedUntil;
  private int consecutiveScores;

  public FfvbRequestBudget(
      FfvbPassageActivity activity, int permits, Duration peak, PermitSettings settings) {
    this(activity, permits, peak, settings, null, System::nanoTime);
  }

  public FfvbRequestBudget(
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
    this.fullAt = pausedUntil;
    this.rolling = startsPerMinute != null;
    this.permits = rolling ? startsPerMinute : permits;
    this.capacity = rolling ? Math.min(this.permits, FfvbPassageActivity.BURST_READS) : permits;
    this.peakPeriod = peak.toNanos();
    this.ordinaryPeriod = Math.max(peakPeriod, settings.refreshPeriod().toNanos());
    this.timeout = settings.permitTimeout().toNanos();
  }

  /**
   * Queue before borrowing a connection. Leaving an idle connection open for several slots risks
   * losing an export to the peer's keep-alive timeout. Allow one connection setup per available
   * slot and keep the caller's remaining wait until the actual departure.
   */
  public synchronized void awaitConnection() {
    Deque<Thread> waiting = ACTIVE_SCORE.orElse(false) ? scores : ordinary;
    Thread caller = Thread.currentThread();
    waiting.addLast(caller);
    try {
      long now = clock.getAsLong();
      long deadline = now + timeout;
      long admitted = awaitTurn(now, deadline, false);
      connecting.put(caller, deadline - admitted);
    } finally {
      waiting.remove(caller);
      notifyAll();
    }
  }

  /**
   * Record the physical start, accounting for a pause or cadence change during connection setup.
   * Release the next caller immediately, before the response or body is available.
   */
  public synchronized void start() {
    long now = clock.getAsLong();
    long departure = awaitTurn(now, now + connecting.get(Thread.currentThread()), true);
    if (rolling) {
      // Only a physical start consumes a credit. Idle time cannot save more than capacity.
      fullAt = departure + Math.max(0, fullAt - departure) + interval();
    }
    if (starts.size() == permits) {
      starts.removeFirst();
    }
    starts.addLast(departure);
    consecutiveScores =
        ACTIVE_SCORE.orElse(false) && !ordinary.isEmpty() ? consecutiveScores + 1 : 0;
    release();
  }

  /** Also release the turn when setup failed before the transport started. */
  public synchronized void release() {
    if (connecting.remove(Thread.currentThread()) != null) {
      notifyAll();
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
        long delay = Math.max(pause, delayUntilStart(now, reserved));
        if (reserved < capacity && delay <= 0 && (departing || next() == caller)) {
          return now;
        }
        if (remaining == 0) {
          throw FfvbAcquisitionException.permitUnavailable();
        }
        TimeUnit.NANOSECONDS.timedWait(this, delay > 0 ? Math.min(delay, remaining) : remaining);
        now = clock.getAsLong();
      }
    } catch (InterruptedException stopped) {
      caller.interrupt();
      throw new CancellationException("FFVB permit wait interrupted");
    }
  }

  private long interval() {
    long period = activity.isFast() ? peakPeriod : ordinaryPeriod;
    return rolling ? Math.max(period, Math.ceilDiv(MINUTE, permits)) : period;
  }

  /** Account for other connections in preparation without charging failed handshakes. */
  private long delayUntilStart(long now, int reserved) {
    if (reserved >= capacity) {
      return 0;
    }
    int previous = starts.size() - permits + reserved;
    long window = rolling ? MINUTE : interval();
    long wait = previous < 0 ? 0 : window - (now - starts.get(previous));
    if (rolling) {
      // Saved starts alone could otherwise exceed the minute limit on the first refill.
      long refill = fullAt - now - (capacity - reserved - 1) * interval();
      return Math.max(wait, refill);
    }
    return wait;
  }

  private Thread next() {
    if (!scores.isEmpty() && (ordinary.isEmpty() || consecutiveScores < PRIORITY_RUN)) {
      return scores.getFirst();
    }
    return ordinary.getFirst();
  }

  /** Even the last refused attempt must defer other callers. Long pauses end this read. */
  @Override
  public boolean retryRequest(HttpResponse response, int executionCount, HttpContext context) {
    if (response.getCode() == HttpStatus.SC_TOO_MANY_REQUESTS) {
      long delay =
          THROTTLE_DELAY.getRetryInterval(response, executionCount, context).toNanoseconds();
      synchronized (this) {
        long now = clock.getAsLong();
        long pause = Math.max(pausedUntil - now, delay);
        pausedUntil = now + pause;
        if (rolling) {
          permits = Math.min(permits, RECOVERY_RATE);
          capacity = 1;
          while (starts.size() > permits) {
            starts.removeFirst();
          }
        }
        notifyAll();
        if (pause > timeout) {
          return false;
        }
      }
    }
    return super.retryRequest(response, executionCount, context);
  }
}
