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
    return budget(clock, meters, Duration.ofMillis(1), Duration.ofSeconds(5));
  }

  static FfvbRequestBudget budget(
      Clock clock, MeterRegistry meters, Duration ordinary, Duration timeout) {
    List<String> origins = List.of("https://example.org");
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
            ordinary,
            timeout,
            null,
            null,
            null,
            List.of(),
            null,
            null,
            null);
    return new FfvbRequestBudget(
        properties, new FfvbLimits(Duration.ofMillis(1), null, null), clock, meters);
  }
}
