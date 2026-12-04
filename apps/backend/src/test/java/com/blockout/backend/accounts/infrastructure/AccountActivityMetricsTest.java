package com.blockout.backend.accounts.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

@DisplayName("Daily account activity instrumentation")
class AccountActivityMetricsTest {
  private static final String DAILY_ACTIVITY = "accounts.activity.daily.unique";
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-07-14T22:00:00Z"), ZoneOffset.UTC);
  private static final LocalDate OBSERVED_ON = LocalDate.of(2026, 7, 15);
  private static final UUID ACCOUNT_ID = UUID.fromString("00000000-0000-4000-8000-000000000169");

  @Test
  @DisplayName("Exposes an unavailable count distinctly from a real zero")
  void reportsUnavailableCount() {
    // Given
    AccountDailyPresenceRepository presences = mock(AccountDailyPresenceRepository.class);
    when(presences.countByObservedOn(OBSERVED_ON))
        .thenThrow(new DataAccessResourceFailureException("Synthetic private connection details"));
    AccountActivityMetrics activity =
        new AccountActivityMetrics(
            presences,
            mock(PlatformTransactionManager.class),
            CLOCK,
            new AccountActivityProperties(true));

    SimpleMeterRegistry meters = new SimpleMeterRegistry();

    // When
    activity.bindTo(meters);
    double count = meters.get(DAILY_ACTIVITY).gauge().value();

    // Then
    assertThat(count).isNaN();
  }

  @Test
  @DisplayName("Rolls back a failed observation without failing the account response")
  void absorbsFailedObservation() {
    // Given
    AccountDailyPresenceRepository presences = mock(AccountDailyPresenceRepository.class);
    doThrow(new DataAccessResourceFailureException("Synthetic private connection details"))
        .when(presences)
        .record(OBSERVED_ON, ACCOUNT_ID);
    PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    TransactionStatus write = mock(TransactionStatus.class);
    when(transactions.getTransaction(any(TransactionDefinition.class))).thenReturn(write);
    AccountActivityMetrics activity =
        new AccountActivityMetrics(
            presences, transactions, CLOCK, new AccountActivityProperties(true));

    // When / Then
    assertThatCode(() -> activity.record(ACCOUNT_ID)).doesNotThrowAnyException();
    verify(transactions).rollback(write);
  }

  @Test
  @DisplayName("Opt-out skips new observations and publishing while keeping expiration")
  void keepsExpirationWhenDisabled() {
    // Given
    AccountDailyPresenceRepository presences = mock(AccountDailyPresenceRepository.class);
    PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    when(transactions.getTransaction(any(TransactionDefinition.class)))
        .thenReturn(mock(TransactionStatus.class));
    AccountActivityMetrics activity =
        new AccountActivityMetrics(
            presences, transactions, CLOCK, new AccountActivityProperties(false));

    SimpleMeterRegistry meters = new SimpleMeterRegistry();

    // When
    activity.record(ACCOUNT_ID);
    activity.bindTo(meters);

    // Then
    assertThat(meters.find(DAILY_ACTIVITY).meter()).isNull();
    verifyNoInteractions(presences, transactions);

    // When / Then
    activity.purgeExpired();
    verify(presences).deleteBefore(OBSERVED_ON);
  }
}
