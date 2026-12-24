package com.blockout.backend.collection.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionExchange.Request;
import com.blockout.backend.collection.application.model.CollectionExchange.ScopeFailure;
import com.blockout.backend.collection.application.port.ProviderAccessStore.Hold;
import com.blockout.backend.collection.application.service.CollectionExchanges;
import com.blockout.backend.collection.application.service.ProviderAccess;
import com.blockout.backend.collection.application.service.ProviderAccess.Outcome;
import com.blockout.backend.collection.application.service.ProviderAccess.Report;
import com.blockout.backend.collection.application.service.ProviderAccess.Status;
import com.blockout.backend.collection.application.service.RegisterCollectorRuntime;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.ExchangePurposeEnum;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import com.blockout.backend.testsupport.PostgresTestDatabase;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
@SpringBootTest(properties = "blockout.collection.access.minimum-spacing.lnv=2s")
@Transactional
@DisplayName("Durable provider restrictions across collector replacements")
class ProviderAccessIntegrationTest {
  private static final CollectionProviderEnum PROVIDER = CollectionProviderEnum.FFVB;
  private static final Instant START = Instant.parse("2026-01-11T13:00:00Z");
  private final UUID collector = UUID.randomUUID();
  private final UUID operator = UUID.randomUUID();

  @MockitoBean private Clock clock;
  @Autowired private JdbcTemplate sql;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private ProviderAccess access;
  @Autowired private CollectionExchanges exchanges;
  @Autowired private RegisterCollectorRuntime runtimes;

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
  @DisplayName("Access starts in review and only an authorized operator can allow a probe")
  void requiresAuthorization() {
    // Given
    Status initial = access.status(PROVIDER);
    UUID unauthorized = UUID.randomUUID();

    // When / Then
    assertThat(initial.hold()).isEqualTo(Hold.REVIEW);
    assertThat(initial.minimumSpacing()).isEqualTo(Duration.ofSeconds(14));
    assertThatThrownBy(() -> access.reserve(PROVIDER, collector))
        .isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(() -> access.rearm(PROVIDER, unauthorized))
        .isInstanceOf(AccessDeniedException.class);
    assertThat(access.rearm(PROVIDER, operator).probe()).isTrue();
  }

  @Test
  @DisplayName("A configured spacing cannot replace missing durable access state")
  void rejectsMissingAccess() {
    // Given
    CollectionProviderEnum missing = CollectionProviderEnum.LNV;

    // When / Then
    assertThatThrownBy(() -> access.reserve(missing, collector))
        .isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(() -> access.rearm(missing, operator))
        .isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName("One provider can start on its own schedule while another remains suspended")
  void isolatesProviders() {
    // Given
    CollectionProviderEnum other = CollectionProviderEnum.LNV;
    sql.update(
        """
        INSERT INTO collection_provider_access(provider, starts, consecutive_failures, hold, probe)
        VALUES ('LNV', 0, 0, 'REVIEW', FALSE)
        """);
    access.rearm(PROVIDER, operator);
    access.rearm(other, operator);
    UUID first = access.reserve(PROVIDER, collector);
    UUID second = access.reserve(other, collector);

    // When
    access.complete(
        PROVIDER, collector, new Report(first, START, Outcome.FAILURE, Hold.REVIEW, null, null));
    access.complete(other, collector, new Report(second, START, Outcome.VALID, null, null, null));
    Instant next = START.plusSeconds(2);
    when(clock.instant()).thenReturn(next);
    UUID followUp = access.reserve(other, collector);
    access.complete(other, collector, new Report(followUp, next, Outcome.VALID, null, null, null));

    // Then
    Status suspended = access.status(PROVIDER);
    assertThat(suspended.hold()).isEqualTo(Hold.REVIEW);
    assertThat(suspended.starts()).isOne();
    assertThat(suspended.consecutiveFailures()).isOne();
    assertThat(suspended.nextStart()).isEqualTo(START.plusSeconds(14));
    Status active = access.status(other);
    assertThat(active.hold()).isNull();
    assertThat(active.starts()).isEqualTo(2);
    assertThat(active.consecutiveFailures()).isZero();
    assertThat(active.nextStart()).isEqualTo(next.plusSeconds(2));
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  @DirtiesContext
  @DisplayName("An independent success and collector replacement preserve a failed scope")
  void retainsScopeUntilVerified() {
    // Given
    access.rearm(PROVIDER, operator);
    UUID page = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    recordExchange(collector, other, START, Outcome.VALID);
    Instant first = START.plusSeconds(14);
    when(clock.instant()).thenReturn(first);
    recordExchange(collector, page, null, Outcome.FAILURE);
    recordExchange(collector, other, first, Outcome.VALID);

    // When
    UUID replacement = UUID.randomUUID();
    runtimes.register(1, replacement);
    Status current = access.status(PROVIDER);

    // Then
    assertThat(current.starts()).isEqualTo(2);
    assertThat(current.consecutiveFailures()).isZero();
    assertThat(current.scopeFailures()).containsExactly(new ScopeFailure(page, 1, first));
    Instant retry = first.plusSeconds(60);
    Instant failedAt = retry.plusSeconds(4);
    when(clock.instant()).thenReturn(retry, failedAt);
    recordExchange(replacement, page, retry, Outcome.FAILURE);
    when(clock.instant()).thenReturn(failedAt.plusSeconds(300));
    recordExchange(replacement, page, null, Outcome.NOT_SENT);
    recordExchange(replacement, page, clock.instant(), Outcome.INCONCLUSIVE);
    assertThat(access.status(PROVIDER).scopeFailures())
        .containsExactly(new ScopeFailure(page, 2, failedAt));
    when(clock.instant()).thenReturn(failedAt.plusSeconds(314));
    recordExchange(replacement, page, clock.instant(), Outcome.VALID);
    assertThat(access.status(PROVIDER).scopeFailures()).isEmpty();
  }

  private void recordExchange(UUID runtime, UUID scope, Instant startedAt, Outcome outcome) {
    TransactionTemplate transactions = new TransactionTemplate(transactionManager);
    UUID reservation = transactions.execute(tx -> access.reserve(PROVIDER, runtime));
    transactions.executeWithoutResult(
        tx ->
            access.complete(
                PROVIDER, runtime, new Report(reservation, startedAt, outcome, null, null, scope)));
  }

  @Test
  @DisplayName("Only actual starts advance spacing and the absolute count")
  void countsEmissions() {
    // Given
    access.rearm(PROVIDER, operator);
    UUID local = access.reserve(PROVIDER, collector);
    access.complete(
        PROVIDER, collector, new Report(local, null, Outcome.NOT_SENT, null, null, null));
    UUID route = access.reserve(PROVIDER, collector);
    access.complete(
        PROVIDER, collector, new Report(route, null, Outcome.FAILURE, null, null, null));
    assertThat(access.status(PROVIDER).starts()).isZero();
    assertThat(access.status(PROVIDER).consecutiveFailures()).isOne();
    UUID transfer = access.reserve(PROVIDER, collector);
    Instant sent = START.plusSeconds(3);
    when(clock.instant()).thenReturn(sent.plusSeconds(1));

    // When
    access.complete(
        PROVIDER, collector, new Report(transfer, sent, Outcome.FAILURE, null, null, null));

    // Then
    Status status = access.status(PROVIDER);
    assertThat(status.starts()).isOne();
    assertThat(status.consecutiveFailures()).isEqualTo(2);
    assertThat(status.nextStart()).isEqualTo(sent.plusSeconds(14));
    assertThatThrownBy(() -> access.reserve(PROVIDER, collector))
        .isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  @DirtiesContext
  @DisplayName(
      "A committed timed refusal survives a lost acknowledgement and collector replacement")
  void respectsTemporaryHold() {
    // Given
    access.rearm(PROVIDER, operator);
    Instant expires = START.plusSeconds(90);
    UUID request = reserveDirectory(collector);
    Report refusal =
        new Report(request, START, Outcome.INCONCLUSIVE, Hold.TEMPORARY, expires, null);
    exchanges.report(collector, PROVIDER, refusal, false, List.of());

    // When
    UUID replacement = UUID.randomUUID();
    runtimes.register(1, replacement);
    when(clock.instant()).thenReturn(expires.minusSeconds(1));
    Status suspended = exchanges.access(replacement, PROVIDER);
    assertThat(suspended.hold()).isEqualTo(Hold.TEMPORARY);
    assertThat(suspended.retryAfter()).isEqualTo(expires);
    assertThat(suspended.starts()).isOne();
    assertThatThrownBy(() -> reserveDirectory(replacement))
        .isInstanceOf(CollectionConflictException.class);

    // Then
    when(clock.instant()).thenReturn(expires);
    assertThat(exchanges.access(replacement, PROVIDER).probe()).isTrue();
    UUID probe = reserveDirectory(replacement);
    assertThatThrownBy(() -> exchanges.report(collector, PROVIDER, refusal, false, List.of()))
        .isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(() -> reserveDirectory(replacement))
        .isInstanceOf(CollectionConflictException.class);
    exchanges.report(
        replacement,
        PROVIDER,
        new Report(probe, expires, Outcome.VALID, null, null, null),
        false,
        List.of());
    Status restored = exchanges.access(replacement, PROVIDER);
    assertThat(restored.hold()).isNull();
    assertThat(restored.probe()).isFalse();
    assertThat(restored.nextStart()).isEqualTo(expires.plusSeconds(14));
    assertThat(restored.starts()).isEqualTo(2);
  }

  private UUID reserveDirectory(UUID incarnation) {
    Request request =
        new Request(
            incarnation,
            PROVIDER,
            ExchangePurposeEnum.DIRECTORY,
            null,
            null,
            null,
            null,
            null,
            null);
    return exchanges.reserve(request).reservationId();
  }

  @Test
  @DisplayName("A backdated probe cannot release another start immediately after replacement")
  void rejectsBackdatedProbe() {
    // Given
    access.rearm(PROVIDER, operator);
    Instant expires = START.plusSeconds(90);
    UUID request = access.reserve(PROVIDER, collector);
    access.complete(
        PROVIDER,
        collector,
        new Report(request, START, Outcome.INCONCLUSIVE, Hold.TEMPORARY, expires, null));
    when(clock.instant()).thenReturn(expires);
    UUID probe = access.reserve(PROVIDER, collector);
    Report stale = new Report(probe, expires.minusSeconds(14), Outcome.VALID, null, null, null);

    // When / Then
    assertThatThrownBy(() -> access.complete(PROVIDER, collector, stale))
        .isInstanceOf(CollectionConflictException.class);
    UUID replacement = UUID.randomUUID();
    runtimes.register(1, replacement);
    assertThatThrownBy(() -> access.reserve(PROVIDER, replacement))
        .isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName("Clearance cannot shorten an explicit lower bound or validate a failed probe")
  void respectsReviewBound() {
    // Given
    access.rearm(PROVIDER, operator);
    Instant expires = START.plusSeconds(50);
    UUID request = access.reserve(PROVIDER, collector);
    access.complete(
        PROVIDER,
        collector,
        new Report(request, START, Outcome.INCONCLUSIVE, Hold.REVIEW, expires, null));

    // When
    Status cleared = access.rearm(PROVIDER, operator);

    // Then
    assertThat(cleared.nextStart()).isEqualTo(expires);
    when(clock.instant()).thenReturn(expires);
    UUID probe = access.reserve(PROVIDER, collector);
    access.complete(
        PROVIDER, collector, new Report(probe, expires, Outcome.FAILURE, null, null, null));
    assertThat(access.status(PROVIDER).probe()).isTrue();
  }

  @Test
  @DisplayName("An indefinite suspension survives restart until explicit review")
  void retainsIndefiniteHold() {
    // Given
    access.rearm(PROVIDER, operator);
    UUID request = access.reserve(PROVIDER, collector);
    access.complete(
        PROVIDER,
        collector,
        new Report(request, START, Outcome.INCONCLUSIVE, Hold.REVIEW, null, null));

    // When
    UUID replacement = UUID.randomUUID();
    runtimes.register(1, replacement);
    when(clock.instant()).thenReturn(START.plusSeconds(3600));

    // Then
    assertThatThrownBy(() -> access.reserve(PROVIDER, replacement))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(access.rearm(PROVIDER, operator).probe()).isTrue();
  }

  @Test
  @DisplayName("An invalid or unrelated report cannot discharge a pending reservation")
  void retainsUnknownExchange() {
    // Given
    access.rearm(PROVIDER, operator);
    UUID reservation = access.reserve(PROVIDER, collector);
    Report missingBound =
        new Report(reservation, START, Outcome.INCONCLUSIVE, Hold.TEMPORARY, null, null);
    Report foreign = new Report(UUID.randomUUID(), START, Outcome.VALID, null, null, null);

    // When / Then
    assertThatThrownBy(() -> access.complete(PROVIDER, collector, missingBound))
        .isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(() -> access.complete(PROVIDER, collector, foreign))
        .isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(() -> access.rearm(PROVIDER, operator))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(access.status(PROVIDER).reserved()).isTrue();
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  @DirtiesContext
  @DisplayName("A simultaneous claimant waits for commit and an unknown send survives replacement")
  void serializesReservations() throws Exception {
    // Given
    access.rearm(PROVIDER, operator);
    TransactionTemplate transactions = new TransactionTemplate(transactionManager);
    CompletableFuture<Integer> contender = new CompletableFuture<>();
    try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
      // When
      Future<UUID> competing =
          transactions.execute(
              tx -> {
                access.reserve(PROVIDER, collector);
                Future<UUID> waiting =
                    executor.submit(
                        () ->
                            transactions.execute(
                                other -> {
                                  // The prior snapshot must not override a concurrently committed
                                  // grant.
                                  assertThat(access.status(PROVIDER).reserved()).isFalse();
                                  contender.complete(
                                      sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                                  return access.reserve(PROVIDER, collector);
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
    assertThatThrownBy(() -> transactions.execute(tx -> access.reserve(PROVIDER, replacement)))
        .isInstanceOf(CollectionConflictException.class);
    Status rearmed = access.rearm(PROVIDER, operator);
    assertThat(rearmed.probe()).isTrue();
    assertThat(rearmed.nextStart()).isEqualTo(START.plusSeconds(14));
  }
}
