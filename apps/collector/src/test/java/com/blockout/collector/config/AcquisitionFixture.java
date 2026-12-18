package com.blockout.collector.config;

import io.micrometer.core.instrument.MeterRegistry;

/** Builds real acquisition clients outside Spring for tests that supply their own limits. */
public final class AcquisitionFixture {
  private AcquisitionFixture() {}

  public static AcquisitionConfiguration acquisitionConfiguration(MeterRegistry meters) {
    return new AcquisitionConfiguration(
        meters, new SportsUserAgentProperties("collector-test", ""));
  }
}
