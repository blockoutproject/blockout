package com.blockout.collector.acquisition.ffvb;

import static com.blockout.collector.acquisition.ffvb.FfvbScheduleFixture.candidate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.blockout.collector.acquisition.application.CollectionBackend.Fact;
import com.blockout.collector.acquisition.application.CollectionBackend.Role;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Group;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Need;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Plan;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@DisplayName("FFVB deadlines and page selection")
class FfvbScheduleTest {
  private static final Instant H = Instant.parse("2026-10-25T14:00:00Z");
  private static final String COMMON = "https://example.test/common";

  @ParameterizedTest(name = "evaluation H{0}s, verified H{1}s, period {2} min")
  @CsvSource({
    "-1800, -3600, 60, MONITORING",
    "2700, 2699, 4, ACTIVE",
    "2963, 2723, 4, ACTIVE",
    "10800, 10799, 10, ACTIVE",
    "18000, 17999, 60, MONITORING"
  })
  @DisplayName("Enters each fixture interval on time and keeps the exact successful start")
  void schedulesFixture(long elapsed, long verified, int minutes, FfvbRead.Role role) {
    // Given
    Fact calendar =
        read(1, CollectionTargetKindEnum.CALENDAR, H.plusSeconds(verified))
            .pendingStarts(List.of(H))
            .build();
    Instant now = H.plusSeconds(elapsed);

    // When
    Plan plan = plan(List.of(calendar), now);

    // Then
    assertThat(plan.needs())
        .extracting(Need::due, Need::period, Need::role)
        .containsExactly(tuple(now, Duration.ofMinutes(minutes), role));
  }

  @Test
  @DisplayName("A verification less than thirty minutes old covers the pre-match check")
  void retainsRecentCheck() {
    // Given
    Fact calendar =
        read(1, CollectionTargetKindEnum.CALENDAR, H.minusSeconds(3599))
            .pendingStarts(List.of(H))
            .build();

    // When
    Plan plan = plan(List.of(calendar), H.minusSeconds(1800));

    // Then
    assertThat(plan.selection()).isEmpty();
    assertThat(plan.nextDue()).isEqualTo(H.plusSeconds(1));
  }

  @Test
  @DisplayName("Only a verified empty calendar qualifies for a daily interval")
  void verifiesEmptyCalendar() {
    // Given
    Fact empty = read(1, CollectionTargetKindEnum.CALENDAR, H).hasFixtures(false).build();
    Fact table = read(1, CollectionTargetKindEnum.STANDINGS, H).hasFixtures(false).build();
    Fact incomplete =
        read(2, CollectionTargetKindEnum.CALENDAR, H).hasFixtures(false).verified(false).build();

    // When
    Plan plan = plan(List.of(empty, table, incomplete), H.plusSeconds(3600));

    // Then
    assertThat(plan.needs())
        .extracting(Need::target)
        .containsExactly(table.target(), incomplete.target());
    assertThat(plan.groups().getFirst().roles())
        .extracting(Role::kind, Role::optional)
        .containsExactly(
            tuple(CollectionTargetKindEnum.STANDINGS, false),
            tuple(CollectionTargetKindEnum.CALENDAR, true));
    assertThat(plan.nextDue()).isEqualTo(H.plus(Duration.ofDays(1)));
  }

  @Test
  @DisplayName("Only the confirmations due by the last useful page start are covered")
  void preservesLaterConfirmation() {
    // Given
    Fact calendar =
        read(1, CollectionTargetKindEnum.CALENDAR, H.plusSeconds(240))
            .finalChanges(List.of(H, H.plusSeconds(180)))
            .readStartedAt(H.plusSeconds(500))
            .verified(false)
            .build();

    // When
    Plan plan = plan(List.of(calendar), H.plusSeconds(720));

    // Then
    assertThat(plan.needs())
        .extracting(Need::due, Need::role)
        .containsExactly(tuple(H.plusSeconds(420), FfvbRead.Role.ACTIVE));
  }

  @ParameterizedTest(name = "last read at +{0}s, idle for {1}s")
  @CsvSource({"141,99", "127,113"})
  @DisplayName("Each page waits four minutes from its own final result for confirmation")
  void waitsForNextConfirmation(long elapsed, long remaining) {
    // Given
    Instant last = H.plusSeconds(elapsed);
    Fact settled =
        read(1, CollectionTargetKindEnum.CALENDAR, last)
            .finalChanges(List.of(last.minusSeconds(480)))
            .build();
    Fact pending =
        read(2, CollectionTargetKindEnum.CALENDAR, H.minusSeconds(2))
            .finalChanges(List.of(H))
            .build();
    List<Fact> facts = List.of(settled, pending);

    // When
    Plan idle = plan(facts, last);
    Plan due = plan(facts, H.plusSeconds(240));

    // Then
    assertThat(idle.selection()).isEmpty();
    assertThat(idle.nextDue()).isEqualTo(last.plusSeconds(remaining));
    assertThat(due.selection())
        .extracting(Role::scopeId)
        .containsExactly(pending.target().scopeId());
  }

  @Test
  @DisplayName("A single standings read covers the elapsed checks and keeps the next one")
  void checksUnresolvedStandings() {
    // Given
    Fact table = read(1, CollectionTargetKindEnum.STANDINGS, H).doubtSince(H).build();
    Instant second = H.plusSeconds(720);
    Fact unchanged = read(1, CollectionTargetKindEnum.STANDINGS, second).doubtSince(H).build();

    // When
    Plan before = plan(List.of(table), second);
    Plan after = plan(List.of(unchanged), H.plusSeconds(1800));

    // Then
    assertThat(before.needs())
        .extracting(Need::due, Need::period)
        .containsExactly(
            tuple(H.plusSeconds(240), Duration.ofMinutes(4)), tuple(second, Duration.ofMinutes(8)));
    assertThat(before.selection()).hasSize(1);
    assertThat(after.needs())
        .extracting(Need::due, Need::period)
        .containsExactly(tuple(H.plusSeconds(1800), Duration.ofMinutes(18)));
  }

  @Test
  @DisplayName("A failed points attempt consumes only its extra opportunity")
  void distinguishesMissingPointsFromConfirmation() {
    // Given
    Fact calendar =
        read(1, CollectionTargetKindEnum.CALENDAR, H)
            .finalChanges(List.of(H))
            .missingSetPointsSince(H)
            .build();
    Fact attempted = calendar.toBuilder().verified(false).readStartedAt(H.plusSeconds(300)).build();

    // When
    Plan delayed = plan(List.of(calendar), H.plusSeconds(300));
    Plan failed = plan(List.of(attempted), H.plusSeconds(301));

    // Then
    assertThat(delayed.needs())
        .extracting(Need::role)
        .containsExactly(FfvbRead.Role.ACTIVE, FfvbRead.Role.SUPPLEMENT);
    assertThat(delayed.selection()).hasSize(1);
    assertThat(failed.needs()).extracting(Need::role).containsExactly(FfvbRead.Role.ACTIVE);
  }

  @Test
  @DisplayName("A first read retains its original age across polls")
  void retainsFirstEligibility() {
    // Given
    Fact newPool =
        read(1, CollectionTargetKindEnum.CALENDAR, H)
            .lastVerifiedStart(null)
            .readStartedAt(null)
            .verified(false)
            .build();

    // When
    Plan plan =
        FfvbSchedule.plan(
            List.of(newPool), H.plusSeconds(600), ignored -> H, java.util.Map.of(), null);

    // Then
    assertThat(plan.needs()).extracting(Need::due).containsExactly(H);
  }

  @Test
  @DisplayName("Shared reads require proven coverage of at least two due pools")
  void selectsProvenReference() {
    // Given
    Fact calendar = read(1, CollectionTargetKindEnum.CALENDAR, H).sharedReference(COMMON).build();
    Fact table = read(1, CollectionTargetKindEnum.STANDINGS, H).sharedReference(COMMON).build();
    Fact second = read(2, CollectionTargetKindEnum.CALENDAR, H).sharedReference(COMMON).build();
    Fact fresh =
        read(3, CollectionTargetKindEnum.CALENDAR, H.plusSeconds(3599))
            .sharedReference(COMMON)
            .build();
    Instant now = H.plusSeconds(3600);

    // When
    Plan single = plan(List.of(calendar, table, fresh), now);
    Plan shared = plan(List.of(calendar, table, second, fresh), now);
    Plan calendarOnly =
        plan(List.of(calendar, table.toBuilder().sharedReference(null).build(), second), now);

    // Then
    assertThat(single.groups())
        .extracting(Group::reference)
        .containsExactly(calendar.target().url().toString());
    assertThat(calendarOnly.groups())
        .extracting(Group::reference)
        .containsExactly(calendar.target().url().toString(), second.target().url().toString());
    assertThat(calendarOnly.groups().getFirst().roles()).hasSize(2);
    assertThat(shared.groups()).extracting(Group::reference).containsExactly(COMMON);
    assertThat(shared.groups().getFirst().roles()).containsExactlyElementsOf(shared.selection());
    assertThat(shared.selection())
        .extracting(Role::scopeId)
        .containsExactly(
            calendar.target().scopeId(), table.target().scopeId(), second.target().scopeId());
  }

  @Test
  @DisplayName("An outstanding export suppresses both links while other pages can proceed")
  void waitsForOutstandingRead() {
    // Given
    Fact held =
        read(1, CollectionTargetKindEnum.CALENDAR, H)
            .sharedReference(COMMON)
            .committed(true)
            .build();
    Fact sibling = read(2, CollectionTargetKindEnum.CALENDAR, H).sharedReference(COMMON).build();
    Fact independent = read(3, CollectionTargetKindEnum.CALENDAR, H).build();

    // When
    Plan plan = plan(List.of(held, sibling, independent), H.plusSeconds(3600));

    // Then
    assertThat(plan.needs()).extracting(Need::committed).containsExactly(true, true, false);
    assertThat(plan.selection())
        .extracting(Role::scopeId)
        .containsExactly(independent.target().scopeId());
  }

  @Test
  @DisplayName("Only pools of the unresolved catalogue wait for discovery")
  void isolatesDiscovery() {
    // Given
    Fact waiting = read(1, CollectionTargetKindEnum.CALENDAR, H).build();
    Fact menu = read(100, CollectionTargetKindEnum.DISCOVERY, H).committed(true).build();
    Target other =
        waiting.target().toBuilder()
            .sourceBindingId(new UUID(0, 101))
            .scopeId(new UUID(0, 2))
            .build();
    Fact ready = waiting.toBuilder().target(other).build();

    // When
    Plan plan = plan(List.of(waiting, menu, ready), H.plusSeconds(3600));

    // Then
    assertThat(plan.selection()).extracting(Role::scopeId).containsExactly(other.scopeId());
  }

  @Test
  @DisplayName(
      "A combined active page keeps its old monitoring demand without taking a reserved fifth turn")
  void ranksMixedPage() {
    // Given
    Fact active =
        read(1, CollectionTargetKindEnum.CALENDAR, H.minusSeconds(7200))
            .pendingStarts(List.of(H))
            .build();
    Fact ordinary = read(2, CollectionTargetKindEnum.CALENDAR, H.minusSeconds(900)).build();
    Instant now = H.plusSeconds(2760);

    // When
    Plan plan = plan(List.of(active, ordinary), now);
    UUID control = UUID.randomUUID();
    FfvbRead combined = new FfvbRead(control, plan.groups().getFirst());
    FfvbRead background = new FfvbRead(control, plan.groups().getLast());

    // Then
    assertThat(combined.group.needs())
        .extracting(Need::role)
        .containsExactly(FfvbRead.Role.MONITORING, FfvbRead.Role.ACTIVE);
    assertThat(combined.priority(now, false).due()).isEqualTo(H.minusSeconds(3600));
    assertThat(combined.priority(now, false).precedes(background.priority(now, false), false))
        .isTrue();
    assertThat(background.priority(now, true).precedes(combined.priority(now, true), true))
        .isTrue();
  }

  @Test
  @DisplayName("A wave of 100 due calendars on 25 verified pages retains all 100 obligations")
  void coalescesVerifiedWave() {
    // Given
    List<Fact> wave =
        IntStream.range(0, 100)
            .mapToObj(
                index ->
                    read(index + 1, CollectionTargetKindEnum.CALENDAR, H)
                        .sharedReference(COMMON + "/" + index / 4)
                        .pendingStarts(List.of(H))
                        .build())
            .toList();

    // When
    Plan plan = plan(wave, H.plusSeconds(2700));

    // Then
    assertThat(plan.selection()).extracting(Role::scopeId).hasSize(100).doesNotHaveDuplicates();
    assertThat(plan.groups()).hasSize(25).allSatisfy(group -> assertThat(group.roles()).hasSize(4));
  }

  @Test
  @DisplayName("An incomplete catalogue waits for the next half hour without losing its age")
  void defersFailedCatalogue() {
    // Given
    Fact menu =
        candidate(100, CollectionTargetKindEnum.DISCOVERY)
            .firstEligibleAt(H)
            .readStartedAt(H.plusSeconds(1200))
            .build();

    // When
    Plan waiting = plan(List.of(menu), H.plusSeconds(1799));
    Plan retry = plan(List.of(menu), H.plusSeconds(1800));

    // Then
    assertThat(waiting.groups()).isEmpty();
    assertThat(waiting.nextDue()).isEqualTo(H.plusSeconds(1800));
    assertThat(retry.needs()).extracting(Need::due).containsExactly(H);
  }

  @ParameterizedTest(name = "evaluation after {0}s, expected extra reads {1}")
  @CsvSource({"299, 0", "300, 1", "900, 1", "901, 0"})
  @DisplayName(
      "An earlier confirmation without points leaves the ordinary opportunity open from +5 through +15")
  void boundsPointsRead(long elapsed, int extra) {
    // Given
    Fact calendar =
        read(1, CollectionTargetKindEnum.CALENDAR, H.plusSeconds(240))
            .missingSetPointsSince(H)
            .build();

    // When
    Plan plan = plan(List.of(calendar), H.plusSeconds(elapsed));

    // Then
    assertThat(plan.selection()).hasSize(extra);
  }

  private static Plan plan(List<Fact> facts, Instant now) {
    return FfvbSchedule.plan(facts, now, ignored -> now, java.util.Map.of(), null);
  }

  private static Fact.FactBuilder read(long scope, CollectionTargetKindEnum kind, Instant last) {
    return candidate(scope, kind).verified(true).lastVerifiedStart(last).readStartedAt(last);
  }
}
