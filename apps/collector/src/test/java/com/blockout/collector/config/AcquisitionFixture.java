package com.blockout.collector.config;

import com.blockout.collector.acquisition.ffvb.FfvbRequestBudget;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;

/** Builds real acquisition clients outside Spring for tests that supply their own limits. */
public final class AcquisitionFixture {
  private AcquisitionFixture() {}

  /** One shared FFVB budget per isolated transport. */
  public static FfvbRequestBudget ffvbBudget(
      AcquisitionProperties properties, MeterRegistry meters) {
    return new FfvbRequestBudget(
        properties, new FfvbLimits(Duration.ofMillis(200), null, null), Clock.systemUTC(), meters);
  }

  public static AcquisitionConfiguration acquisitionConfiguration(MeterRegistry meters) {
    return new AcquisitionConfiguration(meters, new SportsUserAgentProperties("blockout", ""));
  }
}
