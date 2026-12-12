package com.blockout.backend.notifications.application;

import com.blockout.backend.notifications.application.AllocateAnnouncements.Entry;
import com.blockout.backend.notifications.application.PushProvider.Message;
import com.blockout.backend.notifications.application.PushProvider.Outcome;
import com.blockout.backend.notifications.application.PushProvider.Status;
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
    report(
        "selection",
        null,
        ready.entries().stream()
            .filter(entry -> ready.targets().getOrDefault(entry.accountId(), List.of()).isEmpty())
            .map(
                entry ->
                    new Evidence(
                        Notice.of(entry),
                        "skipped",
                        ready.pushEnabled() ? "no_target" : "disabled")));
    if (ready.targets().isEmpty()) {
      return;
    }
    var batches = attempts(ready).gather(Gatherers.windowFixed(100)).iterator();
    long handled = 0;
    while (batches.hasNext()) {
      List<Attempt> batch = batches.next();
      try {
        executor.execute(() -> deliver(batch));
      } catch (TaskRejectedException rejected) {
        dropped(batch.stream(), "send_overload_or_shutdown");
      } catch (RuntimeException failure) {
        dropped(attempts(ready).skip(handled), "handoff_unavailable");
        return;
      }
      handled += batch.size();
    }
  }

  /** Reuses the immutable selection to count only the unsubmitted tail on executor failure. */
  private static Stream<Attempt> attempts(AfterCommitAnnouncements.Ready ready) {
    return ready.entries().stream()
        .flatMap(
            entry ->
                ready.targets().getOrDefault(entry.accountId(), List.of()).stream()
                    .map(target -> new Attempt(entry, target)));
  }

  /**
   * Runs one paced batch on the single worker. Device snapshots finish before F12's last check and
   * the single provider call. An exception from the transport boundary leaves its outcome unknown.
   *
   * @param attempts at most 100 immutable original targets
   */
  public void deliver(List<Attempt> attempts) {
    List<Preparation> prepared = new ArrayList<>();
    List<Evidence> skipped = new ArrayList<>();
    boolean admitted;
    try {
      // One worker and at least 200 ms between batches cap this project's rate below 600/s.
      Thread.sleep(Duration.ofMillis(200));
      for (Attempt attempt : attempts) {
        Preparation push = eligibility.current(attempt.entry(), attempt.target());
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
      preparationFailed(attempts, prepared, skipped, "interrupted");
      return;
    } catch (RuntimeException failure) {
      preparationFailed(attempts, prepared, skipped, "handoff_unavailable");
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

  private static void dropped(Stream<Attempt> attempts, String reason) {
    report(
        "preparation",
        null,
        attempts.map(attempt -> new Evidence(Notice.of(attempt.entry()), "dropped", reason)));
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

  private static void preparationFailed(
      List<Attempt> attempts, List<Preparation> prepared, List<Evidence> skipped, String reason) {
    int checked = prepared.size() + skipped.size();
    List<Evidence> failures = new ArrayList<>(skipped);
    for (Preparation push : prepared) {
      Notice notice = push.notice();
      failures.add(
          new Evidence(new Notice(notice.matchId(), notice.family(), null), "failed", reason));
    }
    for (Attempt attempt : attempts.subList(checked, attempts.size())) {
      failures.add(new Evidence(Notice.of(attempt.entry()), "failed", reason));
    }
    report("preparation", null, failures.stream());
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

  /** One original allocation and selected association; never a durable job. */
  public record Attempt(Entry entry, Target target) {}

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
