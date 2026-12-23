package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.config.AcquisitionProperties.PermitSettings;
import com.blockout.collector.config.FfvbLimits;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * One FFVB departure order across all seasons and readers. A worker reserves the next turn before
 * connecting. Only the transport spends it. The response and sporting writes run outside the gate.
 */
public final class FfvbRequestBudget {
  private final Clock clock;
  private final MeterRegistry meters;
  private final FfvbPace pace;
  private final long timeout;
  private final int concurrency;
  private final ScopedValue<FfvbRead> current = ScopedValue.newInstance();
  private final Map<Thread, List<FfvbRead>> waiting = new HashMap<>();
  private @Nullable Thread reserved;
  private int fastPassages;
  private long starts;
  private long dispatchNanos;
  private long permitNanos;

  public FfvbRequestBudget(
      AcquisitionProperties properties, FfvbLimits limits, Clock clock, MeterRegistry meters) {
    this.clock = clock;
    this.meters = meters;
    PermitSettings settings = properties.resolvePermitSettings(properties.ffvbBudget());
    timeout = settings.permitTimeout().toNanos();
    int width = limits.startsPerMinute() == null ? 4 : 3;
    if (properties.concurrencyPerProvider() != null) {
      width = Math.min(width, properties.concurrencyPerProvider());
    }
    concurrency = limits.concurrency() == null ? width : Math.min(width, limits.concurrency());
    pace =
        new FfvbPace(
            properties.permitsPerPeriod(),
            settings.refreshPeriod(),
            limits.peakPeriod(),
            limits.startsPerMinute());
  }

  /** Shared ceiling for the connection pool and publication readers. */
  public int concurrency() {
    return concurrency;
  }

  synchronized void fastPassage(boolean entering) {
    fastPassages += entering ? 1 : -1;
    notifyAll();
  }

  /** A refusal applies immediately to every FFVB read, even when no retry is attempted. */
  public synchronized void pause(Duration delay) {
    pace.pause(System.nanoTime(), delay);
    notifyAll();
    meters.counter("collection.ffvb.throttled").increment();
  }

  /** Apache can only retry within the configured maximum wait. */
  public synchronized boolean canRetry() {
    return pace.pauseRemainingNanos(System.nanoTime()) <= timeout;
  }

  /** Bound live readers by width. Never allocate a worker per match or retain a catch-up queue. */
  void dispatch(List<FfvbRead> reads, int width) {
    int lanes = Math.min(reads.size(), width);
    if (lanes <= 1) {
      drain(reads);
      return;
    }
    try (ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor()) {
      ExecutorCompletionService<Void> completed = new ExecutorCompletionService<>(workers);
      try {
        for (int i = 0; i < lanes; i++) {
          completed.submit(() -> drain(reads), null);
        }
        for (int i = 0; i < lanes; i++) {
          completed.take().get();
        }
      } finally {
        workers.shutdownNow();
      }
    } catch (InterruptedException stopped) {
      throw interrupted("FFVB dispatch interrupted", stopped);
    } catch (ExecutionException failed) {
      if (failed.getCause() instanceof RuntimeException failure) {
        throw failure;
      }
      throw new IllegalStateException("FFVB reader failed", failed.getCause());
    }
  }

  /** Discovery served this exact group. Release waiting readers even during a long refill. */
  synchronized void served(List<FfvbRead> reads, List<Target> group) {
    if (reads.removeIf(read -> read.targets() == group)) {
      notifyAll();
    }
  }

  private void drain(List<FfvbRead> reads) {
    FfvbRead next;
    while ((next = reserve(reads, false)) != null) {
      try {
        ScopedValue.where(current, next).run(next.fetch());
      } finally {
        release();
      }
    }
  }

  /** Discovery can supply an admitted page. Its necessary export follows that page's urgency. */
  <T> T forPage(URI url, List<Target> targets, Supplier<T> fetch) {
    FfvbRead read = new FfvbRead(url, targets, () -> true, () -> {});
    return ScopedValue.where(current, read).call(fetch::get);
  }

  /** Each redirect, retry and standalone request must compete for another physical turn. */
  public synchronized void beforeConnect(String link, String operation) {
    if (reserved != Thread.currentThread()) {
      FfvbRead read =
          current.isBound()
              ? current.get()
              : FfvbRead.external(
                  URI.create(link), clock.instant(), "current_entry".equals(operation));
      // A required CSV waits for dispatch as a page would. Its permit wait starts on selection.
      boolean continuation = current.isBound() && "export".equals(operation);
      reserve(new ArrayList<>(List.of(read)), !continuation);
    }
    try {
      awaitPace();
    } catch (RuntimeException failure) {
      release();
      throw failure;
    }
  }

  /** A connection can take time. Check for a newer refusal before spending the physical start. */
  public synchronized void beforeStart(Runnable requireActive) {
    try {
      awaitPace();
      requireActive.run();
      long now = System.nanoTime();
      pace.started(now);
      starts++;
      meters
          .timer("collection.ffvb.permit.wait", "outcome", "started")
          .record(dispatchNanos + permitNanos, TimeUnit.NANOSECONDS);
    } finally {
      release();
    }
  }

  /** A failed connection or cancelled job frees its own turn without incrementing the count. */
  public synchronized void release() {
    if (reserved == Thread.currentThread()) {
      reserved = null;
    }
    notifyAll();
  }

  private synchronized @Nullable FfvbRead reserve(List<FfvbRead> reads, boolean physical) {
    Thread worker = Thread.currentThread();
    long since = System.nanoTime();
    waiting.put(worker, reads);
    try {
      while (!reads.isEmpty()) {
        if (reserved == null) {
          long now = System.nanoTime();
          long remaining = physical ? timeout - (now - since) : timeout;
          long delay = pace.delayNanos(now, fastPassages > 0);
          // Keep the choice open while capacity refills. A newly due fifth turn can still win.
          // Scheduled work waits in the queue for its normal slot. A provider pause is
          // different: never hold a reader beyond the permit deadline for a 429.
          boolean scheduled = !physical && timeout > 0 && pace.pauseRemainingNanos(now) == 0;
          if (delay > 0 && (scheduled || delay <= remaining)) {
            TimeUnit.NANOSECONDS.timedWait(this, delay);
            continue;
          }
          FfvbRead chosen = select();
          if (chosen != null && reads.remove(chosen)) {
            reserved = worker;
            // Dispatch backlog is visible in the timer but does not spend the HTTP permit timeout.
            long elapsed = System.nanoTime() - since;
            dispatchNanos = physical ? 0 : elapsed;
            permitNanos = physical ? elapsed : 0;
            return chosen;
          }
        }
        if (physical) {
          long remaining = timeout - (System.nanoTime() - since);
          if (remaining <= 0) {
            throw refused(System.nanoTime() - since);
          }
          TimeUnit.NANOSECONDS.timedWait(this, remaining);
        } else {
          wait();
        }
      }
      return null;
    } catch (InterruptedException stopped) {
      throw interrupted("FFVB permit wait interrupted", stopped);
    } finally {
      waiting.remove(worker);
      if (reserved == null) {
        notifyAll();
      }
    }
  }

  /** Only work with a free reader participates. A blocked binding cannot win a turn. */
  private @Nullable FfvbRead select() {
    Instant now = clock.instant();
    boolean fifth = (starts + 1) % 5 == 0;
    FfvbRead best = null;
    FfvbRead.Priority priority = null;
    for (List<FfvbRead> reads : waiting.values()) {
      for (FfvbRead read : reads) {
        if (!read.ready().getAsBoolean()) {
          continue;
        }
        FfvbRead.Priority candidate = read.priority(now, fifth);
        if (priority == null || candidate.precedes(priority, fifth)) {
          best = read;
          priority = candidate;
        }
      }
    }
    return best;
  }

  private synchronized void awaitPace() {
    while (true) {
      long now = System.nanoTime();
      long delay = pace.delayNanos(now, fastPassages > 0);
      if (delay <= 0) {
        return;
      }
      if (delay > timeout - permitNanos) {
        throw refused(dispatchNanos + permitNanos);
      }
      try {
        TimeUnit.NANOSECONDS.timedWait(this, delay);
      } catch (InterruptedException stopped) {
        throw interrupted("FFVB permit wait interrupted", stopped);
      }
      permitNanos += System.nanoTime() - now;
    }
  }

  private PermitUnavailable refused(long elapsed) {
    meters
        .timer("collection.ffvb.permit.wait", "outcome", "refused")
        .record(elapsed, TimeUnit.NANOSECONDS);
    return new PermitUnavailable(null);
  }

  private static CancellationException interrupted(String message, InterruptedException stopped) {
    Thread.currentThread().interrupt();
    CancellationException cancelled = new CancellationException(message);
    cancelled.initCause(stopped);
    return cancelled;
  }
}
