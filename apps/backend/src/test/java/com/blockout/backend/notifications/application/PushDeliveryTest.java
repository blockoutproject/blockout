package com.blockout.backend.notifications.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.blockout.backend.notifications.application.AllocateAnnouncements.Entry;
import com.blockout.backend.notifications.application.PushProvider.Message;
import com.blockout.backend.notifications.application.PushProvider.Outcome;
import com.blockout.backend.notifications.application.PushProvider.Status;
import com.blockout.backend.notifications.application.PushSubscriptionStore.Target;
import com.blockout.backend.notifications.application.ReadPushEligibility.Notice;
import com.blockout.backend.notifications.application.ReadPushEligibility.Preparation;
import com.blockout.backend.notifications.domain.NotificationFamily;
import com.blockout.backend.notifications.domain.NotificationMessage;
import com.blockout.backend.sporting.application.MatchDescription;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** Controlled transport and scheduler prove bounded ephemeral work, never physical receipt. */
@DisplayName("Best-effort committed push work")
class PushDeliveryTest {
  private static final UUID OWNER = UUID.fromString("00000000-0000-4000-8000-000000000001");
  private static final UUID SUBSCRIPTION_ID =
      UUID.fromString("00000000-0000-4000-8000-000000002821");
  private static final UUID NOTIFICATION_ID =
      UUID.fromString("00000000-0000-4000-8000-000000002822");
  private static final UUID MATCH_ID = UUID.fromString("00000000-0000-4000-8000-000000002823");
  private static final Instant NOW = Instant.parse("2026-10-30T12:00:00Z");
  private final ReadPushEligibility eligibility = mock(ReadPushEligibility.class);
  private final PushSubscriptionStore subscriptions = mock(PushSubscriptionStore.class);
  private final SportingPushAdmission admission = mock(SportingPushAdmission.class);
  private final PushProvider provider = mock(PushProvider.class);
  private final TaskScheduler scheduler = mock(TaskScheduler.class);
  private final ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);
  private final DeliverPush delivery =
      new DeliverPush(
          eligibility,
          subscriptions,
          admission,
          provider,
          executor,
          scheduler,
          Clock.fixed(NOW, ZoneOffset.UTC));
  private final Target target = new Target(SUBSCRIPTION_ID, 7, "ExponentPushToken[synthetic]");
  private final Entry created =
      new Entry(NOTIFICATION_ID, OWNER, MATCH_ID, NotificationFamily.PLAIN_RESULT, NOW);
  private final Message message =
      new Message(
          target,
          OWNER,
          created.id(),
          created.matchId(),
          new NotificationMessage("Sport", "Safe current facts"));

  private Preparation prepared(Entry entry, Message push) {
    MatchDescription description =
        new MatchDescription("Home", "Away", entry.family().announcesResult() ? "3-1" : null);
    return new Preparation(new Notice(entry.matchId(), entry.family(), description), push, null);
  }

  @Test
  @DisplayName("Schedules exactly one receipt observation fifteen minutes after acceptance")
  void schedulesOneObservation() {
    // Given
    when(eligibility.current(created, target)).thenReturn(prepared(created, message));
    when(admission.allowsHandoff()).thenReturn(true);
    when(provider.send(List.of(message)))
        .thenReturn(List.of(new Outcome(Status.ACCEPTED, "ticket")));
    when(provider.receipts(List.of("ticket")))
        .thenReturn(Map.of("ticket", new Outcome(Status.DEVICE_NOT_REGISTERED, null)));
    org.mockito.ArgumentCaptor<Runnable> callback =
        org.mockito.ArgumentCaptor.forClass(Runnable.class);

    // When
    delivery.deliver(List.of(new DeliverPush.Attempt(created, target)));

    // Then
    verify(scheduler).schedule(callback.capture(), eq(NOW.plusSeconds(900)));
    callback.getValue().run();
    verify(subscriptions).invalidate(target.id(), 7, target.address());
    verify(provider, times(1)).send(any());
    verify(provider, times(1)).receipts(List.of("ticket"));
  }

  @Test
  @DisplayName("Checks maintenance immediately before the provider handoff")
  void suppressesMaintenance() {
    // Given
    when(eligibility.current(created, target)).thenReturn(prepared(created, message));
    when(admission.allowsHandoff()).thenReturn(false);

    // When
    delivery.deliver(List.of(new DeliverPush.Attempt(created, target)));

    // Then
    verifyNoInteractions(provider, scheduler);
  }

  @Test
  @DisplayName("Drops overload without caller-thread sending or replay")
  void dropsOverload() {
    // Given
    doThrow(new TaskRejectedException("controlled overload"))
        .when(executor)
        .execute(any(Runnable.class));

    // When
    delivery.onReady(
        new AfterCommitAnnouncements.Ready(List.of(created), Map.of(OWNER, List.of(target)), true));

    // Then
    verifyNoInteractions(provider, eligibility, scheduler);
  }

  @Test
  @DisplayName("Bounds batches and stays below six hundred messages per project second")
  void boundsBatchesAndRate() {
    // Given
    when(eligibility.current(created, target)).thenReturn(prepared(created, message));
    when(admission.allowsHandoff()).thenReturn(true);
    java.util.List<Long> handoffs = new java.util.ArrayList<>();
    when(provider.send(any()))
        .thenAnswer(
            call -> {
              List<Message> messages = call.getArgument(0);
              assertThat(messages).hasSize(100);
              handoffs.add(System.nanoTime());
              return java.util.Collections.nCopies(100, new Outcome(Status.UNKNOWN, null));
            });
    org.mockito.ArgumentCaptor<Runnable> work = org.mockito.ArgumentCaptor.forClass(Runnable.class);

    // When
    delivery.onReady(
        new AfterCommitAnnouncements.Ready(
            List.of(created), Map.of(OWNER, java.util.Collections.nCopies(700, target)), true));
    verify(executor, times(7)).execute(work.capture());
    work.getAllValues().forEach(Runnable::run);

    // Then
    assertThat(handoffs).hasSize(7);
    assertThat(handoffs.get(6) - handoffs.getFirst()).isGreaterThanOrEqualTo(1_000_000_000L);
    verifyNoInteractions(scheduler);
  }

  @Test
  @DisplayName("Receipt work stays bounded when old callbacks have not run")
  void dropsReceiptOverload() {
    // Given
    when(eligibility.current(created, target)).thenReturn(prepared(created, message));
    when(admission.allowsHandoff()).thenReturn(true);
    when(provider.send(any())).thenReturn(List.of(new Outcome(Status.ACCEPTED, "ticket")));

    // When
    for (int i = 0; i < 101; i++) {
      delivery.deliver(List.of(new DeliverPush.Attempt(created, target)));
    }

    // Then
    verify(scheduler, times(100)).schedule(any(Runnable.class), any(Instant.class));
    verify(provider, times(101)).send(any());
    verify(provider, org.mockito.Mockito.never()).receipts(any());
  }

  @Test
  @DisplayName("Immediate invalidation failure does not discard other accepted tickets")
  void isolatesInvalidationFailure() {
    // Given
    when(eligibility.current(created, target)).thenReturn(prepared(created, message));
    when(admission.allowsHandoff()).thenReturn(true);
    when(provider.send(any()))
        .thenReturn(
            List.of(
                new Outcome(Status.DEVICE_NOT_REGISTERED, null),
                new Outcome(Status.ACCEPTED, "accepted")));
    when(subscriptions.invalidate(any(), org.mockito.ArgumentMatchers.anyLong(), any()))
        .thenThrow(new IllegalStateException("controlled SQL failure"));

    // When
    delivery.deliver(
        List.of(
            new DeliverPush.Attempt(created, target), new DeliverPush.Attempt(created, target)));

    // Then
    verify(scheduler).schedule(any(Runnable.class), eq(NOW.plusSeconds(900)));
  }

  @Nested
  @DisplayName("Worker diagnostics")
  class Diagnostics {
    private final Logger logger = (Logger) LoggerFactory.getLogger(DeliverPush.class);
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();
    private final Target secondTarget =
        new Target(
            UUID.fromString("00000000-0000-4000-8000-000000002824"), 5, "Expo[synthetic-second]");

    @BeforeEach
    void captureDiagnostics() {
      events.start();
      logger.addAppender(events);
    }

    @AfterEach
    void releaseDiagnostics() {
      logger.detachAppender(events);
      events.stop();
    }

    @Test
    @DisplayName("Distinguishes disabled delivery from a selection without targets")
    void reportsSkippedSelection() {
      delivery.onReady(new AfterCommitAnnouncements.Ready(List.of(created), Map.of(), false));
      delivery.onReady(
          new AfterCommitAnnouncements.Ready(List.of(created), Map.of(OWNER, List.of()), true));

      assertDiagnostic("selection", "skipped", "disabled", 1);
      assertDiagnostic("selection", "skipped", "no_target", 1);
      verifyNoInteractions(executor, eligibility, provider, scheduler);
    }

    @Test
    @DisplayName("A failed handoff excludes submitted batches and allocations without devices")
    void reportsOnlyUnsubmitted() {
      Entry other =
          new Entry(UUID.randomUUID(), UUID.randomUUID(), MATCH_ID, created.family(), NOW);
      org.mockito.Mockito.doNothing()
          .doThrow(new IllegalStateException("synthetic private"))
          .when(executor)
          .execute(any(Runnable.class));
      delivery.onReady(
          new AfterCommitAnnouncements.Ready(
              List.of(other, created),
              Map.of(OWNER, java.util.Collections.nCopies(205, target)),
              true));

      verify(executor, times(2)).execute(any(Runnable.class));
      assertDiagnostic("selection", "skipped", "no_target", 1);
      assertDiagnostic("preparation", "dropped", "handoff_unavailable", 105);
      verifyNoInteractions(provider, scheduler);
    }

    @Test
    @DisplayName("A failed preparation counts earlier exclusions separately")
    void excludesSkippedFromFailedBatch() {
      when(eligibility.current(created, target))
          .thenReturn(Preparation.skip(created, "ineligible"));
      when(eligibility.current(created, secondTarget))
          .thenThrow(new IllegalStateException("synthetic private"));
      delivery.deliver(
          List.of(
              new DeliverPush.Attempt(created, target),
              new DeliverPush.Attempt(created, secondTarget)));
      assertDiagnostic("preparation", "skipped", "ineligible", 1);
      assertDiagnostic("preparation", "failed", "handoff_unavailable", 1);
      verifyNoInteractions(provider, scheduler);
    }

    @Test
    @DisplayName("Groups failed local invalidations separately from provider responses")
    void separatesInvalidationFailures() {
      when(eligibility.current(created, target)).thenReturn(prepared(created, message));
      when(eligibility.current(created, secondTarget))
          .thenReturn(prepared(created, messageFor(created, secondTarget)));
      when(admission.allowsHandoff()).thenReturn(true);
      when(provider.send(any()))
          .thenReturn(
              List.of(
                  new Outcome(Status.DEVICE_NOT_REGISTERED, null),
                  new Outcome(Status.DEVICE_NOT_REGISTERED, null)));
      when(subscriptions.invalidate(any(), org.mockito.ArgumentMatchers.anyLong(), any()))
          .thenThrow(new IllegalStateException("synthetic private"));

      delivery.deliver(
          List.of(
              new DeliverPush.Attempt(created, target),
              new DeliverPush.Attempt(created, secondTarget)));

      verify(subscriptions).invalidate(target.id(), target.revision(), target.address());
      verify(subscriptions)
          .invalidate(secondTarget.id(), secondTarget.revision(), secondTarget.address());
      assertDiagnostic("invalidation", "failed", "invalidation_unavailable", 2);
      assertThat(events.list)
          .filteredOn(event -> "ticket".equals(field(event, "stage")))
          .singleElement()
          .satisfies(
              event -> {
                assertThat(field(event, "outcome")).isEqualTo("device_not_registered");
                assertThat(field(event, "affected_count")).isEqualTo(2);
              });
    }

    @Test
    @DisplayName("Reports maintenance once for all prepared devices")
    void reportsMaintenance() {
      when(eligibility.current(created, target)).thenReturn(prepared(created, message));
      when(eligibility.current(created, secondTarget))
          .thenReturn(prepared(created, messageFor(created, secondTarget)));
      when(admission.allowsHandoff()).thenReturn(false);
      delivery.deliver(
          List.of(
              new DeliverPush.Attempt(created, target),
              new DeliverPush.Attempt(created, secondTarget)));

      assertDiagnostic("preparation", "skipped", "maintenance", 2);
      verifyNoInteractions(provider, scheduler);
    }

    @Test
    @DisplayName("Aggregates tickets and delayed receipts by public facts without private fields")
    void reportsCorrelatedTicketsAndReceipts() {
      // Given
      UUID otherMatch = UUID.fromString("00000000-0000-4000-8000-000000002825");
      Entry live =
          new Entry(
              UUID.fromString("00000000-0000-4000-8000-000000002826"),
              OWNER,
              MATCH_ID,
              NotificationFamily.LIVE_LINK,
              NOW);
      Entry otherResult =
          new Entry(
              UUID.fromString("00000000-0000-4000-8000-000000002827"),
              OWNER,
              otherMatch,
              NotificationFamily.PLAIN_RESULT,
              NOW);
      Target thirdTarget =
          new Target(
              UUID.fromString("00000000-0000-4000-8000-000000002828"),
              3,
              "ExponentPushToken[synthetic-third]");
      Message secondMessage = messageFor(created, secondTarget);
      Message thirdMessage = messageFor(created, thirdTarget);
      Message liveMessage = messageFor(live, target);
      Message otherMessage = messageFor(otherResult, target);
      when(eligibility.current(created, target)).thenReturn(prepared(created, message));
      when(eligibility.current(created, secondTarget)).thenReturn(prepared(created, secondMessage));
      when(eligibility.current(created, thirdTarget)).thenReturn(prepared(created, thirdMessage));
      when(eligibility.current(live, target)).thenReturn(prepared(live, liveMessage));
      when(eligibility.current(otherResult, target))
          .thenReturn(prepared(otherResult, otherMessage));
      when(admission.allowsHandoff()).thenReturn(true);
      when(provider.send(List.of(message, secondMessage, thirdMessage, liveMessage, otherMessage)))
          .thenReturn(
              List.of(
                  new Outcome(Status.ACCEPTED, "synthetic-ticket-1"),
                  new Outcome(Status.ACCEPTED, "synthetic-ticket-2"),
                  new Outcome(Status.REJECTED, null),
                  new Outcome(Status.ACCEPTED, "synthetic-ticket-3"),
                  new Outcome(Status.ACCEPTED, "synthetic-ticket-4")));

      when(provider.receipts(any()))
          .thenReturn(
              Map.of(
                  "synthetic-ticket-1", new Outcome(Status.ACCEPTED, null),
                  "synthetic-ticket-2", new Outcome(Status.ACCEPTED, null),
                  "synthetic-ticket-3", new Outcome(Status.REJECTED, null)));
      ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);

      // When
      delivery.deliver(
          List.of(
              new DeliverPush.Attempt(created, target),
              new DeliverPush.Attempt(created, secondTarget),
              new DeliverPush.Attempt(created, thirdTarget),
              new DeliverPush.Attempt(live, target),
              new DeliverPush.Attempt(otherResult, target)));
      verify(scheduler).schedule(callback.capture(), eq(NOW.plusSeconds(900)));
      callback.getValue().run();

      // Then
      assertThat(events.list)
          .allSatisfy(
              event -> {
                assertThat(event.getThrowableProxy()).isNull();
                assertThat(event.getFormattedMessage())
                    .doesNotContain(
                        OWNER.toString(),
                        NOTIFICATION_ID.toString(),
                        target.address(),
                        message.text().body(),
                        "synthetic-ticket-");
                assertThat(event.getKeyValuePairs())
                    .extracting(pair -> pair.key)
                    .filteredOn(key -> !key.equals("official_score"))
                    .containsExactlyInAnyOrder(
                        "operation",
                        "provider",
                        "stage",
                        "match_id",
                        "home_team",
                        "away_team",
                        "push_submitted_at",
                        "notification_family",
                        "outcome",
                        "affected_count");
                assertThat(field(event, "operation")).isEqualTo("expo_push_evidence");
                assertThat(field(event, "provider")).isEqualTo("expo");
                assertThat(field(event, "push_submitted_at")).isEqualTo(NOW);
                assertThat(field(event, "home_team")).isEqualTo("Home");
                assertThat(field(event, "away_team")).isEqualTo("Away");
                assertThat(field(event, "official_score"))
                    .isEqualTo(
                        "live_link".equals(field(event, "notification_family")) ? null : "3-1");
              })
          .extracting(
              event -> field(event, "stage"),
              event -> field(event, "match_id"),
              event -> field(event, "notification_family"),
              event -> field(event, "outcome"),
              event -> field(event, "affected_count"))
          .containsExactlyInAnyOrder(
              tuple("ticket", MATCH_ID, "plain_result", "accepted", 2),
              tuple("ticket", MATCH_ID, "plain_result", "rejected", 1),
              tuple("ticket", MATCH_ID, "live_link", "accepted", 1),
              tuple("ticket", otherMatch, "plain_result", "accepted", 1),
              tuple("receipt", MATCH_ID, "plain_result", "accepted", 2),
              tuple("receipt", MATCH_ID, "live_link", "rejected", 1),
              tuple("receipt", otherMatch, "plain_result", "unknown", 1));
    }

    @Test
    @DisplayName("Preparation failure accounts for the batch before calling the provider")
    void reportsFailedPreparation() {
      // Given
      when(eligibility.current(created, target)).thenReturn(prepared(created, message));
      when(eligibility.current(created, secondTarget))
          .thenThrow(new IllegalStateException("synthetic private database detail"));

      // When
      delivery.deliver(
          List.of(
              new DeliverPush.Attempt(created, target),
              new DeliverPush.Attempt(created, secondTarget)));

      // Then
      verifyNoInteractions(admission, provider, scheduler, subscriptions);
      assertDiagnostic("preparation", "failed", "handoff_unavailable", 2);
    }

    @Test
    @DisplayName("Uncertain transport accounts only for submitted messages without replay")
    void reportsUncertainTransport() {
      // Given
      when(eligibility.current(created, target)).thenReturn(prepared(created, message));
      when(eligibility.current(created, secondTarget))
          .thenReturn(Preparation.skip(created, "ineligible"));
      when(admission.allowsHandoff()).thenReturn(true);
      when(provider.send(List.of(message)))
          .thenThrow(new IllegalStateException("synthetic private provider detail"));

      // When
      delivery.deliver(
          List.of(
              new DeliverPush.Attempt(created, target),
              new DeliverPush.Attempt(created, secondTarget)));

      // Then
      verify(provider).send(List.of(message));
      verifyNoMoreInteractions(provider);
      verifyNoInteractions(scheduler, subscriptions);
      assertDiagnostic("preparation", "skipped", "ineligible", 1);
      assertDiagnostic("transport", "unknown", "handoff_uncertain", 1);
      assertThat(events.list)
          .noneMatch(event -> "expo_push_evidence".equals(field(event, "operation")));
    }

    @Test
    @DisplayName("A failed receipt lookup leaves its evidence unknown without a second attempt")
    void reportsUncertainReceiptLookup() {
      // Given
      String ticket = "synthetic-ticket";
      when(eligibility.current(created, target)).thenReturn(prepared(created, message));
      when(admission.allowsHandoff()).thenReturn(true);
      when(provider.send(List.of(message)))
          .thenReturn(List.of(new Outcome(Status.ACCEPTED, ticket)));
      when(provider.receipts(List.of(ticket)))
          .thenThrow(new IllegalStateException("synthetic private receipt detail"));
      delivery.deliver(List.of(new DeliverPush.Attempt(created, target)));
      ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
      verify(scheduler).schedule(callback.capture(), eq(NOW.plusSeconds(900)));

      // When
      callback.getValue().run();

      // Then
      verify(provider).send(List.of(message));
      verify(provider).receipts(List.of(ticket));
      verifyNoMoreInteractions(provider, scheduler);
      verifyNoInteractions(subscriptions);
      assertDiagnostic("receipt", "unknown", "receipt_unavailable", 1);
    }

    private void assertDiagnostic(String stage, String outcome, String reason, int affectedCount) {
      assertThat(events.list)
          .filteredOn(event -> reason.equals(field(event, "reason")))
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.getThrowableProxy()).isNull();
                assertThat(event.getFormattedMessage())
                    .doesNotContain(
                        "synthetic private",
                        target.address(),
                        message.text().body(),
                        OWNER.toString());
                assertThat(event.getKeyValuePairs())
                    .extracting(value -> value.key, value -> value.value)
                    .contains(
                        tuple("operation", "sporting_push"),
                        tuple("match_id", MATCH_ID),
                        tuple("notification_family", "plain_result"),
                        tuple("provider", "expo"),
                        tuple("stage", stage),
                        tuple("outcome", outcome),
                        tuple("reason", reason),
                        tuple("affected_count", affectedCount));
              });
    }

    private Message messageFor(Entry entry, Target destination) {
      return new Message(
          destination, entry.accountId(), entry.id(), entry.matchId(), message.text());
    }

    private Object field(ILoggingEvent event, String key) {
      List<KeyValuePair> pairs = event.getKeyValuePairs();
      if (pairs == null) {
        return null;
      }
      return pairs.stream()
          .filter(pair -> key.equals(pair.key))
          .map(pair -> pair.value)
          .findFirst()
          .orElse(null);
    }
  }
}
