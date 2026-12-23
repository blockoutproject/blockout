package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.config.FfvbLimits;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

/** Fast local time scale for synthetic publication tests outside Spring. */
public final class FfvbBudgetFixture {
  private FfvbBudgetFixture() {}

  public static FfvbRequestBudget budget(Clock clock, MeterRegistry meters) {
    List<String> origins = List.of("https://example.org");
    Duration period = Duration.ofMillis(1);
    AcquisitionProperties properties =
        new AcquisitionProperties(
            origins,
            origins,
            origins,
            Duration.ofSeconds(2),
            1024,
            1,
            4,
            1,
            period,
            Duration.ofSeconds(5),
            null,
            null,
            null,
            List.of(),
            null,
            null,
            null);
    return new FfvbRequestBudget(properties, new FfvbLimits(period, null, null), clock, meters);
  }
}
