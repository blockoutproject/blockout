package com.blockout.collector.acquisition.ffvb;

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

  private int fastPassages;

  /** Each admitted fast passage holds one share until its own closure attempt ends. */
  public synchronized void beginFastPassage() {
    if (++fastPassages == 1) {
      notifyAll();
    }
  }

  public synchronized void endFastPassage() {
    if (--fastPassages == 0) {
      notifyAll();
    }
  }

  /** Returns whether the shared FFVB transport is serving any fast passage. */
  public synchronized boolean isFast() {
    return fastPassages > 0;
  }
}
