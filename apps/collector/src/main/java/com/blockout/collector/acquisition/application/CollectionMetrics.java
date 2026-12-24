package com.blockout.collector.acquisition.application;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * A registry failure must preserve the original collection result, including a provider refusal.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
@Slf4j
public final class CollectionMetrics {
  /** Limit the callback to recording a measurement. Keep collection decisions outside it. */
  public static void record(Runnable measurement) {
    try {
      measurement.run();
    } catch (RuntimeException failure) {
      log.atWarn()
          .addKeyValue("operation", "collection_metrics")
          .addKeyValue("outcome", "unavailable")
          .addKeyValue("error.type", failure.getClass().getName())
          .log("Collection measurement unavailable");
    }
  }
}
