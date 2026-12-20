package com.blockout.collector.acquisition.ffvb;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Start times for one FFVB client. The caller serializes access with the passage monitor. The
 * rolling limit bounds total volume and the refill independently bounds short bursts.
 */
final class FfvbStartWindow {
  private static final long MINUTE = Duration.ofMinutes(1).toNanos();
  private static final int RECOVERY_RATE = 15;

  private final boolean rolling;
  private int permits;
  private int capacity;
  private int credits;
  private long refilledAt;
  private final long peakPeriod;
  private final long ordinaryPeriod;
  private final List<Long> starts = new ArrayList<>();

  FfvbStartWindow(int permits, Duration peak, Duration ordinary, Integer startsPerMinute) {
    this.rolling = startsPerMinute != null;
    this.permits = rolling ? startsPerMinute : permits;
    this.capacity = rolling ? Math.min(this.permits, FfvbPassageActivity.BURST_READS) : permits;
    this.credits = capacity;
    this.peakPeriod = peak.toNanos();
    this.ordinaryPeriod = Math.max(peakPeriod, ordinary.toNanos());
  }

  private long interval(boolean fast) {
    long period = fast ? peakPeriod : ordinaryPeriod;
    return rolling ? Math.max(period, Math.ceilDiv(MINUTE, permits)) : period;
  }

  /** Account for other connections in preparation without charging failed handshakes. */
  long delay(long now, int reserved, boolean fast) {
    if (reserved >= capacity) {
      return Long.MAX_VALUE;
    }
    int previous = starts.size() - permits + reserved;
    long window = rolling ? MINUTE : interval(fast);
    long wait = previous < 0 ? 0 : window - (now - starts.get(previous));
    if (!rolling || credits == capacity) {
      return wait;
    }
    // A slower passage must never increase the number of unspent credits.
    long period = interval(fast);
    long ticks = (now - refilledAt) / period;
    credits = (int) Math.min(capacity, credits + ticks);
    refilledAt += ticks * period;
    long missing = reserved + 1L - credits;
    return missing > 0 ? Math.max(wait, missing * period - (now - refilledAt)) : wait;
  }

  void record(long departure) {
    if (rolling) {
      // Only a physical start consumes a credit. Idle time cannot save more than capacity.
      if (credits == capacity) {
        refilledAt = departure;
      }
      credits--;
    }
    if (starts.size() == permits) {
      starts.removeFirst();
    }
    starts.addLast(departure);
  }

  void throttled(long now) {
    if (rolling) {
      permits = Math.min(permits, RECOVERY_RATE);
      capacity = 1;
      credits = 0;
      refilledAt = now;
      while (starts.size() > permits) {
        starts.removeFirst();
      }
    }
  }
}
