package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.generated.ingestion.model.CollectionFamilyEnum;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/** Publishes historical complete-success evidence from the durable collection controls. */
@Component
@RequiredArgsConstructor
@Slf4j
class CollectionFreshnessMetrics implements MeterBinder {
  private final CollectionControlRepository controls;

  @Override
  public void bindTo(MeterRegistry registry) {
    for (CollectionFamilyEnum family : CollectionFamilyEnum.values()) {
      Gauge.builder("collection.last.complete.success.time", this, metrics -> metrics.read(family))
          .description("Latest complete success across all controls in the family, in Unix time")
          .baseUnit("seconds")
          .tag("family", family.getValue())
          .register(registry);
    }
  }

  private double read(CollectionFamilyEnum family) {
    try {
      return controls
          .latestCompleteSuccess(family)
          .map(Instant::getEpochSecond)
          .map(Long::doubleValue)
          .orElse(Double.NaN);
    } catch (DataAccessException | TransactionException failure) {
      log.atWarn()
          .addKeyValue("operation", "collection_freshness")
          .addKeyValue("scope", family.getValue())
          .addKeyValue("outcome", "failed")
          .addKeyValue("reason", failure.getClass().getSimpleName())
          .log("Collection freshness read failed");
      return Double.NaN;
    }
  }
}
