package com.blockout.backend.contributions.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.backend.contributions.domain.ContributionVersion;
import com.blockout.backend.contributions.domain.ContributionVersion.State;
import com.blockout.backend.contributions.support.ContributionScenario;
import com.blockout.backend.generated.ingestion.model.ResultStateEnum;
import com.blockout.backend.generated.mobile.model.StreamModerationActionEnum;
import com.blockout.backend.testsupport.PostgresTestDatabase;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Real contribution commands and PostgreSQL account locks with controlled account deletion. */
@DisplayName("Contribution attribution account locking")
class ContributionAttributionIntegrationTest extends ContributionScenario {
  @Autowired private ModerateContribution moderation;
  @Autowired private ChangeOwnContribution changes;
  @Autowired private ReportContribution reporting;

  private enum ExactCommand {
    REJECT,
    MODERATOR_WITHDRAWAL,
    OWNER_WITHDRAWAL,
    REPORT
  }

  @ParameterizedTest
  @EnumSource(ExactCommand.class)
  @DisplayName("An exact command locks its actor and target owner but leaves another proposer free")
  void locksOnlyTargetAndActor(ExactCommand command) {
    // Given
    result(2, ResultStateEnum.FINAL);
    ContributionVersion unrelated =
        submit(FOLLOWER, "0", "https://youtu.be/pending", false).version();
    if (command != ExactCommand.REJECT) {
      // Withdrawing the result allows an active link alongside the existing pending proposal.
      result(3, null);
    }
    ContributionVersion target = submit(AUTHOR, "1", "https://youtu.be/target", false).version();
    if (command == ExactCommand.REJECT || command == ExactCommand.MODERATOR_WITHDRAWAL) {
      moderator(OTHER);
    }
    assertThat(unrelated.state()).isEqualTo(State.PENDING);
    assertThat(target.state())
        .isEqualTo(command == ExactCommand.REJECT ? State.PENDING : State.ACTIVE);

    new TransactionTemplate(transactions)
        .executeWithoutResult(
            transaction -> {
              // When
              switch (command) {
                case REJECT ->
                    moderation.change(
                        OTHER, matchId, target.id(), "2", StreamModerationActionEnum.REJECT);
                case MODERATOR_WITHDRAWAL ->
                    moderation.change(
                        OTHER, matchId, target.id(), "2", StreamModerationActionEnum.WITHDRAW);
                case OWNER_WITHDRAWAL -> changes.change(AUTHOR, matchId, target.id());
                case REPORT -> reporting.report(OTHER, target.id(), "Synthetic reason");
              }

              // Then
              assertThat(availableAccounts())
                  .containsExactlyInAnyOrderElementsOf(
                      command == ExactCommand.OWNER_WITHDRAWAL
                          ? List.of(FOLLOWER, OTHER)
                          : List.of(FOLLOWER));
            });
    assertThat(contributions.state(matchId).revision()).isEqualTo(3);
    assertThat(contributions.pending(matchId, FOLLOWER)).contains(unrelated);
  }

  /** Probe from another connection while the command still holds its account locks. */
  private List<UUID> availableAccounts() {
    TransactionTemplate independent = new TransactionTemplate(transactions);
    independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    return independent.execute(
        probe ->
            sql.queryForList(
                "SELECT id FROM account WHERE id IN (?, ?, ?) FOR UPDATE SKIP LOCKED",
                UUID.class,
                AUTHOR,
                OTHER,
                FOLLOWER));
  }

  @Test
  @DisplayName("A version outside the locked match contributes no account locks")
  void scopesAttributionsToMatch() {
    // Given
    UUID version = submit(AUTHOR, "0", "https://youtu.be/active", false).version().id();
    UUID differentMatch = new UUID(0, 512);

    // When / Then
    assertThat(contributions.versionAttributionAccounts(matchId, version)).containsExactly(AUTHOR);
    assertThat(contributions.versionAttributionAccounts(differentMatch, version)).isEmpty();
  }

  @Test
  @DisplayName("Replacing an erased nonfollowing owner waits before loading mutable attribution")
  void waitsForPreviousOwnerErasure() throws Exception {
    // Given
    UUID original = submit(FOLLOWER, "0", "https://youtube.com/original", false).version().id();
    moderator(AUTHOR);
    CompletableFuture<Integer> pid = new CompletableFuture<>();
    TransactionTemplate tx = new TransactionTemplate(transactions);
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      Future<?> waiting =
          tx.execute(
              status -> {
                sql.queryForObject(
                    "SELECT id FROM account WHERE id=? FOR UPDATE", UUID.class, FOLLOWER);
                Future<?> future =
                    worker.submit(
                        () ->
                            tx.executeWithoutResult(
                                inner -> {
                                  pid.complete(
                                      sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                                  submit(AUTHOR, "1", "https://youtube.com/selected", true);
                                }));
                PostgresTestDatabase.awaitBlocked(sql, pid);
                assertThat(future.isDone())
                    .as("Publication must wait for the previous original account")
                    .isFalse();
                sql.update("DELETE FROM account WHERE id=?", FOLLOWER);
                return future;
              });

      // When
      waiting.get(15, TimeUnit.SECONDS);

      // Then
      assertThat(contributions.active(matchId).orElseThrow().ownerId()).isEqualTo(AUTHOR);
      assertThat(contributions.version(original).orElseThrow().ownerId()).isNull();
      assertThat(contributions.version(original).orElseThrow().publication().actorId()).isNull();
    }
  }

  @Test
  @DisplayName("All retained decision actors enter the sorted account union before publication")
  void waitsForRetainedDecisionActor() throws Exception {
    // Given: retained approval attribution is distinct from its still-present owner.
    UUID original = submit(FOLLOWER, "0", "https://youtube.com/original", false).version().id();
    sql.update(
        "UPDATE contribution_version SET publication_actor_id=?,publication_kind='APPROVAL' WHERE id=?",
        OTHER,
        original);
    moderator(AUTHOR);
    CompletableFuture<Integer> pid = new CompletableFuture<>();
    TransactionTemplate tx = new TransactionTemplate(transactions);
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      Future<?> waiting =
          tx.execute(
              status -> {
                sql.queryForObject(
                    "SELECT id FROM account WHERE id=? FOR UPDATE", UUID.class, OTHER);
                Future<?> future =
                    worker.submit(
                        () ->
                            tx.executeWithoutResult(
                                inner -> {
                                  pid.complete(
                                      sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                                  submit(AUTHOR, "1", "https://youtube.com/selected", true);
                                }));
                PostgresTestDatabase.awaitBlocked(sql, pid);
                assertThat(future.isDone())
                    .as("Publication must wait for the retained decision actor")
                    .isFalse();
                // FOLLOWER precedes the blocked OTHER. AUTHOR must still be free.
                assertThat(availableAccounts()).containsExactly(AUTHOR);
                sql.update("DELETE FROM account WHERE id=?", OTHER);
                return future;
              });

      // When
      waiting.get(15, TimeUnit.SECONDS);

      // Then
      assertThat(contributions.active(matchId).orElseThrow().ownerId()).isEqualTo(AUTHOR);
      assertThat(contributions.version(original).orElseThrow().ownerId()).isEqualTo(FOLLOWER);
      assertThat(contributions.version(original).orElseThrow().publication().actorId()).isNull();
    }
  }
}
