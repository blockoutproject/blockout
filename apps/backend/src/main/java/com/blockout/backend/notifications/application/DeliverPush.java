package com.blockout.backend.notifications.application;

import com.blockout.backend.notifications.application.AllocateAnnouncements.Entry;
import com.blockout.backend.notifications.application.PushProvider.Message;
import com.blockout.backend.notifications.application.PushProvider.Outcome;
import com.blockout.backend.notifications.application.PushProvider.Status;
import com.blockout.backend.notifications.application.PushSubscriptionStore.Target;
import com.blockout.backend.notifications.domain.NotificationFamily;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.stream.Gatherers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Single-project bounded after-commit attempts; SQL remains the sole durable inbox. */
@Slf4j
@RequiredArgsConstructor
public class DeliverPush {
  private final ReadPushEligibility eligibility;
  private final PushSubscriptionStore subscriptions;
  private final SportingPushAdmission admission;
  private final PushProvider provider;
  private final ThreadPoolTaskExecutor executor;
  private final TaskScheduler scheduler;
  private final Clock clock;
  private final Semaphore receiptSlots = new Semaphore(100);

  /**
   * Submits batches of at most 100 captured targets to the ordinary bounded executor. Rejected work
   * is dropped without caller-thread transport, replay or SQL mutation.
   *
   * @param ready successful commit's original allocations and associations
   */
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  @Order(Ordered.HIGHEST_PRECEDENCE)
  public void onReady(AfterCommitAnnouncements.Ready ready) {
    if (ready.targets().isEmpty()) {
      return;
    }
    try {
      ready.entries().stream()
          .flatMap(
              created ->
                  ready.targets().getOrDefault(created.accountId(), List.of()).stream()
                      .map(target -> new Attempt(created, target)))
          .gather(Gatherers.windowFixed(100))
          .forEach(this::submit);
    } catch (RuntimeException failure) {
      lost("handoff_unavailable", ready.entries().size());
    }
  }

  /**
   * Runs one paced batch on the single worker. Device snapshots finish before F12's last check and
   * the single provider call. An exception from the transport boundary leaves its outcome unknown.
   *
   * @param attempts at most 100 immutable original targets
   */
  public void deliver(List<Attempt> attempts) {
    List<PreparedPush> prepared = new ArrayList<>();
    try {
      // One worker and at least 200 ms between batches cap this project's rate below 600/s.
      Thread.sleep(Duration.ofMillis(200));
      for (Attempt attempt : attempts) {
        eligibility
            .current(attempt.entry(), attempt.target())
            .ifPresent(
                message -> prepared.add(new PreparedPush(message, attempt.entry().family())));
      }
      if (prepared.isEmpty() || !admission.allowsHandoff()) {
        return;
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      preparationFailed("interrupted", attempts.size());
      return;
    } catch (RuntimeException failure) {
      preparationFailed("handoff_unavailable", attempts.size());
      return;
    }

    List<Message> messages = prepared.stream().map(PreparedPush::message).toList();
    List<Outcome> outcomes;
    try {
      outcomes = provider.send(messages);
    } catch (RuntimeException failure) {
      providerOutcomeUnknown("transport", "handoff_uncertain", messages.size());
      return;
    }

    reportTickets(prepared, outcomes);
    Map<String, Target> tickets = new LinkedHashMap<>();
    for (int i = 0; i < messages.size(); i++) {
      Outcome outcome = outcomes.get(i);
      Target target = messages.get(i).target();
      if (outcome.status() == Status.DEVICE_NOT_REGISTERED) {
        invalidate(target);
      }
      if (outcome.status() == Status.ACCEPTED && outcome.ticketId() != null) {
        tickets.put(outcome.ticketId(), target);
      }
    }
    if (!tickets.isEmpty()) {
      scheduleReceipts(Map.copyOf(tickets));
    }
  }

  private void reportTickets(List<PreparedPush> prepared, List<Outcome> outcomes) {
    Map<TicketEvidence, Integer> counts = new LinkedHashMap<>();
    for (int i = 0; i < prepared.size(); i++) {
      PreparedPush push = prepared.get(i);
      TicketEvidence evidence =
          new TicketEvidence(push.message().matchId(), push.family(), outcomes.get(i).status());
      counts.merge(evidence, 1, Integer::sum);
    }
    counts.forEach(
        (evidence, count) ->
            log.atInfo()
                .addKeyValue("operation", "expo_push_evidence")
                .addKeyValue("stage", "ticket")
                .addKeyValue("provider", "expo")
                .addKeyValue("outcome", evidence.status().name().toLowerCase(Locale.ROOT))
                .addKeyValue("affected_count", count)
                .addKeyValue("match_id", evidence.matchId())
                .addKeyValue(
                    "notification_family", evidence.family().name().toLowerCase(Locale.ROOT))
                .log("Push ticket outcomes by match"));
  }

  /**
   * Submits one immutable batch; native rejection never runs transport on the producer thread.
   *
   * @param attempts captured batch bounded to 100
   */
  private void submit(List<Attempt> attempts) {
    try {
      executor.execute(() -> deliver(attempts));
    } catch (TaskRejectedException rejected) {
      lost("send_overload_or_shutdown", attempts.size());
    }
  }

  /**
   * Retains at most 100 receipt callbacks of at most 100 tickets each, solely in process memory.
   *
   * @param tickets accepted IDs with their exact original row/version/address
   */
  private void scheduleReceipts(Map<String, Target> tickets) {
    if (!receiptSlots.tryAcquire()) {
      lost("receipt_overload", tickets.size());
      return;
    }
    try {
      scheduler.schedule(
          () -> {
            try {
              observeReceipts(tickets);
            } finally {
              receiptSlots.release();
            }
          },
          clock.instant().plus(Duration.ofMinutes(15)));
    } catch (RuntimeException rejected) {
      receiptSlots.release();
      lost("receipt_shutdown", tickets.size());
    }
  }

  private void observeReceipts(Map<String, Target> tickets) {
    List<String> ids = List.copyOf(tickets.keySet());
    Map<String, Outcome> outcomes;
    try {
      outcomes = provider.receipts(ids);
    } catch (RuntimeException failure) {
      providerOutcomeUnknown("receipt", "receipt_unavailable", ids.size());
      return;
    }
    for (Map.Entry<String, Target> ticket : tickets.entrySet()) {
      Outcome outcome = outcomes.get(ticket.getKey());
      if (outcome != null && outcome.status() == Status.DEVICE_NOT_REGISTERED) {
        invalidate(ticket.getValue());
      }
    }
  }

  /**
   * Applies conditional invalidation in its own short SQL transaction through the real store.
   *
   * @param target exact original row/version/address, never a replacement registration
   */
  private void invalidate(Target target) {
    try {
      subscriptions.invalidate(target.id(), target.revision(), target.address());
    } catch (RuntimeException failure) {
      lost("invalidation_unavailable", 1);
    }
  }

  /**
   * Reports only bounded technical categories/counts, never IDs, addresses, content or exceptions.
   *
   * @param reason fixed local failure category
   * @param count ephemeral targets or tickets affected
   */
  private void lost(String reason, int count) {
    warn("dropped", reason, count).log("Ephemeral push work dropped");
  }

  private void preparationFailed(String reason, int count) {
    warn("failed", reason, count)
        .addKeyValue("stage", "preparation")
        .log("Push batch preparation failed");
  }

  private void providerOutcomeUnknown(String stage, String reason, int count) {
    warn("unknown", reason, count)
        .addKeyValue("stage", stage)
        .log("Push provider outcome is unknown");
  }

  private LoggingEventBuilder warn(String outcome, String reason, int count) {
    return log.atWarn()
        .addKeyValue("operation", "sporting_push")
        .addKeyValue("provider", "expo")
        .addKeyValue("outcome", outcome)
        .addKeyValue("reason", reason)
        .addKeyValue("affected_count", count);
  }

  /** One original allocation and selected association; never a durable job. */
  public record Attempt(Entry entry, Target target) {}

  private record PreparedPush(Message message, NotificationFamily family) {}

  private record TicketEvidence(UUID matchId, NotificationFamily family, Status status) {}
}
