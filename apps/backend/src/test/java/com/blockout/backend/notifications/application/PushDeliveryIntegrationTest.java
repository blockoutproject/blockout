package com.blockout.backend.notifications.application;

import static com.blockout.backend.notifications.testsupport.InboxDatabaseFixture.ACCOUNT;
import static com.blockout.backend.notifications.testsupport.InboxDatabaseFixture.HOME;
import static com.blockout.backend.notifications.testsupport.InboxDatabaseFixture.NOW;
import static com.blockout.backend.notifications.testsupport.InboxDatabaseFixture.OTHER;
import static com.blockout.backend.notifications.testsupport.InboxDatabaseFixture.POOL;
import static com.blockout.backend.notifications.testsupport.InboxDatabaseFixture.entry;
import static com.blockout.backend.notifications.testsupport.InboxDatabaseFixture.reset;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.blockout.backend.accounts.infrastructure.AccountActivityMetrics;
import com.blockout.backend.notifications.application.AllocateAnnouncements.Entry;
import com.blockout.backend.notifications.application.PushProvider.Message;
import com.blockout.backend.notifications.application.PushProvider.Outcome;
import com.blockout.backend.notifications.application.PushProvider.Status;
import com.blockout.backend.notifications.application.PushSubscriptionStore.Destination;
import com.blockout.backend.notifications.application.PushSubscriptionStore.Target;
import com.blockout.backend.notifications.application.ReadPushEligibility.Notice;
import com.blockout.backend.notifications.domain.NotificationFamily;
import com.blockout.backend.notifications.domain.NotificationMessage;
import com.blockout.backend.sporting.application.ReadSportingResources;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import jakarta.persistence.EntityManagerFactory;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Migrated PostgreSQL and real owner reads with controlled background work and transport. */
@SpringBootTest(
    properties = {
      "spring.jpa.properties.hibernate.generate_statistics=true",
      "blockout.notifications.push.enabled=true",
      "blockout.notifications.push.project-id=00000000-0000-4000-8000-000000000001",
      "blockout.notifications.push.access-token=synthetic-not-a-credential",
      "blockout.notifications.retention-cron=-",
      "blockout.notifications.link-announcements-cron=-"
    })
// Exclude the hourly account purge from this context's Hibernate statistics.
@MockitoBean(types = AccountActivityMetrics.class)
@Import(PostgresTestConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("Committed push eligibility on PostgreSQL")
class PushDeliveryIntegrationTest {
  @Autowired private PostgreSQLContainer database;
  @Autowired private JdbcTemplate sql;
  @Autowired private AfterCommitAnnouncements announcements;
  @Autowired private DeliverPush sender;
  @Autowired private ReadPushEligibility eligibility;
  @Autowired private PushSubscriptionStore subscriptions;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private EntityManagerFactory entityManagers;
  @MockitoSpyBean private ReadSportingResources sporting;
  @MockitoBean private Clock clock;
  @MockitoBean private PushProvider provider;

  @MockitoBean(name = "pushExecutor")
  private ThreadPoolTaskExecutor executor;

  private UUID notification;
  private Entry created;
  private Target target;
  private static final UUID RELATION = UUID.fromString("00000000-0000-4000-8000-000000000090");

  /**
   * Prepares only this suite's disposable database and explicit synthetic original targets.
   *
   * @throws Exception when the isolated database fixture cannot be reset
   */
  @BeforeEach
  void owners() throws Exception {
    reset(database, sql);
    when(clock.instant()).thenReturn(NOW);
    notification = entry(sql, 1, ACCOUNT, NOW.minusSeconds(60));
    sql.update(
        "INSERT INTO team_follow(id,account_id,team_id) VALUES (?,?,?)", RELATION, ACCOUNT, HOME);
    target = device(ACCOUNT);
    created =
        new Entry(
            notification,
            ACCOUNT,
            notification,
            NotificationFamily.ENRICHED_RESULT,
            NOW.minusSeconds(60));
  }

  @Test
  @DisplayName("Rollback discards the event without submitting external work")
  void ignoresRollback() {
    // Given
    TransactionTemplate transaction = new TransactionTemplate(transactions);

    // When
    transaction.executeWithoutResult(
        status -> {
          announcements.submit(List.of(created));
          status.setRollbackOnly();
        });

    // Then
    verifyNoInteractions(executor, provider);
  }

  @Test
  @DisplayName("Only a successful commit submits work and HTTP runs outside SQL")
  @ExtendWith(OutputCaptureExtension.class)
  void sendsAfterCommit(CapturedOutput output) {
    // Given
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    when(provider.send(any()))
        .thenAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
              return List.of(new Outcome(Status.UNKNOWN, null));
            });
    ArgumentCaptor<Runnable> work = ArgumentCaptor.forClass(Runnable.class);

    // When
    transaction.executeWithoutResult(
        status -> {
          announcements.submit(List.of(created));
          verifyNoInteractions(executor, provider);
        });
    verify(executor).execute(work.capture());
    work.getValue().run();

    // Then
    verify(provider).send(any());
    JsonMapper json = JsonMapper.builder().build();
    assertThat(
            output
                .getOut()
                .lines()
                .filter(line -> line.contains("expo_push_evidence"))
                .map(json::readTree))
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.path("stage").asText()).isEqualTo("ticket");
              assertThat(event.path("outcome").asText()).isEqualTo("unknown");
              assertThat(event.path("push_submitted_at").asText()).isEqualTo(NOW.toString());
              assertThat(event.path("home_team").asText()).isEqualTo("Team");
              assertThat(event.path("away_team").asText()).isEqualTo("Team");
              assertThat(event.path("official_score").asText()).isEqualTo("3-1");
              assertThat(event.toString())
                  .doesNotContain(
                      target.address(),
                      target.id().toString(),
                      ACCOUNT.toString(),
                      "Score final",
                      "Rediffusion");
            });
    assertThat(
            sql.queryForObject(
                "SELECT count(*) FROM notification WHERE id=?", Integer.class, notification))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("One preparation snapshot and one maintenance check for up to 100 owners")
  void boundedReads() {
    List<Destination> destinations = new ArrayList<>();
    for (int n = 0; n < 100; n++) {
      UUID owner = UUID.randomUUID();
      sql.update(
          "INSERT INTO account(id,issuer,subject,username,email) VALUES (?, 'https://identity.example.invalid/', ?, ?, ?)",
          owner,
          "user" + n,
          "user" + n,
          "user" + n + "@example.invalid");
      sql.update(
          "INSERT INTO team_follow(id,account_id,team_id) VALUES (gen_random_uuid(),?,?)",
          owner,
          HOME);
      destinations.add(new Destination(allocation(owner), device(owner)));
    }
    List<Integer> sizes = new ArrayList<>();
    when(provider.send(any()))
        .thenAnswer(
            call -> {
              List<Message> messages = call.getArgument(0);
              sizes.add(messages.size());
              return Collections.nCopies(messages.size(), new Outcome(Status.UNKNOWN, null));
            });
    Statistics stats = entityManagers.unwrap(SessionFactory.class).getStatistics();
    for (int size : List.of(1, 10, 100)) {
      stats.clear();
      sender.deliver(Notice.of(created), destinations.subList(0, size));
      assertThat(stats.getTransactionCount()).isEqualTo(2);
      assertThat(stats.getPrepareStatementCount()).isEqualTo(5);
    }
    assertThat(sizes).containsExactly(1, 10, 100);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("Withdrawal or re-follow between reads takes effect in the batch of device 101")
  void refreshesFollowsBetweenBatches(boolean withdraw) {
    for (int n = 0; n < 100; n++) {
      device(ACCOUNT);
    }
    new TransactionTemplate(transactions)
        .executeWithoutResult(status -> announcements.submit(List.of(created)));
    ArgumentCaptor<Runnable> work = ArgumentCaptor.forClass(Runnable.class);
    verify(executor, times(2)).execute(work.capture());
    if (withdraw) {
      duringPreparation(() -> sql.update("DELETE FROM team_follow WHERE id=?", RELATION));
    } else {
      sql.update("DELETE FROM team_follow WHERE id=?", RELATION);
      duringPreparation(
          () ->
              sql.update(
                  "INSERT INTO team_follow(id,account_id,team_id) VALUES (gen_random_uuid(),?,?)",
                  ACCOUNT,
                  HOME));
    }
    int expected = withdraw ? 100 : 1;
    when(provider.send(any()))
        .thenReturn(Collections.nCopies(expected, new Outcome(Status.UNKNOWN, null)));

    work.getAllValues().forEach(Runnable::run);

    ArgumentCaptor<List<Message>> sent = ArgumentCaptor.captor();
    verify(provider).send(sent.capture());
    assertThat(sent.getValue())
        .extracting(Message::target)
        .hasSize(expected)
        .doesNotHaveDuplicates();
  }

  @Test
  @DisplayName("The batch read omits unrelated devices and entries for another match")
  void restrictsDeviceRead() {
    Destination selected = new Destination(created, target);
    Destination otherMatch = new Destination(entry(sql, 2, ACCOUNT, NOW), ACCOUNT, target);
    device(ACCOUNT);
    var rows =
        new TransactionTemplate(transactions)
            .execute(
                status ->
                    subscriptions.current(
                        List.of(selected, otherMatch), created.matchId(), created.family(), NOW));

    assertThat(rows).containsExactly(selected);
  }

  @Test
  @DisplayName("Only complete owner, entry and device tuples reach transport in capture order")
  void routesMixedDestinations() {
    Entry other = allocation(OTHER);
    sql.update(
        "INSERT INTO pool_follow(id,account_id,pool_id) VALUES (gen_random_uuid(),?,?)",
        OTHER,
        POOL);
    Target first = device(OTHER);
    Target last = device(ACCOUNT);
    Target stale = device(OTHER);
    sql.update("UPDATE push_subscription SET revision=revision+1 WHERE id=?", stale.id());
    Target wrongAddress = new Target(target.id(), target.revision(), first.address());
    when(provider.send(any()))
        .thenReturn(
            List.of(
                new Outcome(Status.UNKNOWN, null),
                new Outcome(Status.DEVICE_NOT_REGISTERED, null),
                new Outcome(Status.REJECTED, null)));

    sender.deliver(
        Notice.of(created),
        List.of(
            new Destination(other, first),
            new Destination(created, first),
            new Destination(created.id(), OTHER, first),
            new Destination(created, wrongAddress),
            new Destination(created, target),
            new Destination(other, stale),
            new Destination(created, last)));

    ArgumentCaptor<List<Message>> sent = ArgumentCaptor.captor();
    verify(provider).send(sent.capture());
    assertThat(sent.getValue())
        .extracting(Message::target, Message::ownerAccountId, Message::notificationId)
        .containsExactly(
            tuple(first, OTHER, other.id()),
            tuple(target, ACCOUNT, created.id()),
            tuple(last, ACCOUNT, created.id()));
    assertThat(sql.queryForList("SELECT id FROM push_subscription", UUID.class))
        .containsExactlyInAnyOrder(first.id(), last.id(), stale.id());
  }

  private void duringPreparation(Runnable change) {
    TransactionTemplate writer = new TransactionTemplate(transactions);
    writer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    doAnswer(
            call -> {
              writer.executeWithoutResult(status -> change.run());
              return call.callRealMethod();
            })
        .doCallRealMethod()
        .when(sporting)
        .matchSummaries(any(), any());
  }

  private Message currentMessage() {
    return eligibility
        .current(Notice.of(created), List.of(new Destination(created, target)))
        .getFirst()
        .message();
  }

  private Entry allocation(UUID owner) {
    Entry entry =
        new Entry(
            UUID.randomUUID(),
            owner,
            notification,
            created.family(),
            created.createdAt().plusNanos(123));
    sql.update(
        "INSERT INTO notification(id,account_id,match_id,family,variant,created_at,is_read) VALUES (?,?,?,'ENRICHED_RESULT','FIRST',?,FALSE)",
        entry.id(),
        owner,
        notification,
        java.sql.Timestamp.from(entry.createdAt()));
    return entry;
  }

  private Target device(UUID owner) {
    UUID id = UUID.randomUUID();
    Target device = new Target(id, 4, "ExponentPushToken[" + id + "]");
    sql.update(
        "INSERT INTO push_subscription(id,subscription_id,installation_id,account_id,expo_push_token,revision) VALUES (?,gen_random_uuid(),gen_random_uuid(),?,?,4)",
        id,
        owner,
        device.address());
    return device;
  }

  @Test
  @DisplayName("A selected account can receive a prepared push after re-following")
  void permitsRecreatedFollow() {
    // Given
    UUID recreatedRelation = UUID.fromString("00000000-0000-4000-8000-000000002833");
    sql.update("DELETE FROM team_follow WHERE id=?", RELATION);
    sql.update(
        "INSERT INTO team_follow(id,account_id,team_id) VALUES (?,?,?)",
        recreatedRelation,
        ACCOUNT,
        HOME);

    // When
    Message result = currentMessage();

    // Then
    assertThat(result).isNotNull();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "DELETE FROM notification WHERE id=?",
        "UPDATE notification SET family='LIVE_LINK' WHERE id=?",
        "UPDATE sporting_match SET present=FALSE WHERE id=?"
      })
  @DisplayName("A missing entry, a different family or a hidden match prevents handoff")
  void refusesUnavailableEntry(String change) {
    // Given
    sql.update(change, notification);

    // When
    Message result = currentMessage();

    // Then
    assertThat(result).isNull();
  }

  @Test
  @DisplayName("Exactly twenty-nine elapsed days excludes a still-persisted entry")
  void refusesExpiredEntry() {
    // Given
    when(clock.instant()).thenReturn(NOW.minusSeconds(60).plus(Duration.ofDays(29)));

    // When
    Message result = currentMessage();

    // Then
    assertThat(result).isNull();
  }

  @Test
  @DisplayName("Association revision or owner changes cancel a captured target")
  void refusesReassociatedTarget() {
    // Given
    sql.update(
        "UPDATE push_subscription SET account_id=?,revision=5 WHERE id=?", OTHER, target.id());

    // When
    Message result = currentMessage();

    // Then
    assertThat(result).isNull();
  }

  @Test
  @DisplayName("An erased owner cannot send its old allocation")
  void refusesErasedOwner() {
    // Given
    sql.update("DELETE FROM team_follow WHERE account_id=?", ACCOUNT);
    sql.update("DELETE FROM account WHERE id=?", ACCOUNT);

    // When
    Message result = currentMessage();

    // Then
    assertThat(result).isNull();
  }

  @Test
  @DisplayName("Conditional invalidation cannot remove a newer registration")
  void preservesNewerRegistration() {
    // Given
    sql.update("UPDATE push_subscription SET revision=5 WHERE id=?", target.id());

    // When
    boolean removed = subscriptions.invalidate(target.id(), target.revision(), target.address());

    // Then
    assertThat(removed).isFalse();
    assertThat(sql.queryForObject("SELECT count(*) FROM push_subscription", Integer.class))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("A current pool follow still permits a send after the team follow is removed")
  void retainsSurvivingOrigin() {
    // Given
    UUID poolRelation = UUID.fromString("00000000-0000-4000-8000-000000000091");
    sql.update(
        "INSERT INTO pool_follow(id,account_id,pool_id) VALUES (?,?,?)",
        poolRelation,
        ACCOUNT,
        POOL);
    sql.update("DELETE FROM team_follow WHERE id=?", RELATION);

    // When
    Message result = currentMessage();

    // Then
    assertThat(result).isNotNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"current", "before", "unknown", "final", "withdrawn"})
  @DisplayName("Current schedule, result and publication do not change a committed live push")
  void preservesCommittedLivePush(String state) {
    // Given
    live(state);

    // When
    Message result = currentMessage();

    // Then
    assertThat(result.text())
        .isEqualTo(new NotificationMessage("Suivez le match en direct", "Team - Team."));
  }

  @ParameterizedTest
  @ValueSource(strings = {"missing_team_name", "missing_official_score"})
  @DisplayName("Drops and safely logs missing data without removing the retained inbox entry")
  void dropsMissingPushFacts(String reason) {
    // Given
    if (reason.equals("missing_team_name")) {
      sql.update("UPDATE sporting_team SET source_name=' ' WHERE id=?", HOME);
    } else {
      sql.update("UPDATE sporting_match SET away_sets=NULL WHERE id=?", notification);
    }
    Logger logger = (Logger) LoggerFactory.getLogger(DeliverPush.class);
    ListAppender<ILoggingEvent> events = new ListAppender<>();
    events.start();
    logger.addAppender(events);
    try {
      // When / Then
      sender.deliver(
          Notice.of(created),
          List.of(new Destination(created, target), new Destination(created, device(ACCOUNT))));
      assertThat(events.list)
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getKeyValuePairs())
                    .extracting(pair -> pair.key, pair -> pair.value)
                    .contains(
                        tuple("operation", "sporting_push"),
                        tuple("stage", "preparation"),
                        tuple("outcome", "dropped"),
                        tuple("reason", reason),
                        tuple("affected_count", 2),
                        tuple("notification_family", "enriched_result"),
                        tuple("match_id", notification));
                assertThat(event.getFormattedMessage()).doesNotContain(target.address());
              });
      verifyNoInteractions(provider);
      assertThat(
              sql.queryForObject(
                  "SELECT count(*) FROM notification WHERE id=?", Integer.class, notification))
          .isEqualTo(1);
    } finally {
      logger.detachAppender(events);
      events.stop();
    }
  }

  @Test
  @DisplayName("Maintenance activated during preparation blocks handoff and preserves the inbox")
  void suppressesCurrentMaintenance() {
    // Given
    new TransactionTemplate(transactions)
        .executeWithoutResult(status -> announcements.submit(List.of(created)));
    ArgumentCaptor<Runnable> work = ArgumentCaptor.forClass(Runnable.class);
    verify(executor).execute(work.capture());
    duringPreparation(
        () -> sql.update("UPDATE access_settings SET active=TRUE WHERE id='maintenance'"));
    try {
      // When
      work.getValue().run();

      // Then
      verifyNoInteractions(provider);
      assertThat(
              sql.queryForObject(
                  "SELECT count(*) FROM notification WHERE id=?", Integer.class, notification))
          .isEqualTo(1);
    } finally {
      sql.update("UPDATE access_settings SET active=FALSE WHERE id='maintenance'");
    }
  }

  /**
   * Prepares an explicit persisted live case while keeping current sporting/contribution reads
   * real.
   *
   * @param state current, before H, unknown H, final result or withdrawn public link
   */
  private void live(String state) {
    sql.update("UPDATE notification SET family='LIVE_LINK' WHERE id=?", notification);
    sql.update(
        "UPDATE sporting_match SET"
            + " local_date='2026-10-25',local_time=?,time_zone='UTC',result_state=?,home_sets=NULL,away_sets=NULL"
            + " WHERE id=?",
        state.equals("unknown") ? null : state.equals("before") ? "13:00" : "12:00",
        state.equals("final") ? "FINAL" : null,
        notification);
    sql.update(
        "UPDATE sporting_match SET reliable_start=? WHERE id=?",
        state.equals("unknown")
            ? null
            : java.sql.Timestamp.from(state.equals("before") ? NOW.plusSeconds(3600) : NOW),
        notification);
    UUID version = UUID.fromString("00000000-0000-4000-8000-000000002834");
    sql.update(
        "INSERT INTO"
            + " contribution_version(id,match_id,address,platform,state,created_at,quota_participating)"
            + " VALUES (?,?,'https://youtube.com/watch?v=demo','YOUTUBE',?,?,FALSE)",
        version,
        notification,
        state.equals("withdrawn") ? "HIDDEN" : "ACTIVE",
        java.sql.Timestamp.from(NOW));
    created =
        new Entry(
            notification,
            ACCOUNT,
            notification,
            NotificationFamily.LIVE_LINK,
            NOW.minusSeconds(60));
  }
}
