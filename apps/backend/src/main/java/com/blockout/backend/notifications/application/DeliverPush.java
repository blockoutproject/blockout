package com.blockout.backend.notifications.application;

import com.blockout.backend.notifications.application.PushProvider.Message;
import com.blockout.backend.notifications.application.PushProvider.Outcome;
import com.blockout.backend.notifications.application.PushProvider.Status;
import com.blockout.backend.notifications.application.PushSubscriptionStore.Destination;
import com.blockout.backend.notifications.application.PushSubscriptionStore.Target;
import com.blockout.backend.notifications.application.ReadPushEligibility.Notice;
import com.blockout.backend.notifications.application.ReadPushEligibility.Preparation;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;
import java.util.stream.Gatherers;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.event.Level;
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
    if (ready.entries().isEmpty()) {
      return;
    }
    // AllocateAnnouncements creates one entry per owner for the same match and family.
    Notice event = Notice.of(ready.entries().getFirst());
    int withoutTarget = 0;
    int remaining = 0;
    for (var entry : ready.entries()) {
      int count = ready.targets().getOrDefault(entry.accountId(), List.of()).size();
      if (count == 0) {
        withoutTarget++;
      }
      remaining += count;
    }
    if (withoutTarget > 0) {
      new Evidence(event, "skipped", ready.pushEnabled() ? "no_target" : "disabled")
          .logOutcome("selection", null, withoutTarget);
    }
    if (remaining == 0) {
      return;
    }

    var batches =
        ready.entries().stream()
            .flatMap(
                entry ->
                    ready.targets().getOrDefault(entry.accountId(), List.of()).stream()
                        .map(target -> new Destination(entry, target)))
            .gather(Gatherers.windowFixed(ReadPushEligibility.BATCH_SIZE))
            .iterator();
    while (batches.hasNext()) {
      List<Destination> batch = batches.next();
      try {
        executor.execute(() -> deliver(event, batch));
      } catch (TaskRejectedException rejected) {
        new Evidence(event, "dropped", "send_overload_or_shutdown")
            .logOutcome("preparation", null, batch.size());
      } catch (RuntimeException failure) {
        new Evidence(event, "dropped", "handoff_unavailable")
            .logOutcome("preparation", null, remaining);
        return;
      }
      remaining -= batch.size();
    }
  }

  /**
   * Runs one paced batch on the single worker. The batch snapshot finishes before F12's last check
   * and the single provider call. An exception from the transport boundary leaves its outcome
   * unknown.
   *
   * @param event original match and family
   * @param destinations at most 100 immutable original targets
   */
  public void deliver(Notice event, List<Destination> destinations) {
    List<Preparation> prepared = new ArrayList<>();
    List<Evidence> skipped = new ArrayList<>();
    boolean admitted;
    try {
      // One worker and at least 200 ms between batches cap this project's rate below 600/s.
      Thread.sleep(Duration.ofMillis(200));
      for (Preparation push : eligibility.current(event, destinations)) {
        if (push.message() == null) {
          String outcome = "ineligible".equals(push.reason()) ? "skipped" : "dropped";
          skipped.add(new Evidence(push.notice(), outcome, push.reason()));
        } else {
          prepared.add(push);
        }
      }
      admitted = !prepared.isEmpty() && admission.allowsHandoff();
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      new Evidence(event, "failed", "interrupted")
          .logOutcome("preparation", null, destinations.size());
      return;
    } catch (RuntimeException failure) {
      report("preparation", null, skipped.stream());
      new Evidence(event, "failed", "handoff_unavailable")
          .logOutcome("preparation", null, destinations.size() - skipped.size());
      return;
    }

    if (!admitted) {
      prepared.forEach(push -> skipped.add(new Evidence(push.notice(), "skipped", "maintenance")));
      report("preparation", null, skipped.stream());
      return;
    }
    List<Message> messages = prepared.stream().map(Preparation::message).toList();
    Instant submittedAt = clock.instant();
    List<Outcome> outcomes;
    try {
      outcomes = provider.send(messages);
    } catch (RuntimeException failure) {
      report(
          "transport",
          submittedAt,
          prepared.stream()
              .map(push -> new Evidence(push.notice(), "unknown", "handoff_uncertain")));
      return;
    } finally {
      report("preparation", null, skipped.stream());
    }

    report(
        "ticket",
        submittedAt,
        IntStream.range(0, prepared.size())
            .mapToObj(
                index -> Evidence.provider(prepared.get(index).notice(), outcomes.get(index))));
    Map<String, ReceiptTarget> tickets = new LinkedHashMap<>();
    List<Evidence> failures = new ArrayList<>();
    for (int i = 0; i < messages.size(); i++) {
      Outcome outcome = outcomes.get(i);
      ReceiptTarget target = new ReceiptTarget(messages.get(i).target(), prepared.get(i).notice());
      if (outcome.status() == Status.DEVICE_NOT_REGISTERED) {
        invalidate(target, failures);
      }
      if (outcome.status() == Status.ACCEPTED && outcome.ticketId() != null) {
        tickets.put(outcome.ticketId(), target);
      }
    }
    report("invalidation", submittedAt, failures.stream());
    if (!tickets.isEmpty()) {
      scheduleReceipts(Map.copyOf(tickets), submittedAt);
    }
  }

  /**
   * Retains at most 100 receipt callbacks of at most 100 tickets each, solely in process memory.
   *
   * @param tickets accepted IDs with their exact original targets and public sporting context
   * @param submittedAt time of the original send
   */
  private void scheduleReceipts(Map<String, ReceiptTarget> tickets, Instant submittedAt) {
    if (!receiptSlots.tryAcquire()) {
      receiptFailure(tickets, submittedAt, "dropped", "receipt_overload");
      return;
    }
    try {
      scheduler.schedule(
          () -> {
            try {
              observeReceipts(tickets, submittedAt);
            } finally {
              receiptSlots.release();
            }
          },
          clock.instant().plus(Duration.ofMinutes(15)));
    } catch (RuntimeException rejected) {
      receiptSlots.release();
      receiptFailure(tickets, submittedAt, "dropped", "receipt_shutdown");
    }
  }

  private void observeReceipts(Map<String, ReceiptTarget> tickets, Instant submittedAt) {
    List<String> ids = List.copyOf(tickets.keySet());
    Map<String, Outcome> outcomes;
    try {
      outcomes = provider.receipts(ids);
    } catch (RuntimeException failure) {
      receiptFailure(tickets, submittedAt, "unknown", "receipt_unavailable");
      return;
    }
    report(
        "receipt",
        submittedAt,
        tickets.entrySet().stream()
            .map(
                ticket ->
                    Evidence.provider(ticket.getValue().notice(), outcomes.get(ticket.getKey()))));
    List<Evidence> failures = new ArrayList<>();
    tickets.forEach(
        (id, ticket) -> {
          Outcome outcome = outcomes.get(id);
          if (outcome != null && outcome.status() == Status.DEVICE_NOT_REGISTERED) {
            invalidate(ticket, failures);
          }
        });
    report("invalidation", submittedAt, failures.stream());
  }

  /** Invalidate only the original association, independently of other provider outcomes. */
  private void invalidate(ReceiptTarget ticket, List<Evidence> failures) {
    Target target = ticket.target();
    try {
      subscriptions.invalidate(target.id(), target.revision(), target.address());
    } catch (RuntimeException failure) {
      failures.add(new Evidence(ticket.notice(), "failed", "invalidation_unavailable"));
    }
  }

  private static void receiptFailure(
      Map<String, ReceiptTarget> tickets, Instant submittedAt, String outcome, String reason) {
    report(
        "receipt",
        submittedAt,
        tickets.values().stream().map(ticket -> new Evidence(ticket.notice(), outcome, reason)));
  }

  /** One record per distinct public context and outcome in this batch. */
  private static void report(String stage, Instant submittedAt, Stream<Evidence> evidence) {
    evidence
        .collect(Collectors.groupingBy(item -> item, Collectors.summingInt(item -> 1)))
        .forEach((item, count) -> item.logOutcome(stage, submittedAt, count));
  }

  private record ReceiptTarget(Target target, Notice notice) {}

  private record Evidence(Notice notice, String outcome, String reason) {
    void logOutcome(String stage, Instant submittedAt, int count) {
      boolean provider = reason == null;
      Level level = provider || "skipped".equals(outcome) ? Level.INFO : Level.WARN;
      LoggingEventBuilder event =
          log.atLevel(level)
              .addKeyValue("operation", provider ? "expo_push_evidence" : "sporting_push")
              .addKeyValue("stage", stage)
              .addKeyValue("provider", "expo")
              .addKeyValue("outcome", outcome)
              .addKeyValue("affected_count", count)
              .addKeyValue("match_id", notice.matchId())
              .addKeyValue("notification_family", notice.family().name().toLowerCase(Locale.ROOT));
      if (reason != null) {
        event.addKeyValue("reason", reason);
      }
      if (submittedAt != null) {
        event.addKeyValue("push_submitted_at", submittedAt);
      }
      if (notice.description() != null) {
        notice.description().describe(event);
      }
      event.log("Sporting push batch outcome");
    }

    static Evidence provider(Notice notice, Outcome response) {
      Status status = response == null ? Status.UNKNOWN : response.status();
      return new Evidence(notice, status.name().toLowerCase(Locale.ROOT), null);
    }
  }
}
