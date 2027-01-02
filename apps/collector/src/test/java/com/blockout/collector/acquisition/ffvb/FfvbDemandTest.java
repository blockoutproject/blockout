package com.blockout.collector.acquisition.ffvb;

import static com.blockout.collector.acquisition.ffvb.FfvbScheduleFixture.candidate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.ControlWork;
import com.blockout.collector.acquisition.application.CollectionBackend.Fact;
import com.blockout.collector.acquisition.application.CollectionBackend.Facts;
import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Need;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Plan;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("FFVB demand observations")
class FfvbDemandTest {
  private static final UUID INCARNATION = new UUID(0, 100);
  private static final UUID CONTEXT = new UUID(0, 101);
  private static final UUID CURSOR = new UUID(0, 103);
  private static final Instant NOW = Instant.parse("2026-10-25T14:00:00Z");
  private static final Instant FROM = NOW.minus(Duration.ofHours(6));
  private static final Instant THROUGH = NOW.plus(Duration.ofMinutes(31));
  private static final Instant AFTER = NOW.minusSeconds(900).minusNanos(1000);
  private static final Instant BEFORE = NOW.minusSeconds(300);
  private static final ControlWork CONTROL =
      new ControlWork(
          CONTEXT,
          CollectionFamilyEnum.FFVB,
          new UUID(0, 104),
          7,
          true,
          CollectionSeasonStateEnum.ACTIVE,
          null,
          null,
          null,
          null);

  private final CollectionBackend backend = mock(CollectionBackend.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final FfvbDemand demand = new FfvbDemand(backend, meters, null);

  @Test
  @DisplayName("An empty evaluation is observable and an incomplete refresh cannot replace it")
  void distinguishesIdleFromUnavailable() {
    // Given
    demand.evaluate(INCARNATION, List.of(), NOW);
    Gauge last = meters.get("collection.ffvb.admission.last.success.time").gauge();

    // When / Then
    assertThat(last.value()).isEqualTo(NOW.getEpochSecond());
    assertThatThrownBy(() -> demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(60)))
        .isInstanceOf(CollectionBackendFailure.class);
    assertThat(last.value()).isEqualTo(NOW.getEpochSecond());
    assertThat(meters.find("collection.ffvb.admission.due").meters()).isEmpty();
  }

  @Test
  @DisplayName("All pages use fixed evidence windows and one count per due role")
  void measuresCompleteDemand() {
    // Given
    Fact active =
        candidate(1, CollectionTargetKindEnum.CALENDAR)
            .verified(true)
            .lastVerifiedStart(NOW.minusSeconds(5400))
            .pendingStarts(List.of(NOW.minusSeconds(3600)))
            .build();
    Fact table =
        candidate(1, CollectionTargetKindEnum.STANDINGS)
            .verified(true)
            .lastVerifiedStart(NOW.minusSeconds(120))
            .doubtSince(NOW.minusSeconds(600))
            .build();
    Fact held =
        candidate(2, CollectionTargetKindEnum.CALENDAR)
            .firstEligibleAt(NOW.minusSeconds(300))
            .committed(true)
            .build();
    when(backend.facts(INCARNATION, CONTEXT, 7, FROM, THROUGH, AFTER, BEFORE, null))
        .thenReturn(new Facts(List.of(active, table), CURSOR));
    when(backend.facts(INCARNATION, CONTEXT, 7, FROM, THROUGH, AFTER, BEFORE, CURSOR))
        .thenReturn(new Facts(List.of(held), null));

    // When
    Map<UUID, Plan> plans = demand.evaluate(INCARNATION, List.of(CONTROL), NOW);

    // Then
    assertThat(plans.get(CONTEXT).selection()).hasSize(1);
    assertThat(due("calendar", "available")).isEqualTo(1);
    assertThat(due("calendar", "committed")).isEqualTo(1);
    assertThat(due("standings", "available")).isZero();
    assertThat(
            meters
                .get("collection.ffvb.admission.oldest.delay")
                .tags("level", "regional", "role", "calendar", "outcome", "available")
                .timer()
                .totalTime(TimeUnit.MINUTES))
        .isEqualTo(30);
    assertThat(
            meters
                .get("collection.ffvb.acquisition.age")
                .tags("role", "standings")
                .timer()
                .totalTime(TimeUnit.MINUTES))
        .isEqualTo(2);
    assertThat(
            meters
                .get("collection.ffvb.acquisition.missing")
                .tags("role", "calendar")
                .summary()
                .totalAmount())
        .isEqualTo(1);
    assertThat(
            meters
                .get("collection.ffvb.standings.unresolved")
                .tags("level", "regional")
                .summary()
                .totalAmount())
        .isEqualTo(1);
  }

  @ParameterizedTest(name = "GET offset {0}s, export released at +{1}s, extra read = {2}")
  @CsvSource({
    "-1,960,false",
    "299,901,true",
    "300,960,false",
    "240,900,false",
    "240,1786,true",
    "240,1787,false"
  })
  @DisplayName(
      "Only the first decision after an export blocking the whole points window can use its release")
  void releasesBlockedPoints(long start, long end, boolean expected) {
    // Given
    Instant observed = NOW.minusSeconds(end + 14);
    Instant startedAt = observed.plusSeconds(start);
    Fact calendar =
        candidate(1, CollectionTargetKindEnum.CALENDAR)
            .verified(true)
            .readStartedAt(startedAt)
            .lastVerifiedStart(startedAt)
            .missingSetPointsSince(observed)
            .build();
    Fact other =
        calendar.toBuilder()
            .target(candidate(2, CollectionTargetKindEnum.CALENDAR).build().target())
            .build();
    Facts page = new Facts(List.of(calendar, other), null);
    Instant extended = NOW.minusSeconds(1800).minusNanos(1000);
    when(backend.facts(INCARNATION, CONTEXT, 7, FROM, THROUGH, extended, BEFORE, null))
        .thenReturn(page);
    when(backend.facts(
            INCARNATION,
            CONTEXT,
            7,
            FROM.plusSeconds(14),
            THROUGH.plusSeconds(14),
            AFTER.plusSeconds(14),
            BEFORE.plusSeconds(14),
            null))
        .thenReturn(page);
    Grant held = new Grant(new UUID(0, 105), 1, 1, calendar.target(), false);
    demand.released(CONTEXT, List.of(held), startedAt, observed.plusSeconds(end));

    // When
    Plan first = demand.evaluate(INCARNATION, List.of(CONTROL), NOW).get(CONTEXT);
    Plan missed = demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(14)).get(CONTEXT);

    // Then
    assertThat(first.needs())
        .extracting(Need::target)
        .containsExactlyElementsOf(expected ? List.of(calendar.target()) : List.of());
    assertThat(missed.needs()).isEmpty();
  }

  @Test
  @DisplayName("One committed table with several deadlines counts once on each evaluation")
  void measuresOutstandingWorkWithoutAccumulatingIt() {
    // Given
    Fact table =
        candidate(1, CollectionTargetKindEnum.STANDINGS)
            .verified(true)
            .lastVerifiedStart(NOW.minusSeconds(3600))
            .doubtSince(NOW.minusSeconds(1800))
            .committed(true)
            .build();
    when(backend.facts(eq(INCARNATION), eq(CONTEXT), eq(7L), any(), any(), any(), any(), isNull()))
        .thenReturn(new Facts(List.of(table), null));

    // When
    for (int i = 0; i < 10; i++) {
      demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(i));
    }

    // Then
    DistributionSummary due =
        meters
            .get("collection.ffvb.admission.due")
            .tags("level", "regional", "role", "standings", "outcome", "committed")
            .summary();
    assertThat(due.count()).isEqualTo(10);
    assertThat(due.mean()).isEqualTo(1);
    assertThat(due("standings", "available")).isZero();
    assertThat(meters.get("collection.ffvb.standings.unresolved").summary().mean()).isEqualTo(1);
    assertThat(meters.get("collection.ffvb.admission.oldest.delay").timer().count()).isEqualTo(10);
  }

  @Test
  @DisplayName("A failed measurement preserves the decision and leaves the evaluation stale")
  void ignoresTelemetryFailure() {
    // Given
    demand.evaluate(INCARNATION, List.of(), NOW);
    Fact page = candidate(1, CollectionTargetKindEnum.CALENDAR).build();
    when(backend.facts(eq(INCARNATION), eq(CONTEXT), eq(7L), any(), any(), any(), any(), isNull()))
        .thenReturn(new Facts(List.of(page), null));
    // The same name and tags cannot be registered as both a counter and a summary.
    meters.counter("collection.ffvb.standings.unresolved", "level", "regional");

    // When
    Plan plan = demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(60)).get(CONTEXT);

    // Then
    assertThat(plan.selection()).hasSize(1);
    assertThat(meters.find("collection.ffvb.admission.due").meters()).isEmpty();
    assertThat(meters.get("collection.ffvb.admission.last.success.time").gauge().value())
        .isEqualTo(NOW.getEpochSecond());
  }

  @Test
  @DisplayName("A missing continuation aborts the decision before publishing any sample")
  void refusesIncompleteFacts() {
    // Given
    Facts first =
        new Facts(List.of(candidate(1, CollectionTargetKindEnum.CALENDAR).build()), CURSOR);
    CollectionBackendFailure conflict =
        new CollectionBackendFailure(CollectionBackendFailure.Kind.CONFLICT, null);
    when(backend.facts(INCARNATION, CONTEXT, 7, FROM, THROUGH, AFTER, BEFORE, null))
        .thenReturn(first);
    when(backend.facts(INCARNATION, CONTEXT, 7, FROM, THROUGH, AFTER, BEFORE, CURSOR))
        .thenThrow(conflict);

    // When / Then
    assertThatThrownBy(() -> demand.evaluate(INCARNATION, List.of(CONTROL), NOW))
        .isSameAs(conflict);
    assertThat(meters.getMeters()).allMatch(Gauge.class::isInstance);
    assertThat(meters.get("collection.ffvb.admission.last.success.time").gauge().value()).isNaN();
  }

  @Test
  @DisplayName("A repeated cursor cannot produce a partial decision or an infinite loop")
  void rejectsRepeatedCursor() {
    // Given
    Facts page =
        new Facts(List.of(candidate(1, CollectionTargetKindEnum.CALENDAR).build()), CURSOR);
    when(backend.facts(INCARNATION, CONTEXT, 7, FROM, THROUGH, AFTER, BEFORE, null))
        .thenReturn(page);
    when(backend.facts(INCARNATION, CONTEXT, 7, FROM, THROUGH, AFTER, BEFORE, CURSOR))
        .thenReturn(page)
        .thenThrow(IllegalStateException.class);

    // When / Then
    assertThatThrownBy(() -> demand.evaluate(INCARNATION, List.of(CONTROL), NOW))
        .isInstanceOf(CollectionBackendFailure.class);
    assertThat(meters.getMeters()).allMatch(Gauge.class::isInstance);
    assertThat(meters.get("collection.ffvb.admission.last.success.time").gauge().value()).isNaN();
  }

  @Test
  @DisplayName("Only currently eligible unserved roles keep their first observed time")
  void retainsCurrentAges() {
    // Given
    Facts page = new Facts(List.of(candidate(1, CollectionTargetKindEnum.CALENDAR).build()), null);
    when(backend.facts(eq(INCARNATION), eq(CONTEXT), eq(7L), any(), any(), any(), any(), isNull()))
        .thenReturn(page);
    demand.evaluate(INCARNATION, List.of(CONTROL), NOW);

    // When
    Plan waiting = demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(60)).get(CONTEXT);
    demand.evaluate(INCARNATION, List.of(), NOW.plusSeconds(120));
    Plan returned =
        demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(180)).get(CONTEXT);

    // Then
    assertThat(waiting.needs()).extracting(Need::due).containsExactly(NOW);
    assertThat(returned.needs()).extracting(Need::due).containsExactly(NOW.plusSeconds(180));
  }

  @Test
  @DisplayName(
      "A replacement verified before its first periodic evaluation keeps its next due time")
  void honorsVerifiedReplacement() {
    // Given
    Fact previous =
        candidate(1, CollectionTargetKindEnum.CALENDAR)
            .verified(true)
            .hasFixtures(false)
            .lastVerifiedStart(NOW.minusSeconds(30))
            .build();
    Instant verifiedAt = NOW.plusSeconds(30);
    Fact changed =
        previous.toBuilder()
            .target(replacement(previous.target()))
            .lastVerifiedStart(verifiedAt)
            .build();
    when(backend.facts(eq(INCARNATION), eq(CONTEXT), eq(7L), any(), any(), any(), any(), isNull()))
        .thenReturn(new Facts(List.of(previous), null), new Facts(List.of(changed), null));
    demand.evaluate(INCARNATION, List.of(CONTROL), NOW);

    // When
    Plan next = demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(60)).get(CONTEXT);

    // Then
    assertThat(next.needs()).isEmpty();
    assertThat(next.nextDue()).isEqualTo(verifiedAt.plus(Duration.ofDays(1)));
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName(
      "A changed link or round clears isolation and starts its own wait for a verified read")
  void requalifiesChangedScope(boolean changedLink) {
    // Given
    Fact previous = candidate(1, CollectionTargetKindEnum.CALENDAR).build();
    Fact sibling =
        candidate(2, CollectionTargetKindEnum.CALENDAR)
            .verified(true)
            .lastVerifiedStart(NOW)
            .build();
    Fact changed =
        previous.toBuilder()
            .target(
                changedLink
                    ? replacement(previous.target())
                    : previous.target().toBuilder().tourReference("02").build())
            .build();
    Fact verified =
        changed.toBuilder().verified(true).lastVerifiedStart(NOW.plusSeconds(90)).build();
    Facts pending = new Facts(List.of(changed, sibling), null);
    when(backend.facts(eq(INCARNATION), eq(CONTEXT), eq(7L), any(), any(), any(), any(), isNull()))
        .thenReturn(
            new Facts(List.of(previous, sibling), null),
            pending,
            pending,
            new Facts(List.of(verified, sibling), null));

    // When
    Plan initial = demand.evaluate(INCARNATION, List.of(CONTROL), NOW).get(CONTEXT);
    demand.structure(previous.target(), false, NOW.plusSeconds(10));
    demand.structure(previous.target(), false, NOW.plusSeconds(30));
    Plan first = demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(60)).get(CONTEXT);
    Plan waiting = demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(90)).get(CONTEXT);
    Plan served = demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(120)).get(CONTEXT);

    // Then
    assertThat(initial.needs()).extracting(Need::due).containsExactly(NOW);
    assertThat(first.needs()).extracting(Need::target).containsExactly(changed.target());
    assertThat(waiting.needs()).extracting(Need::due).containsExactly(NOW.plusSeconds(60));
    assertThat(served.needs()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("After a pause only failures on the same link count towards isolation")
  void countsFailuresOnTheSameLinkAcrossPause(boolean changedLink) {
    // Given
    Fact menu =
        candidate(100, CollectionTargetKindEnum.DISCOVERY)
            .verified(true)
            .lastVerifiedStart(NOW)
            .build();
    Fact page = candidate(1, CollectionTargetKindEnum.CALENDAR).build();
    Fact resumed = changedLink ? page.toBuilder().target(replacement(page.target())).build() : page;
    Facts afterPause = new Facts(List.of(menu, resumed), null);
    when(backend.facts(eq(INCARNATION), eq(CONTEXT), eq(7L), any(), any(), any(), any(), isNull()))
        .thenReturn(new Facts(List.of(menu, page), null), afterPause, afterPause);
    demand.evaluate(INCARNATION, List.of(CONTROL), NOW);
    demand.structure(page.target(), false, NOW.plusSeconds(5));
    demand.evaluate(INCARNATION, List.of(), NOW.plusSeconds(10));

    // When
    Plan first = demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(60)).get(CONTEXT);
    demand.structure(resumed.target(), false, NOW.plusSeconds(65));
    Plan second = demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(70)).get(CONTEXT);

    // Then
    assertThat(first.needs()).extracting(Need::target).containsExactly(resumed.target());
    assertThat(second.needs())
        .extracting(Need::target)
        .containsExactly(changedLink ? resumed.target() : menu.target());
  }

  @Test
  @DisplayName("Only a second structural failure isolates a role until verified menu evidence")
  void requalifiesAfterTwoFailures() {
    // Given
    Fact page = candidate(1, CollectionTargetKindEnum.CALENDAR).firstEligibleAt(NOW).build();
    Fact menu =
        candidate(100, CollectionTargetKindEnum.DISCOVERY)
            .verified(true)
            .lastVerifiedStart(NOW)
            .build();
    Fact verified =
        candidate(100, CollectionTargetKindEnum.DISCOVERY)
            .verified(true)
            .lastVerifiedStart(NOW.plusSeconds(5))
            .build();
    when(backend.facts(eq(INCARNATION), eq(CONTEXT), eq(7L), any(), any(), any(), any(), isNull()))
        .thenReturn(
            new Facts(List.of(menu, page), null),
            new Facts(List.of(menu, page), null),
            new Facts(List.of(verified, page), null));

    // When
    demand.structure(page.target(), false, NOW);
    Plan first = demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(1)).get(CONTEXT);
    demand.structure(page.target(), false, NOW.plusSeconds(2));
    Plan second = demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(3)).get(CONTEXT);
    Plan recovered =
        demand.evaluate(INCARNATION, List.of(CONTROL), NOW.plusSeconds(6)).get(CONTEXT);

    // Then
    assertThat(first.selection())
        .singleElement()
        .satisfies(role -> assertThat(role.kind()).isEqualTo(CollectionTargetKindEnum.CALENDAR));
    assertThat(second.selection())
        .singleElement()
        .satisfies(role -> assertThat(role.kind()).isEqualTo(CollectionTargetKindEnum.DISCOVERY));
    assertThat(recovered.selection())
        .singleElement()
        .satisfies(role -> assertThat(role.kind()).isEqualTo(CollectionTargetKindEnum.CALENDAR));
  }

  private static Target replacement(Target target) {
    return target.toBuilder().url(target.url().resolve("/updated")).build();
  }

  private double due(String role, String outcome) {
    return meters
        .get("collection.ffvb.admission.due")
        .tags("level", "regional", "role", role, "outcome", outcome)
        .summary()
        .totalAmount();
  }
}
