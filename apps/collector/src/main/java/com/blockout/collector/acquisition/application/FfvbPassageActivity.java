package com.blockout.collector.acquisition.application;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/** Shares FFVB peak activity across admitted seasonal passages in the collector instance. */
@Component
public final class FfvbPassageActivity {
  /** Maximum concurrent publications and HTTP connections used for FFVB. */
  public static final int MAX_CONCURRENT_READS = 4;

  private final AtomicInteger fastPassages = new AtomicInteger();

  /**
   * Holds peak capacity until the last overlapping fast passage completes or fails.
   *
   * @param fast whether the periodic passage contains an eligible rapid FFVB calendar
   * @param passage the admitted work through its closure attempt
   */
  public void run(boolean fast, Runnable passage) {
    if (!fast) {
      passage.run();
      return;
    }
    fastPassages.incrementAndGet();
    try {
      passage.run();
    } finally {
      fastPassages.decrementAndGet();
    }
  }

  /** Returns whether the shared FFVB transport is serving any fast passage. */
  public boolean isFast() {
    return fastPassages.get() > 0;
  }
}
