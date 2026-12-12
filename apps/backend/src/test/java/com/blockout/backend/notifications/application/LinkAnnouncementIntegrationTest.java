package com.blockout.backend.notifications.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.blockout.backend.contributions.application.ModerateContribution;
import com.blockout.backend.contributions.support.ContributionScenario;
import com.blockout.backend.generated.ingestion.model.MatchFactsInternalRequest;
import com.blockout.backend.generated.ingestion.model.ResultStateEnum;
import com.blockout.backend.generated.mobile.model.StreamModerationActionEnum;
import com.blockout.backend.notifications.application.ProcessDueLinkAnnouncements.ProcessDueMatch;
import com.blockout.backend.notifications.infrastructure.LinkAnnouncementSchedule;
import com.blockout.backend.sporting.application.model.MatchObservation;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/** Real minute pass with a spy observing only whether the candidate transaction is invoked. */
@DisplayName("Actual link publication and minute eligibility pass")
class LinkAnnouncementIntegrationTest extends ContributionScenario {

  @Autowired private LinkAnnouncementSchedule schedule;
  @Autowired private ModerateContribution moderation;
  @MockitoSpyBean private ProcessDueMatch dueMatch;

  @Test
  @DisplayName("Rejects an enclosing transaction before a due candidate can be processed")
  void rejectsEnclosingTransaction() {
    // Given
    publishBeforeStart(NOW.plusSeconds(60));
    follow(FOLLOWER);
    when(clock.instant()).thenReturn(NOW.plusSeconds(90));
    TransactionTemplate transaction = new TransactionTemplate(transactions);

    // When / Then
    assertThatThrownBy(() -> transaction.executeWithoutResult(status -> schedule.process()))
        .isInstanceOf(IllegalTransactionStateException.class);
    assertThat(count("notification")).isZero();
    assertThat(count("match_announcement")).isZero();
  }

  @Test
  @DisplayName("Advance publication uses the audience present at actual minute processing")
  void selectsAtProcessing() {
    // Given
    Instant start = NOW.plusSeconds(172800);
    publishBeforeStart(start);
    follow(FOLLOWER);
    when(clock.instant()).thenReturn(start.minusSeconds(1));
    schedule.process();
    assertThat(count("notification")).isZero();
    follow(OTHER);
    when(clock.instant()).thenReturn(start.plusSeconds(37));

    // When
    schedule.process();
    schedule.process();

    // Then
    assertThat(count("notification")).isEqualTo(2);
    assertThat(sql.queryForList("SELECT family FROM notification", String.class))
        .containsOnly("LIVE_LINK");
    assertThat(sql.queryForList("SELECT account_id FROM notification", UUID.class))
        .containsExactlyInAnyOrder(FOLLOWER, OTHER);
  }

  @Test
  @DisplayName(
      "An unknown start waits for actual F02 confirmation without resetting an already processed live fact")
  void waitsForConfirmedStart() {
    // Given
    sql.update("UPDATE sporting_match SET reliable_start=NULL,local_time=NULL WHERE id=?", matchId);
    moderator(AUTHOR);
    follow(FOLLOWER);
    submit(AUTHOR, "0", "https://youtube.com/unknown", true);
    schedule.process();
    verifyNoInteractions(dueMatch);
    assertThat(count("notification")).isZero();

    // When
    matches.detail(
        new MatchObservation(
            matchId,
            context(2),
            mapper.toFacts(
                new MatchFactsInternalRequest()._localTime("14:00").timeZone("Europe/Paris"))));
    schedule.process();
    matches.detail(
        new MatchObservation(
            matchId,
            context(3),
            mapper.toFacts(
                new MatchFactsInternalRequest()._localTime("13:00").timeZone("Europe/Paris"))));
    schedule.process();

    // Then
    assertThat(count("notification")).isEqualTo(1);
  }

  @Test
  @DisplayName("Withdrawing a final score does not turn its later replay into a live announcement")
  void preservesReplayAfterWithdrawal() {
    // Given
    follow(FOLLOWER);
    result(2, ResultStateEnum.FINAL);
    moderator(AUTHOR);
    when(clock.instant()).thenReturn(NOW.plusSeconds(60));
    var replay = submit(AUTHOR, "0", "https://youtube.com/replay", true);

    // When
    result(3, null);
    schedule.process();
    result(4, ResultStateEnum.FINAL);
    schedule.process();

    // Then
    assertThat(contributions.active(matchId)).contains(replay.version());
    assertThat(sql.queryForList("SELECT family FROM notification", String.class))
        .containsExactlyInAnyOrder("PLAIN_RESULT", "POST_RESULT_LINK");
    verifyNoInteractions(dueMatch);
  }

  @Test
  @DisplayName("Reactivation after an enriched result with no recipients keeps only the link")
  void reactivatesWithoutAnnouncingLive() {
    // Given
    UUID version = publishBeforeStart(NOW.plusSeconds(60));
    result(2, ResultStateEnum.FINAL);
    moderation.change(AUTHOR, matchId, version, "1", StreamModerationActionEnum.WITHDRAW);
    follow(FOLLOWER);
    when(clock.instant()).thenReturn(NOW.plusSeconds(90));
    result(3, ResultStateEnum.PROVISIONAL);

    // When
    var active = moderation.reactivate(AUTHOR, matchId, version, "2");
    schedule.process();

    // Then
    assertThat(contributions.active(matchId)).contains(active.version());
    assertThat(count("notification")).isZero();
    assertThat(
            sql.queryForObject(
                "SELECT post_result_processed AND NOT live_processed FROM match_announcement WHERE match_id=?",
                Boolean.class,
                matchId))
        .isTrue();
    verifyNoInteractions(dueMatch);
  }

  @Test
  @DisplayName("A selected candidate observes a link withdrawal committed before its sporting lock")
  void rechecksPresenceAfterLockWait() throws Exception {
    // Given
    UUID version = publishBeforeStart(NOW.plusSeconds(60));
    follow(FOLLOWER);
    when(clock.instant()).thenReturn(NOW.plusSeconds(90));

    // When
    runPassDuring(
        () ->
            moderation.change(AUTHOR, matchId, version, "1", StreamModerationActionEnum.WITHDRAW));

    // Then
    assertThat(
            sql.queryForObject(
                "SELECT state FROM contribution_version WHERE id=?", String.class, version))
        .isEqualTo("WITHDRAWN");
    assertThat(count("notification")).isZero();
    assertThat(count("match_announcement")).isZero();
  }

  @Test
  @DisplayName(
      "A selected candidate rechecks replay processing even if the score has been withdrawn")
  void rechecksReplayAfterLockWait() throws Exception {
    // Given
    publishBeforeStart(NOW.plusSeconds(60));
    follow(FOLLOWER);
    when(clock.instant()).thenReturn(NOW.plusSeconds(90));

    // When
    runPassDuring(
        () -> {
          result(2, ResultStateEnum.FINAL);
          result(3, null);
        });

    // Then
    verify(dueMatch).process(matchId);
    assertThat(sql.queryForList("SELECT family FROM notification", String.class))
        .containsExactly("ENRICHED_RESULT");
  }

  private void runPassDuring(Runnable change) throws Exception {
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      Future<?> waiting =
          transaction.execute(
              status -> {
                change.run();
                int locker = sql.queryForObject("SELECT pg_backend_pid()", Integer.class);
                // Selection sees the previous committed state, then waits for the sporting lock.
                Future<?> pass = worker.submit(schedule::process);
                await()
                    .atMost(Duration.ofSeconds(10))
                    .until(
                        () ->
                            sql.queryForObject(
                                """
                                SELECT EXISTS (
                                  SELECT 1 FROM pg_locks
                                  WHERE NOT granted AND ? = ANY(pg_blocking_pids(pid))
                                )
                                """,
                                Boolean.class,
                                locker));
                return pass;
              });
      waiting.get(15, TimeUnit.SECONDS);
    }
  }

  @Test
  @DisplayName("A due link can be announced once sporting visibility returns")
  void reconsidersRestoredVisibility() {
    // Given
    publishBeforeStart(NOW.plusSeconds(60));
    follow(FOLLOWER);
    sql.update("UPDATE sporting_match SET present=FALSE WHERE id=?", matchId);
    when(clock.instant()).thenReturn(NOW.plusSeconds(90));
    schedule.process();
    verifyNoInteractions(dueMatch);
    assertThat(count("notification")).isZero();
    assertThat(count("match_announcement")).isZero();

    // When
    sql.update("UPDATE sporting_match SET present=TRUE WHERE id=?", matchId);
    schedule.process();

    // Then
    assertThat(sql.queryForList("SELECT match_id FROM notification", UUID.class))
        .containsExactly(matchId);
    assertThat(
            sql.queryForList(
                "SELECT match_id FROM match_announcement WHERE live_processed", UUID.class))
        .containsExactly(matchId);
  }

  @Test
  @DisplayName("A consumed live allowance with no recipients skips the next match transaction")
  void skipsEmptyAudienceConsumption() {
    // Given
    publishBeforeStart(NOW.plusSeconds(60));
    when(clock.instant()).thenReturn(NOW.plusSeconds(90));
    schedule.process();
    assertThat(
            sql.queryForList(
                "SELECT match_id FROM match_announcement WHERE live_processed", UUID.class))
        .containsExactly(matchId);
    follow(FOLLOWER);

    // When
    schedule.process();

    // Then
    verify(dueMatch).process(matchId);
    assertThat(count("notification")).isZero();
  }

  @Test
  @DisplayName("Only the rescheduled match needs a transaction after 101 future links")
  void skipsFutureAndFinalMatches() {
    // Given
    publishActiveLinks(NOW.plusSeconds(60));
    UUID last = UUID.fromString("00000000-0000-4000-8000-000000000101");
    follow(FOLLOWER);
    schedule.process();
    verifyNoInteractions(dueMatch);
    sql.update("INSERT INTO match_announcement(match_id, result_processed) VALUES (?, TRUE)", last);
    sql.update(
        "UPDATE sporting_match SET reliable_start=?,result_state='FINAL',home_sets=3,away_sets=1 WHERE id=?",
        Timestamp.from(NOW),
        last);
    schedule.process();
    verifyNoInteractions(dueMatch);

    // When
    sql.update("UPDATE sporting_match SET result_state='PROVISIONAL' WHERE id=?", last);
    schedule.process();

    // Then
    verify(dueMatch).process(last);
    verifyNoMoreInteractions(dueMatch);
    assertThat(sql.queryForList("SELECT match_id FROM notification", UUID.class))
        .containsExactly(last);
    assertThat(
            sql.queryForList(
                "SELECT match_id FROM match_announcement WHERE live_processed AND result_processed",
                UUID.class))
        .containsExactly(last);
  }

  @Test
  @Timeout(30)
  @DisplayName("The minute pass reaches every eligible match across UUID pages")
  void processesMultiplePages() {
    // Given
    publishActiveLinks(NOW);
    follow(FOLLOWER);

    // When
    schedule.process();

    // Then
    assertThat(sql.queryForList("SELECT match_id FROM notification", UUID.class))
        .hasSize(101)
        .doesNotHaveDuplicates();
  }

  private void publishActiveLinks(Instant start) {
    sql.update(
        """
        INSERT INTO sporting_match(id, pool_id, reference, home_team_id, away_team_id, local_date, reliable_start)
        SELECT ('00000000-0000-4000-8000-' || lpad(number::text, 12, '0'))::uuid,
               pool_id, 'page-candidate-' || number, home_team_id, away_team_id, local_date, ?
        FROM sporting_match CROSS JOIN generate_series(1, 101) AS candidate(number)
        WHERE id=?
        """,
        Timestamp.from(start),
        matchId);
    sql.update(
        """
        INSERT INTO contribution_version(id, match_id, address, platform, state, created_at, quota_participating)
        SELECT gen_random_uuid(), id, 'https://youtube.com/advance', 'YOUTUBE', 'ACTIVE', ?, FALSE
        FROM sporting_match WHERE reference LIKE 'page-candidate-%'
        """,
        Timestamp.from(NOW));
  }

  @Test
  @DisplayName("A failed candidate rolls back and the later UUID still commits")
  void isolatesFailingCandidate() {
    // Given
    publishBeforeStart(NOW.plusSeconds(60));
    UUID laterMatch = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
    sql.update(
        "INSERT INTO sporting_match(id,pool_id,reference,home_team_id,away_team_id,local_date,reliable_start) SELECT ?,pool_id,'second-due',home_team_id,away_team_id,local_date,reliable_start FROM sporting_match WHERE id=?",
        laterMatch,
        matchId);
    submissions.submit(AUTHOR, laterMatch, "0", URI.create("https://youtube.com/second"), true);
    follow(FOLLOWER);
    UUID existingNotification = UUID.fromString("00000000-0000-4000-8000-000000002841");
    sql.update(
        "INSERT INTO notification(id,account_id,match_id,family,variant,created_at,is_read) VALUES (?,?,?,'LIVE_LINK','FIRST',?,FALSE)",
        existingNotification,
        FOLLOWER,
        matchId,
        Timestamp.from(NOW));
    when(clock.instant()).thenReturn(NOW.plusSeconds(90));

    // When
    schedule.process();

    // Then
    assertThat(
            sql.queryForObject(
                "SELECT COUNT(*) FROM match_announcement WHERE match_id=?", Long.class, matchId))
        .isZero();
    assertThat(
            sql.queryForObject(
                "SELECT live_processed FROM match_announcement WHERE match_id=?",
                Boolean.class,
                laterMatch))
        .isTrue();
    assertThat(sql.queryForList("SELECT match_id FROM notification", UUID.class))
        .containsExactlyInAnyOrder(matchId, laterMatch);
  }

  private UUID publishBeforeStart(Instant start) {
    sql.update(
        "UPDATE sporting_match SET reliable_start=? WHERE id=?", Timestamp.from(start), matchId);
    moderator(AUTHOR);
    return submit(AUTHOR, "0", "https://youtube.com/advance", true).version().id();
  }
}
