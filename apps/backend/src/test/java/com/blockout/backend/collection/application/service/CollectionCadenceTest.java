package com.blockout.backend.collection.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/** Competition reads follow scheduled periods; seasonless reads retain exact attempt delays. */
@DisplayName("Acquisition attempt cadence")
@SpringJUnitConfig(classes = CollectionCadence.class, initializers = ScheduleTestInitializer.class)
class CollectionCadenceTest {
  @Autowired private CollectionCadence cadence;

  private boolean due(Target target, Instant now) {
    return target.kind() == CollectionTargetKindEnum.DISCOVERY
        ? cadence.discovery(target, now, true) != null
        : cadence.due(target, now);
  }

  private static final UUID LNV_MATCH_AT_HOUR =
      UUID.fromString("00000000-0000-4000-8000-000000000004");

  @ParameterizedTest(name = "Paris at {0} quiet = {1}")
  @CsvSource({
    "2026-03-29T00:55:00Z,false",
    "2026-03-29T01:00:00Z,true",
    "2026-03-29T04:00:00Z,false",
    "2026-10-25T00:00:00Z,true",
    "2026-10-25T01:00:00Z,true",
    "2026-10-25T05:00:00Z,false"
  })
  @DisplayName("Paris quiet hours follow skipped and repeated local times")
  void followsDaylightSaving(
      Instant now, boolean quiet, @Autowired CompetitionScheduleProperties schedules) {
    // Given
    Target table = Target.builder().kind(CollectionTargetKindEnum.STANDINGS).build();

    // When / Then
    assertThat(schedules.lnv().opportunity(table, now).interval())
        .isEqualTo(Duration.ofMinutes(quiet ? 60 : 30));
  }

  @ParameterizedTest(name = "H+{0} after H+{1}, due = {2}")
  @CsvSource({
    "-31,-61,false",
    "-30,-61,true",
    "-30,-60,false",
    "-30,-59,false",
    "-29,-59,false",
    "44,0,false",
    "45,44,true",
    "48,45,false",
    "49,45,true",
    "179,175,true",
    "180,179,true",
    "189,180,false",
    "190,180,true",
    "299,290,false",
    "300,290,false",
    "349,290,false",
    "350,290,true"
  })
  @DisplayName("An FFVB pending match follows elapsed time, including entry to each fast interval")
  void schedulesPendingMatch(int minute, int previous, boolean due) {
    // Given
    Instant start = Instant.parse("2026-10-24T14:00:00Z");
    Instant now = start.plusSeconds(60L * minute);
    Instant observed = start.plusSeconds(60L * previous + 2);
    Target target =
        Target.builder()
            .kind(CollectionTargetKindEnum.CALENDAR)
            .lastAttemptAt(observed)
            .lastSuccessAt(observed)
            .build();

    // When
    FfvbDeadline deadline = cadence.ffvb().calendar(target, now, true, List.of(start), true);

    // Then
    assertThat(deadline.due(now)).isEqualTo(due);
  }

  @Test
  @DisplayName("A later kickoff cannot hide the earlier due check")
  void keepsEarliestDeadline() {
    // Given
    Instant now = Instant.parse("2026-10-24T14:49:00Z");
    Instant observed = now.minusSeconds(238);
    Target target =
        Target.builder()
            .kind(CollectionTargetKindEnum.CALENDAR)
            .lastAttemptAt(observed)
            .lastSuccessAt(observed)
            .build();

    // When
    FfvbDeadline deadline =
        cadence
            .ffvb()
            .calendar(
                target,
                now,
                true,
                List.of(now.minusSeconds(49 * 60), now.minusSeconds(10 * 60)),
                true);

    // Then
    assertThat(deadline.at()).isEqualTo(now);
    assertThat(deadline.fastUntil()).isEqualTo(now.plus(Duration.ofMinutes(131)));
  }

  @Test
  @DisplayName("A late hourly check keeps the active window of a pending score")
  void keepsActiveWindowOnOverdueCalendar() {
    // Given
    Instant now = Instant.parse("2026-10-24T15:00:00Z");
    Instant last = now.minus(Duration.ofHours(2));
    Target target = Target.builder().lastAttemptAt(last).lastSuccessAt(last).build();

    // When
    FfvbDeadline due =
        cadence.ffvb().calendar(target, now, true, List.of(now.minusSeconds(3600)), true);

    // Then
    assertThat(due.at()).isEqualTo(now.minus(Duration.ofMinutes(15)));
    assertThat(due.interval()).isEqualTo(Duration.ofMinutes(4));
    assertThat(due.fastUntil()).isEqualTo(now.plus(Duration.ofHours(2)));
  }

  @Test
  @DisplayName("FFVB menus run immediately then on distinct minutes of the six-hour sweep")
  void distributesMenus() {
    // Given
    Instant start = Instant.parse("2026-10-24T12:00:00Z");
    Target first =
        Target.builder()
            .kind(CollectionTargetKindEnum.DISCOVERY)
            .provider(CollectionProviderEnum.FFVB)
            .scopeId(new UUID(0, 0))
            .build();
    Target read = first.toBuilder().lastAttemptAt(start.plusSeconds(5)).build();
    Target other = read.toBuilder().scopeId(new UUID(0, 120)).build();

    // When / Then
    assertThat(due(first, start)).isTrue();
    assertThat(due(other, start.plusSeconds(119 * 60))).isFalse();
    assertThat(due(other, start.plusSeconds(120 * 60))).isTrue();
    assertThat(due(read, start.plusSeconds(359 * 60))).isFalse();
    assertThat(due(read, start.plusSeconds(360 * 60))).isTrue();
    assertThat(due(read, start.plusSeconds(361 * 60))).isTrue();
  }

  @ParameterizedTest(name = "{0} fast={1} becomes due after {2} seconds")
  @CsvSource({
    "DISCOVERY,false,1800",
    "CALENDAR,false,1800",
    "STANDINGS,false,1800",
    "CALENDAR,true,300",
    "STANDINGS,true,300",
    "DETAILS,false,3600",
    "DETAILS,true,300"
  })
  @DisplayName("A read completed after a tick remains due at the next scheduled period")
  void selectsNextScheduledPeriod(CollectionTargetKindEnum kind, boolean fast, int seconds) {
    // Given
    Instant tick = Instant.parse("2026-10-24T09:00:00Z");
    Target target =
        Target.builder()
            .kind(kind)
            .provider(CollectionProviderEnum.LNV)
            .scopeId(LNV_MATCH_AT_HOUR)
            .lastAttemptAt(tick.plusSeconds(1))
            .fastWindowEndsAt(fast ? tick.plusSeconds(14400) : null)
            .build();

    // When
    boolean samePeriod = due(target, tick.plusSeconds(seconds - 1));
    boolean nextPeriod = due(target, tick.plusSeconds(seconds));
    boolean delayedAdmission = due(target, tick.plusSeconds(seconds + 1));

    // Then
    assertThat(samePeriod).isFalse();
    assertThat(nextPeriod).isTrue();
    assertThat(delayedAdmission).isTrue();
  }

  @ParameterizedTest(name = "{0} skips 09:05 and resumes at {2}")
  @CsvSource({
    "CALENDAR,2026-10-24T08:30:01Z,2026-10-24T09:30:00Z",
    "DETAILS,2026-10-24T08:00:01Z,2026-10-24T10:00:00Z"
  })
  @DisplayName("A missed slow opportunity waits for the next scheduled cadence slot")
  void skipsMissedSlowOpportunity(
      CollectionTargetKindEnum kind, String observedAt, String nextScheduledAt) {
    // Given
    Target target =
        Target.builder()
            .kind(kind)
            .provider(CollectionProviderEnum.LNV)
            .scopeId(LNV_MATCH_AT_HOUR)
            .lastAttemptAt(Instant.parse(observedAt))
            .build();

    // When
    boolean delayedPoll = due(target, Instant.parse("2026-10-24T09:05:00Z"));
    boolean nextOpportunity = due(target, Instant.parse(nextScheduledAt));

    // Then
    assertThat(delayedPoll).isFalse();
    assertThat(nextOpportunity).isTrue();
  }

  @ParameterizedTest(name = "{0} retains its exact {1}-second delay")
  @CsvSource({"CLUB_SHEET,86400", "GEOCODING,3600"})
  @DisplayName("Seasonless reads wait for the full delay after the actual attempt")
  void preservesSeasonlessAttemptDelay(CollectionTargetKindEnum kind, int seconds) {
    // Given
    Instant tick = Instant.parse("2026-10-24T09:00:00Z");
    Target target = Target.builder().kind(kind).lastAttemptAt(tick.plusSeconds(1)).build();

    // When
    boolean beforeDelay = due(target, tick.plusSeconds(seconds));
    boolean atDelay = due(target, tick.plusSeconds(seconds + 1));

    // Then
    assertThat(beforeDelay).isFalse();
    assertThat(atDelay).isTrue();
  }

  @Test
  @DisplayName("Admits a target that has never been attempted")
  void admitsNeverAttemptedTarget() {
    // Given
    Instant now = Instant.parse("2026-10-24T09:00:00Z");
    Target target =
        Target.builder().kind(CollectionTargetKindEnum.CALENDAR).lastAttemptAt(null).build();

    // When
    boolean eligible = due(target, now);

    // Then
    assertThat(eligible).isTrue();
  }
}
