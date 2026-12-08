package com.blockout.backend.accounts.infrastructure;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** Counts accounts seen through successful current-account requests on the current Paris day. */
@Component
@EnableConfigurationProperties(AccountActivityProperties.class)
@Slf4j
public class AccountActivityMetrics implements MeterBinder {
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private final AccountDailyPresenceRepository presences;
  private final TransactionTemplate writes;
  private final Clock clock;
  private final AccountActivityProperties properties;

  /** Uses the existing application datasource with an independent, short write transaction. */
  AccountActivityMetrics(
      AccountDailyPresenceRepository presences,
      PlatformTransactionManager transactions,
      Clock clock,
      AccountActivityProperties properties) {
    this.presences = presences;
    this.writes = new TransactionTemplate(transactions);
    this.writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.writes.setTimeout(2);
    this.clock = clock;
    this.properties = properties;
  }

  /**
   * Records a mapped current-account response once even with concurrent requests or replicas.
   * Measurement failures leave the already resolved response usable.
   *
   * @param accountId existing local account identity, used only inside the database
   */
  public void record(UUID accountId) {
    if (!properties.enabled()) {
      return;
    }
    LocalDate observedOn = today();
    try {
      writes.executeWithoutResult(status -> presences.record(observedOn, accountId));
    } catch (DataAccessException | TransactionException failure) {
      reportFailure("record", failure);
    }
  }

  /** Removes identities from earlier Paris days even after account activity is disabled. */
  @Scheduled(cron = "0 5 * * * *", zone = "UTC")
  public void purgeExpired() {
    LocalDate cutoff = today();
    try {
      writes.executeWithoutResult(status -> presences.deleteBefore(cutoff));
    } catch (DataAccessException | TransactionException failure) {
      reportFailure("purge", failure);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void bindTo(MeterRegistry registry) {
    if (!properties.enabled()) {
      return;
    }
    Gauge.builder("accounts.activity.daily.unique", this, AccountActivityMetrics::countToday)
        .description("Distinct accounts seen through current-account requests today in Paris")
        .register(registry);
  }

  private double countToday() {
    try {
      return presences.countByObservedOn(today());
    } catch (DataAccessException | TransactionException failure) {
      reportFailure("count", failure);
      return Double.NaN;
    }
  }

  private LocalDate today() {
    return LocalDate.ofInstant(clock.instant(), PARIS);
  }

  /**
   * Driver diagnostics can contain bound identifiers. Only the failure type leaves this boundary.
   */
  private static void reportFailure(String stage, RuntimeException failure) {
    log.atWarn()
        .addKeyValue("operation", "account_activity")
        .addKeyValue("stage", stage)
        .addKeyValue("outcome", "failed")
        .addKeyValue("reason", failure.getClass().getSimpleName())
        .log("Account activity measurement failed");
  }
}
