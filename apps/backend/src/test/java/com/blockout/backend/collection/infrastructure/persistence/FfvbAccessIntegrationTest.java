package com.blockout.backend.collection.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.service.CollectorRuntimeAccess;
import com.blockout.backend.collection.application.service.FfvbAccess;
import com.blockout.backend.collection.application.service.RegisterCollectorRuntime;
import com.blockout.backend.generated.ingestion.model.FfvbHoldEnum;
import com.blockout.backend.generated.ingestion.model.FfvbOutcomeEnum;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import com.blockout.backend.testsupport.PostgresTestDatabase;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Import(PostgresTestConfiguration.class)
@SpringBootTest
@Transactional
@DisplayName("Durable FFVB access across collectors")
class FfvbAccessIntegrationTest {
  private static final Instant START = Instant.parse("2026-01-11T13:00:00Z");
  private final UUID collector = UUID.randomUUID();
  private final UUID operator = UUID.randomUUID();

  @MockitoBean private Clock clock;
  @Autowired private JdbcTemplate sql;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private FfvbAccess access;
  @Autowired private RegisterCollectorRuntime runtimes;
  @Autowired private CollectorRuntimeAccess runtime;

  @BeforeEach
  void prepareAccess() {
    when(clock.instant()).thenReturn(START);
    runtimes.register(0, collector);
    sql.update(
        """
        INSERT INTO account(id, issuer, subject, username, email)
        VALUES (?, 'fixture', 'operator', 'Operator', 'operator@example.invalid')
        """,
        operator);
    sql.update(
        "INSERT INTO account_permission(account_id, permission) VALUES (?, ?)",
        operator,
        Permission.MANAGE_COLLECTION.getValue());
  }

  @Test
  @DisplayName("No access history requires explicit authorization")
  void startsSuspended() {
    // Given
    assertThat(access.status().hold()).isEqualTo(FfvbHoldEnum.REVIEW);
    UUID unauthorized = UUID.randomUUID();

    // When / Then
    assertThatThrownBy(() -> access.rearm(unauthorized)).isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> access.reserve(collector, null))
        .isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName("A refusal before sending preserves validation and the fifth turn")
  void countsOnlyPhysicalStarts() {
    // Given
    access.rearm(operator);
    for (int i = 0; i < 4; i++) {
      send(14 * i, FfvbOutcomeEnum.VALID, null);
    }
    when(clock.instant()).thenReturn(START.plusSeconds(56));
    UUID validation = UUID.randomUUID();
    UUID reservation = access.reserve(collector, validation);

    // When
    UUID retained =
        access.complete(collector, reservation, FfvbOutcomeEnum.LOCAL_REFUSAL, null, null);

    // Then
    assertThat(retained).isEqualTo(validation);
    assertThat(access.status().startsUntilBackground()).isOne();
    send(56, FfvbOutcomeEnum.TRANSPORT_FAILURE, null);
    assertThat(access.status().startsUntilBackground()).isEqualTo(5);
    assertThat(access.status().nextStart()).isEqualTo(START.plusSeconds(70));
    assertThatThrownBy(() -> access.reserve(collector, null))
        .isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName("Timed refusal survives a runtime change and resumes with one due probe")
  void honorsTimedRefusal() {
    // Given
    access.rearm(operator);
    Instant expires = START.plusSeconds(90);
    send(0, FfvbOutcomeEnum.RATE_LIMITED, expires);
    UUID replacement = UUID.randomUUID();
    runtimes.register(1, replacement);
    when(clock.instant()).thenReturn(expires.minusSeconds(1));
    assertThatThrownBy(() -> access.reserve(replacement, null))
        .isInstanceOf(CollectionConflictException.class);

    // When
    when(clock.instant()).thenReturn(expires);
    assertThat(access.status().probe()).isTrue();
    UUID probe = access.reserve(replacement, null);
    access.complete(replacement, probe, FfvbOutcomeEnum.VALID, expires, null);

    // Then
    assertThat(access.status().probe()).isFalse();
    assertThat(access.status().hold()).isNull();
    assertThat(access.status().nextStart()).isEqualTo(expires.plusSeconds(14));
  }

  @ParameterizedTest
  @EnumSource(
      value = FfvbOutcomeEnum.class,
      names = {"RATE_LIMITED", "ACCESS_DENIED", "UNAVAILABLE"})
  @DisplayName("An indefinite hold never expires with time")
  void requiresExplicitRecovery(FfvbOutcomeEnum outcome) {
    // Given
    access.rearm(operator);
    send(0, outcome, null);
    when(clock.instant()).thenReturn(START.plusSeconds(3600));

    // When / Then
    assertThatThrownBy(() -> access.reserve(collector, null))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(access.rearm(operator).probe()).isTrue();
  }

  @Test
  @DisplayName("Operator clearance preserves a 503 delay until a valid probe restores access")
  void preservesRetryBound() {
    // Given
    access.rearm(operator);
    Instant expires = START.plusSeconds(50);
    send(0, FfvbOutcomeEnum.UNAVAILABLE, expires);

    // When
    FfvbAccess.Status cleared = access.rearm(operator);

    // Then
    assertThat(cleared.nextStart()).isEqualTo(expires);
    when(clock.instant()).thenReturn(expires.minusSeconds(1));
    assertThatThrownBy(() -> access.reserve(collector, null))
        .isInstanceOf(CollectionConflictException.class);
    send(50, FfvbOutcomeEnum.INVALID_CONTENT, null);
    assertThat(access.status().probe()).isTrue();
    send(64, FfvbOutcomeEnum.ACCESS_DENIED, null);
    assertThat(access.status().hold()).isEqualTo(FfvbHoldEnum.ACCESS_DENIED);
  }

  @Test
  @DisplayName("Three transport faults suspend unrelated FFVB work even before sending")
  void suspendsAfterConsecutiveFaults() {
    // Given
    access.rearm(operator);
    send(0, FfvbOutcomeEnum.VALID, null);
    send(14, FfvbOutcomeEnum.TRANSPORT_FAILURE, null);
    when(clock.instant()).thenReturn(START.plusSeconds(28));

    // When
    access.complete(
        collector, access.reserve(collector, null), FfvbOutcomeEnum.ROUTE_FAILURE, null, null);
    access.complete(
        collector, access.reserve(collector, null), FfvbOutcomeEnum.TRANSPORT_FAILURE, null, null);

    // Then
    assertThat(access.status().hold()).isEqualTo(FfvbHoldEnum.TRANSPORT_FAILURES);
    assertThat(access.status().startsUntilBackground()).isEqualTo(3);
  }

  @Test
  @DisplayName("Rejects an invalid report without releasing the reservation")
  void preservesUncertainSend() {
    // Given
    access.rearm(operator);
    UUID reservation = access.reserve(collector, null);
    UUID unrelated = UUID.randomUUID();

    // When / Then
    assertThatThrownBy(
            () -> access.complete(collector, reservation, FfvbOutcomeEnum.VALID, null, null))
        .isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(
            () -> access.complete(collector, unrelated, FfvbOutcomeEnum.VALID, START, null))
        .isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(() -> access.rearm(operator))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(access.status().reserved()).isTrue();
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  @DirtiesContext
  @DisplayName("A competing grant waits for commit and an uncertain send survives replacement")
  void fencesCompetingGrants() throws Exception {
    // Given
    access.rearm(operator);
    TransactionTemplate transactions = new TransactionTemplate(transactionManager);
    CompletableFuture<Integer> contender = new CompletableFuture<>();
    try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
      // When
      Future<UUID> competing =
          transactions.execute(
              tx -> {
                runtime.requireCurrent(collector);
                access.reserve(collector, null);
                Future<UUID> waiting =
                    executor.submit(
                        () ->
                            transactions.execute(
                                other -> {
                                  runtime.requireCurrent(collector);
                                  contender.complete(
                                      sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                                  return access.reserve(collector, null);
                                }));
                PostgresTestDatabase.awaitBlocked(sql, contender);
                return waiting;
              });

      // Then
      assertThatThrownBy(() -> competing.get(10, TimeUnit.SECONDS))
          .hasCauseInstanceOf(CollectionConflictException.class);
    }
    UUID replacement = UUID.randomUUID();
    runtimes.register(1, replacement);
    assertThatThrownBy(() -> transactions.execute(tx -> access.reserve(replacement, null)))
        .isInstanceOf(CollectionConflictException.class);
    FfvbAccess.Status rearmed = access.rearm(operator);
    assertThat(rearmed.probe()).isTrue();
    assertThat(rearmed.nextStart()).isEqualTo(START.plusSeconds(14));
  }

  private void send(int seconds, FfvbOutcomeEnum outcome, Instant retryAfter) {
    Instant start = START.plusSeconds(seconds);
    when(clock.instant()).thenReturn(start);
    access.complete(collector, access.reserve(collector, null), outcome, start, retryAfter);
  }
}
