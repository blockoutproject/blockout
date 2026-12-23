package com.blockout.collector.acquisition.ffvb;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

/** Monotonic departure times shared across FFVB readers. Only an actual start consumes capacity. */
final class FfvbPace {
  private static final long MINUTE = Duration.ofMinutes(1).toNanos();
  private static final int RECOVERY_LIMIT = 15;

  private final Deque<Long> starts = new ArrayDeque<>();
  private final long peak;
  private final long ordinary;
  private final boolean rollingMinute;
  private int limit;
  private long refill;
  private long fullAt;
  private @Nullable Long pausedUntil;

  FfvbPace(int permits, Duration ordinary, Duration peak, @Nullable Integer startsPerMinute) {
    this.peak = peak.toNanos();
    this.ordinary = Math.max(ordinary.toNanos(), this.peak);
    rollingMinute = startsPerMinute != null;
    limit = rollingMinute ? startsPerMinute : permits;
    if (rollingMinute) {
      refill = Math.max(this.ordinary, Math.ceilDiv(MINUTE, limit));
    }
  }

  long delayNanos(long now, boolean fast) {
    long delay = pauseRemainingNanos(now);
    long period = rollingMinute ? MINUTE : fast ? peak : ordinary;
    if (starts.size() == limit) {
      delay = Math.max(delay, period - (now - starts.getFirst()));
    }
    if (rollingMinute && !starts.isEmpty()) {
      // Before a refusal, three starts fit when full and one fits two intervals before full.
      long reserve = pausedUntil == null ? 2 * refill : 0;
      delay = Math.max(delay, fullAt - now - reserve);
    } else if (resumed()) {
      delay = Math.max(delay, period - (now - starts.getLast()));
    }
    return delay;
  }

  void started(long now) {
    if (rollingMinute) {
      long debt = starts.isEmpty() ? 0 : Math.max(0, fullAt - now);
      fullAt = now + debt + refill;
    } else if (resumed()) {
      pausedUntil = null;
    }
    if (starts.size() == limit) {
      starts.removeFirst();
    }
    starts.addLast(now);
  }

  void pause(long now, Duration delay) {
    pausedUntil = now + Math.max(pauseRemainingNanos(now), TimeUnit.NANOSECONDS.convert(delay));
    if (rollingMinute) {
      fullAt = pausedUntil;
      limit = Math.min(limit, RECOVERY_LIMIT);
      refill = Math.max(refill, MINUTE / RECOVERY_LIMIT);
      while (starts.size() > limit) {
        starts.removeFirst();
      }
    }
  }

  long pauseRemainingNanos(long now) {
    return pausedUntil == null ? 0 : Math.max(0, pausedUntil - now);
  }

  private boolean resumed() {
    return pausedUntil != null && !starts.isEmpty() && starts.getLast() - pausedUntil >= 0;
  }
}
