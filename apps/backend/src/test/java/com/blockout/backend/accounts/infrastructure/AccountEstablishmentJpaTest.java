package com.blockout.backend.accounts.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.backend.accounts.application.AccountAccess;
import com.blockout.backend.accounts.application.AccountStore;
import com.blockout.backend.accounts.application.exception.AccountCreationConflictException;
import com.blockout.backend.accounts.application.exception.AccountUnavailableException;
import com.blockout.backend.accounts.domain.Account;
import com.blockout.backend.shared.image.ImageObjects;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import com.blockout.backend.testsupport.PostgresTestDatabase;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.validation.ConstraintViolationException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Real account adapters, Hibernate and migrated PostgreSQL in a JPA slice. Test-managed
 * transactions are disabled so explicit caller transactions expose commit, rollback and lock
 * ownership; provider, web and scheduler components are absent.
 */
@DataJpaTest(showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({
  PostgresTestConfiguration.class,
  JpaAccountStore.class,
  AccountPersistenceMapperImpl.class,
  AccountAccess.class
})
@DisplayName("Account establishment persistence")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AccountEstablishmentJpaTest {
  private static final String ISSUER = "https://identity.example.invalid/";
  private static final String DAILY_ACTIVITY = "accounts.activity.daily.unique";
  @Autowired private JdbcTemplate sql;
  @Autowired private AccountStore accounts;
  @Autowired private AccountDailyPresenceRepository presences;
  @MockitoBean private ImageObjects images;
  @Autowired private AccountAccess access;
  @Autowired private PlatformTransactionManager transactions;
  private TransactionTemplate transaction;

  /** Clears only this suite's disposable accounts and uses ordinary caller-owned transactions. */
  @BeforeEach
  void prepareAccounts() {
    sql.update("DELETE FROM account");
    transaction = new TransactionTemplate(transactions);
  }

  @Test
  @DisplayName("Counts concurrent observations of one account only once")
  void countsDistinctAccounts() throws Exception {
    // Given
    Account first =
        transaction.execute(
            state -> accounts.create(ISSUER, "auth0|one", "Player_144", "one@example.invalid"));
    Account second =
        transaction.execute(
            state -> accounts.create(ISSUER, "auth0|two", "Player_145", "two@example.invalid"));
    AccountActivityMetrics activity = activityAt("2026-07-14T22:00:00Z");
    CyclicBarrier ready = new CyclicBarrier(2);
    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    activity.bindTo(meters);

    // When
    try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
      Future<?> firstObservation =
          workers.submit(
              () -> {
                ready.await(10, TimeUnit.SECONDS);
                activity.record(first.id());
                return null;
              });
      ready.await(10, TimeUnit.SECONDS);
      activity.record(first.id());
      firstObservation.get(10, TimeUnit.SECONDS);
      activity.record(second.id());
    }

    // Then
    assertThat(meters.get(DAILY_ACTIVITY).gauge().value()).isEqualTo(2);
  }

  @Test
  @DisplayName("Uses the Paris day for the gauge and the private retention cutoff")
  void changesAtParisMidnight() {
    // Given
    Account account =
        transaction.execute(
            state -> accounts.create(ISSUER, "auth0|one", "Player_144", "one@example.invalid"));
    AccountActivityMetrics beforeMidnight = activityAt("2026-07-14T21:59:59Z");
    AccountActivityMetrics atMidnight = activityAt("2026-07-14T22:00:00Z");
    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    beforeMidnight.record(account.id());
    atMidnight.bindTo(meters);

    // When
    double countAtMidnight = meters.get(DAILY_ACTIVITY).gauge().value();
    atMidnight.record(account.id());
    atMidnight.purgeExpired();

    // Then
    assertThat(countAtMidnight).isZero();
    assertThat(meters.get(DAILY_ACTIVITY).gauge().value()).isEqualTo(1);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM account_daily_presence", Long.class))
        .isEqualTo(1L);
  }

  @Test
  @DisplayName("Erasing an account removes its current-day presence")
  void removesPresenceOnErasure() {
    // Given
    Account account =
        transaction.execute(
            state -> accounts.create(ISSUER, "auth0|one", "Player_144", "one@example.invalid"));
    AccountActivityMetrics activity = activityAt("2026-07-14T22:00:00Z");
    activity.record(account.id());

    // When
    transaction.executeWithoutResult(state -> accounts.erase(account.id()));

    // Then
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM account_daily_presence", Long.class))
        .isZero();
  }

  /** Keeps boundary times independent of the test host timezone. */
  private AccountActivityMetrics activityAt(String instant) {
    return new AccountActivityMetrics(
        presences,
        transactions,
        Clock.fixed(Instant.parse(instant), ZoneOffset.UTC),
        new AccountActivityProperties(true));
  }

  @ParameterizedTest
  @CsvSource({
    "auth0|one, Player_145, uk_account_principal",
    "auth0|two, pLAYER_144, uk_account_username"
  })
  @DisplayName("Allows only one competing creation for a principal or case-insensitive username")
  void settlesConcurrentCreation(String otherSubject, String otherUsername, String constraint)
      throws Exception {
    // Given
    CyclicBarrier ready = new CyclicBarrier(2);

    // When
    try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
      Future<Account> first =
          workers.submit(
              () -> {
                ready.await(10, TimeUnit.SECONDS);
                return transaction.execute(
                    state ->
                        accounts.create(
                            ISSUER, "auth0|one", "Player_144", "shared@example.invalid"));
              });
      Future<Account> second =
          workers.submit(
              () -> {
                ready.await(10, TimeUnit.SECONDS);
                return transaction.execute(
                    state ->
                        accounts.create(
                            ISSUER, otherSubject, otherUsername, "shared@example.invalid"));
              });
      List<Object> outcomes = List.of(outcome(first), outcome(second));

      // Then
      assertThat(outcomes.stream().filter(Account.class::isInstance)).hasSize(1);
      List<Object> failures = outcomes.stream().filter(Throwable.class::isInstance).toList();
      Class<? extends RuntimeException> expectedFailure =
          constraint.equals("uk_account_principal")
              ? AccountCreationConflictException.class
              : AccountUnavailableException.class;
      assertThat(failures).singleElement().isInstanceOf(expectedFailure);
      assertThat((Throwable) failures.getFirst()).hasStackTraceContaining(constraint);
      assertThat(sql.queryForObject("SELECT COUNT(*) FROM account", Long.class)).isEqualTo(1L);
    }
  }

  @Test
  @DisplayName("Keeps exact principals distinct even when they share an email")
  void separatesPrincipalsSharingEmail() {
    // Given
    Account first =
        transaction.execute(
            state -> accounts.create(ISSUER, "auth0|one", "Player_144", "shared@example.invalid"));
    Account second =
        transaction.execute(
            state -> accounts.create(ISSUER, "auth0|One", "Player_145", "shared@example.invalid"));
    Account otherIssuer =
        transaction.execute(
            state ->
                accounts.create(
                    "https://other.example.invalid/",
                    "auth0|one",
                    "Player_146",
                    "SHARED@example.invalid"));

    // When
    Optional<UUID> current = access.currentId(ISSUER, "auth0|one");

    // Then
    assertThat(current).contains(first.id());
    assertThat(access.currentId(ISSUER, "auth0|One")).contains(second.id());
    assertThat(access.currentId("https://other.example.invalid/", "auth0|one"))
        .contains(otherIssuer.id());
    assertThat(List.of(first.id(), second.id(), otherIssuer.id())).doesNotHaveDuplicates();
    assertThat(accounts.findById(first.id())).contains(first);
  }

  @Test
  @DisplayName("Leaves an unknown principal absent on an ordinary read")
  void readsWithoutCreating() {
    // Given
    String unknown = "auth0|unknown";

    // When
    Optional<UUID> result = access.currentId(ISSUER, unknown);

    // Then
    assertThat(result).isEmpty();
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM account", Long.class)).isZero();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "not-an-email"})
  @DisplayName("Rejects an unusable initial provider email through native validation")
  void rejectsUnusableInitialEmail(String email) {
    // Given
    String subject = "auth0|unusable-email";

    // When / Then
    assertThatThrownBy(
            () ->
                transaction.execute(state -> accounts.create(ISSUER, subject, "Player_144", email)))
        .isInstanceOf(ConstraintViolationException.class);
    assertThat(accounts.findByPrincipal(ISSUER, subject)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"ab", "a b", "équipe", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
  @DisplayName("Rejects usernames outside the shared ASCII and length rules")
  void rejectsInvalidUsername(String username) {
    // Given
    String subject = "auth0|invalid-name";

    // When / Then
    assertThatThrownBy(
            () ->
                transaction.execute(
                    state -> accounts.create(ISSUER, subject, username, "player@example.invalid")))
        .isInstanceOf(ConstraintViolationException.class);
    assertThat(accounts.findByPrincipal(ISSUER, subject)).isEmpty();
  }

  @Test
  @DisplayName("Trims outer username whitespace before validating and persisting it")
  void normalizesUsername() {
    // Given
    String username = " \t Player_144.- \n";

    // When
    Account created =
        transaction.execute(
            state -> accounts.create(ISSUER, "auth0|one", username, "player@example.invalid"));

    // Then
    assertThat(created.username()).isEqualTo("Player_144.-");
    assertThat(accounts.findById(created.id()).orElseThrow().username()).isEqualTo("Player_144.-");
  }

  @Test
  @DisplayName("Preserves known email when the provider is unavailable")
  void preservesKnownEvidence() {
    // Given
    Account original =
        transaction.execute(
            state -> accounts.create(ISSUER, "auth0|one", "Chosen_name", "known@example.invalid"));

    // When
    Optional<Account> result =
        transaction.execute(state -> accounts.synchronize(original.id(), null));

    // Then
    assertThat(result).contains(original);
    assertThat(accounts.findById(original.id())).contains(original);
  }

  @Test
  @DisplayName("Synchronizes available provider evidence without replacing the chosen username")
  void synchronizesAvailableEvidence() {
    // Given
    Account original =
        transaction.execute(
            state -> accounts.create(ISSUER, "auth0|one", "Chosen_name", "old@example.invalid"));

    // When
    transaction.executeWithoutResult(
        state -> accounts.synchronize(original.id(), "current@example.invalid"));

    // Then
    Account updated = accounts.findById(original.id()).orElseThrow();
    assertThat(updated.email()).isEqualTo("current@example.invalid");
    assertThat(updated.username()).isEqualTo("Chosen_name");
    assertThat(updated.id()).isEqualTo(original.id());
  }

  @Test
  @DisplayName("Rolls back provider synchronization with the enclosing business transaction")
  void rollsBackSynchronization() {
    // Given
    Account original =
        transaction.execute(
            state -> accounts.create(ISSUER, "auth0|one", "Chosen_name", "known@example.invalid"));

    // When
    transaction.executeWithoutResult(
        state -> {
          accounts.synchronize(original.id(), "new@example.invalid");
          state.setRollbackOnly();
        });

    // Then
    assertThat(accounts.findById(original.id())).contains(original);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("Never redirects delayed synchronization after original-account deletion")
  void doesNotSynchronizeReplacement(boolean recreate) throws Exception {
    // Given
    Account original =
        transaction.execute(
            state ->
                accounts.create(ISSUER, "auth0|one", "Player_144", "original@example.invalid"));
    CompletableFuture<Integer> synchronizingPid = new CompletableFuture<>();

    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      // When
      Future<Optional<Account>> pending =
          transaction.execute(
              state -> {
                assertThat(access.lock(original.id())).isTrue();
                Future<Optional<Account>> synchronization =
                    worker.submit(
                        () ->
                            transaction.execute(
                                sync -> {
                                  synchronizingPid.complete(
                                      sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                                  return accounts.synchronize(
                                      original.id(), "late@example.invalid");
                                }));
                PostgresTestDatabase.awaitBlocked(sql, synchronizingPid);
                sql.update("DELETE FROM account WHERE id = ?", original.id());
                if (recreate) {
                  accounts.create(
                      ISSUER, "auth0|one", "Replacement", "replacement@example.invalid");
                }
                return synchronization;
              });
      Optional<Account> result = pending.get(15, TimeUnit.SECONDS);

      // Then
      assertThat(result).isEmpty();
      assertThat(accounts.findById(original.id())).isEmpty();
      Optional<Account> current = accounts.findByPrincipal(ISSUER, "auth0|one");
      if (recreate) {
        Account replacement = current.orElseThrow();
        assertThat(replacement.id()).isNotEqualTo(original.id());
        assertThat(replacement.email()).isEqualTo("replacement@example.invalid");
        assertThat(replacement.username()).isEqualTo("Replacement");
      } else {
        assertThat(current).isEmpty();
      }
    }
  }

  @Test
  @DisplayName("Refuses account locking without an enclosing business transaction")
  void requiresCallerTransaction() {
    // Given
    UUID original = UUID.fromString("00000000-0000-4000-8000-000000000144");

    // When / Then
    assertThatThrownBy(() -> access.lock(original))
        .isInstanceOf(IllegalTransactionStateException.class);
  }

  @Test
  @DisplayName("Reports an absent original account to the caller holding the business transaction")
  void refusesAbsentOriginal() {
    // Given
    UUID original = UUID.fromString("00000000-0000-4000-8000-000000000144");

    // When
    Boolean present = transaction.execute(state -> access.lock(original));

    // Then
    assertThat(present).isFalse();
  }

  @Test
  @DisplayName("Rolls back the photo reference and media type together")
  void rollsBackPhotoReference() {
    // Given
    Account original =
        transaction.execute(
            state -> accounts.create(ISSUER, "auth0|one", "Player_144", "player@example.invalid"));
    String originalKey = "images/00000000-0000-4000-8000-000000000001";
    sql.update(
        "UPDATE account SET photo_key = ?, photo_media_type = 'image/png' WHERE id = ?",
        originalKey,
        original.id());

    // When
    transaction.executeWithoutResult(
        state -> {
          access.lock(original.id());
          sql.update(
              "UPDATE account SET photo_key = ?, photo_media_type = 'image/jpeg' WHERE id = ?",
              "images/00000000-0000-4000-8000-000000000002",
              original.id());
          state.setRollbackOnly();
        });

    // Then
    assertThat(
            sql.queryForObject(
                "SELECT photo_key FROM account WHERE id = ?", String.class, original.id()))
        .isEqualTo(originalKey);
    assertThat(
            sql.queryForObject(
                "SELECT photo_media_type FROM account WHERE id = ?", String.class, original.id()))
        .isEqualTo("image/png");
  }

  @ParameterizedTest
  @CsvSource({
    ", image/png",
    "images/00000000-0000-4000-8000-000000000001, image/gif",
    "images/00000000-0000-4000-8000-000000000001,"
  })
  @DisplayName("Rejects incomplete or unsupported photo metadata")
  void rejectsInvalidPhotoReference(String key, String mediaType) {
    // Given
    Account original =
        transaction.execute(
            state -> accounts.create(ISSUER, "auth0|one", "Player_144", "player@example.invalid"));

    // When / Then
    assertThatThrownBy(
            () ->
                sql.update(
                    "UPDATE account SET photo_key = ?, photo_media_type = ? WHERE id = ?",
                    key,
                    mediaType,
                    original.id()))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasStackTraceContaining("ck_account_photo");
    assertThat(
            sql.queryForObject(
                "SELECT photo_key FROM account WHERE id = ?", String.class, original.id()))
        .isNull();
  }

  @Test
  @DisplayName("Rejects a missing initial email without persisting a partial account")
  void rejectsMissingInitialEmail() {
    // Given
    UUID id = UUID.fromString("00000000-0000-4000-8000-000000000144");

    // When / Then
    assertThatThrownBy(
            () ->
                sql.update(
                    "INSERT INTO account(id, issuer, subject, username) VALUES (?, ?, ?, ?)",
                    id,
                    "https://identity.example.invalid/",
                    "auth0|missing-email",
                    "Player_144"))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM account WHERE id = ?", Long.class, id))
        .isZero();
  }

  /**
   * Returns a completed creation or its actual transaction failure for concurrency assertions.
   *
   * @param work submitted account creation
   * @return committed account or failure
   * @throws Exception if the bounded worker does not complete
   */
  private static Object outcome(Future<Account> work) throws Exception {
    try {
      return work.get(15, TimeUnit.SECONDS);
    } catch (ExecutionException failure) {
      return failure.getCause();
    }
  }
}
