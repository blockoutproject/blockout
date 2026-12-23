package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Shared FFVB request dispatch")
class FfvbRequestBudgetTest {
  private static final Instant NOW = Instant.parse("2026-10-24T16:00:00Z");
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final FfvbRequestBudget budget =
      FfvbBudgetFixture.budget(Clock.fixed(NOW, ZoneOffset.UTC), meters);
  private final List<String> starts = new ArrayList<>();

  @Test
  @DisplayName("Only actual transport starts count toward the fifth background turn")
  void reservesTheFifthStart() {
    // Given
    List<FfvbRead> work = new ArrayList<>();
    work.add(page("ordinary", target(30, 60, false)));
    work.add(page("older", target(40, 120, false)));
    for (String link : List.of("d", "c", "b", "a", "e")) {
      work.add(page(link, target(2, 4, true)));
    }
    work.add(page("urgent", target(45, 60, false)));
    // A failed connection never starts a request.
    budget.beforeConnect("/calendar", "ordinary");
    budget.release();

    // When
    budget.dispatch(work, 1);

    // Then
    assertThat(starts).containsExactly("urgent", "a", "b", "c", "older", "d", "e", "ordinary");
  }

  @Test
  @DisplayName("A mixed page takes its greatest relative delay and remains active")
  void combinesDueNeeds() {
    // Given
    List<FfvbRead> work = new ArrayList<>();
    work.add(page("single", target(2, 4, true)));
    work.add(page("combined", target(1, 4, true), target(45, 60, false)));
    work.add(page("other", target(50, 60, false)));

    // When
    budget.dispatch(work, 1);

    // Then
    assertThat(starts).containsExactly("other", "combined", "single");
  }

  @Test
  @DisplayName("A scheduled page waits for a normal refill longer than its permit timeout")
  void waitsForScheduledStart() {
    // Given
    FfvbRequestBudget paced =
        FfvbBudgetFixture.budget(
            Clock.systemUTC(), meters, Duration.ofMillis(200), Duration.ofMillis(5));
    Runnable read =
        () -> {
          paced.beforeConnect("/calendar", "ordinary");
          paced.beforeStart(() -> {});
        };
    FfvbRead first =
        new FfvbRead(URI.create("/first"), List.of(target(5, 4, true)), () -> true, read);
    FfvbRead second =
        new FfvbRead(URI.create("/second"), List.of(target(4, 4, true)), () -> true, read);

    // When
    long start = System.nanoTime();
    paced.dispatch(new ArrayList<>(List.of(first, second)), 1);

    // Then
    assertThat(Duration.ofNanos(System.nanoTime() - start))
        .isGreaterThanOrEqualTo(Duration.ofMillis(200));
    assertThat(meters.get("collection.ffvb.permit.wait").tag("outcome", "started").timer().count())
        .isEqualTo(2);
  }

  @Test
  @DisplayName("An interrupted reader leaves the queue without starting a blocked page")
  void cancelsBlockedReader() {
    // Given
    FfvbRead blocked =
        new FfvbRead(
            URI.create("/blocked"),
            List.of(target(5, 4, true)),
            () -> false,
            () -> starts.add("blocked"));
    List<FfvbRead> work = new ArrayList<>(List.of(blocked));

    // When / Then
    Thread.currentThread().interrupt();
    try {
      assertThatThrownBy(() -> budget.dispatch(work, 1))
          .isInstanceOf(CancellationException.class)
          .hasCauseInstanceOf(InterruptedException.class);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
    assertThat(work).containsExactly(blocked);
    assertThat(starts).isEmpty();
  }

  @Test
  @DisplayName("A shorter second 429 cannot reopen the budget before the first pause")
  void refusesExcessiveWait() {
    // Given
    budget.pause(Duration.ofMinutes(2));
    budget.pause(Duration.ofSeconds(1));

    // When / Then
    assertThat(budget.canRetry()).isFalse();
    assertThatThrownBy(() -> budget.beforeConnect("/calendar", "ordinary"))
        .isInstanceOf(PermitUnavailable.class);
    assertThat(meters.get("collection.ffvb.throttled").counter().count()).isEqualTo(2);
    assertThat(meters.get("collection.ffvb.permit.wait").tag("outcome", "refused").timer().count())
        .isOne();
  }

  @Test
  @DisplayName("An older discovery outranks monitoring on a reserved turn, including across reads")
  void keepsThePhysicalCountAcrossPassages() {
    // Given
    for (int i = 0; i < 4; i++) {
      budget.beforeConnect("/club", "ordinary");
      budget.beforeStart(() -> {});
    }
    List<FfvbRead> work = new ArrayList<>();
    work.add(page("monitor", target(60, 60, false)));
    work.add(page("active", target(6, 4, true)));
    work.add(
        page(
            "menu",
            target(90, 360, false).toBuilder().kind(CollectionTargetKindEnum.DISCOVERY).build()));

    // When
    budget.dispatch(work, 1);

    // Then
    assertThat(starts).containsExactly("menu", "active", "monitor");
    assertThat(meters.get("collection.ffvb.permit.wait").tag("outcome", "started").timer().count())
        .isEqualTo(7);
  }

  private Target target(int age, int period, boolean active) {
    return Target.builder()
        .kind(CollectionTargetKindEnum.CALENDAR)
        .dueAt(NOW.minus(Duration.ofMinutes(age)))
        .intervalMinutes(period)
        .active(active)
        .build();
  }

  private FfvbRead page(String link, Target... targets) {
    return new FfvbRead(
        URI.create("https://example.org/" + link),
        List.of(targets),
        () -> true,
        () -> {
          budget.beforeConnect("/calendar", "ordinary");
          budget.beforeStart(() -> {});
          starts.add(link);
          budget.release();
        });
  }
}
