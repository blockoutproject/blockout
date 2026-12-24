package com.blockout.backend.collection.application.service;

import com.blockout.backend.generated.ingestion.model.FfvbHoldEnum;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Access as of the latest evaluation. Scraping the gauges neither reads nor authorizes work. */
@Component
@Slf4j
final class FfvbDispatchMetrics implements MeterBinder {
  private volatile double lastSuccess = Double.NaN;
  private volatile double available = Double.NaN;
  private volatile FfvbAccess.Status access;

  @Override
  public void bindTo(MeterRegistry registry) {
    try {
      Gauge.builder(
              "collection.ffvb.evaluation.last.success.time", this, metrics -> metrics.lastSuccess)
          .description("Latest successful FFVB demand evaluation in Unix time")
          .baseUnit("seconds")
          .register(registry);
      Gauge.builder("collection.ffvb.evaluation.available", this, metrics -> metrics.available)
          .description("One for a successful FFVB demand evaluation, zero on failure")
          .register(registry);
      Gauge.builder("collection.ffvb.access.next.start.time", this, FfvbDispatchMetrics::nextStart)
          .description("Earliest permitted FFVB start in Unix time when known")
          .baseUnit("seconds")
          .register(registry);
      for (FfvbHoldEnum reason : FfvbHoldEnum.values()) {
        Gauge.builder("collection.ffvb.access.hold", this, metrics -> metrics.held(reason))
            .description("One when FFVB access is suspended for this reason")
            .tag("reason", reason.getValue())
            .register(registry);
      }
    } catch (RuntimeException failure) {
      log.atWarn()
          .addKeyValue("operation", "ffvb_dispatch_metrics")
          .addKeyValue("outcome", "unavailable")
          .addKeyValue("error.type", failure.getClass().getName())
          .log("FFVB dispatch metrics are unavailable");
    }
  }

  void evaluated(ReadFfvbDemand.Evaluation evaluation) {
    access = evaluation.access();
    lastSuccess = evaluation.evaluatedAt().getEpochSecond();
    available = 1;
  }

  void unavailable() {
    access = null;
    available = 0;
  }

  private double held(FfvbHoldEnum reason) {
    FfvbAccess.Status status = access;
    if (status == null) {
      return Double.NaN;
    }
    return status.hold() == reason ? 1 : 0;
  }

  private double nextStart() {
    FfvbAccess.Status status = access;
    if (status == null || status.reserved()) {
      return Double.NaN;
    }
    Instant start = status.nextStart();
    if (status.hold() != null) {
      if (status.hold() != FfvbHoldEnum.RATE_LIMITED || status.retryAfter() == null) {
        return Double.NaN;
      }
      if (start == null || start.isBefore(status.retryAfter())) {
        start = status.retryAfter();
      }
    }
    return start == null ? lastSuccess : Math.max(lastSuccess, start.getEpochSecond());
  }
}
