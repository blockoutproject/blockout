package com.blockout.collector.acquisition.ffvb;

import java.util.concurrent.atomic.AtomicInteger;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Shares FFVB peak activity across admitted seasonal passages in the collector instance. */
@RequiredArgsConstructor
public final class FfvbPassageActivity {
  /** Maximum concurrent publications and HTTP connections used for FFVB. */
  public static final int MAX_CONCURRENT_READS = 4;

  public static final int BURST_READS = 3;

  @Getter private final int readerLimit;

  public FfvbPassageActivity() {
    this(MAX_CONCURRENT_READS);
  }

  private final AtomicInteger fastPassages = new AtomicInteger();

  /** Each admitted fast passage holds one share until its own closure attempt ends. */
  public void beginFastPassage() {
    fastPassages.incrementAndGet();
  }

  public void endFastPassage() {
    fastPassages.decrementAndGet();
  }

  /** Returns whether the shared FFVB transport is serving any fast passage. */
  public boolean isFast() {
    return fastPassages.get() > 0;
  }
}
