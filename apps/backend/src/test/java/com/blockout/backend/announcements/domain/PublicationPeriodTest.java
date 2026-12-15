package com.blockout.backend.announcements.domain;

import static com.blockout.backend.announcements.domain.PublicationPeriod.starting;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.backend.announcements.domain.PublicationPeriod.ReplacementConflict;
import com.blockout.backend.announcements.domain.PublicationPeriod.ScheduleConflict;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.Value;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@DisplayName("Paris publication periods and replacement confirmation")
class PublicationPeriodTest {
  private static final LocalDate JUNE_10 = LocalDate.of(2026, 6, 10);
  private static final Instant NOW = Instant.parse("2026-06-09T22:30:00Z");
  private static final Booking LIVE = new Booking(new UUID(0, 1), NOW.minusSeconds(30));

  @Test
  @DisplayName("Adjacent bookings meet at Paris midnight and leave June 14 free")
  void usesParisMidnightsForAdjacentBookingsAndLeavesJune14Free() {
    // Given
    Instant earlier = Instant.parse("2026-06-01T10:00:00Z");

    // When
    PublicationPeriod first = starting(JUNE_10, JUNE_10.plusDays(2), earlier);
    PublicationPeriod second = starting(JUNE_10.plusDays(3), JUNE_10.plusDays(3), earlier);
    PublicationPeriod third = starting(JUNE_10.plusDays(5), JUNE_10.plusDays(6), earlier);

    // Then
    assertThat(first.startsAt()).isEqualTo(Instant.parse("2026-06-09T22:00:00Z"));
    assertThat(first.endsAt())
        .isEqualTo(second.startsAt())
        .isEqualTo(Instant.parse("2026-06-12T22:00:00Z"));
    assertThat(second.endsAt()).isEqualTo(Instant.parse("2026-06-13T22:00:00Z"));
    assertThat(third.startsAt()).isEqualTo(Instant.parse("2026-06-14T22:00:00Z"));
    assertThat(third.endsAt()).isEqualTo(Instant.parse("2026-06-16T22:00:00Z"));
  }

  @ParameterizedTest(name = "{0} lasts {1} hours")
  @CsvSource({"2026-03-29,23", "2026-10-25,25"})
  @DisplayName("A full Paris day follows daylight saving changes")
  void honorsTheLengthOfTheSelectedParisDay(LocalDate day, long hours) {
    // Given
    Instant winter = Instant.parse("2026-01-01T12:00:00Z");

    // When
    PublicationPeriod period = starting(day, day, winter);

    // Then
    assertThat(Duration.between(period.startsAt(), period.endsAt()))
        .isEqualTo(Duration.ofHours(hours));
  }

  @ParameterizedTest(name = "{0} through {1}")
  @CsvSource({"2026-06-09,2026-06-10", "2026-06-11,2026-06-10", ",2026-06-10", "2026-06-10,"})
  @DisplayName("A new period requires both dates in order and cannot start in the past")
  void rejectsInvalidDates(LocalDate first, LocalDate last) {
    // Given
    assertThat(PublicationPeriod.today(NOW)).isEqualTo(JUNE_10);

    // When / Then
    assertThatThrownBy(() -> starting(first, last, NOW)).isInstanceOf(InvalidAnnouncement.class);
  }

  @Test
  @DisplayName(
      "A new publication for today starts at acceptance and may replace the confirmed target")
  void startsTodayAtAcceptance() {
    // Given
    LocalDate today = PublicationPeriod.today(NOW);

    // When
    PublicationPeriod period = starting(today, today, NOW);

    // Then
    assertThat(period.startsAt()).isEqualTo(NOW);
    assertThat(period.endsAt()).isEqualTo(Instant.parse("2026-06-10T22:00:00Z"));
    period.requireAvailable(NOW, null, List.of());
    period.requireAvailable(NOW, LIVE.getId(), List.of(LIVE));
  }

  @Test
  @DisplayName(
      "An immediate replacement fails when the live target is unconfirmed, changed or gone")
  void requiresTheExactLiveTarget() {
    // Given
    PublicationPeriod today = starting(JUNE_10, JUNE_10, NOW);
    UUID previousId = new UUID(0, 2);

    // When / Then
    assertThatThrownBy(() -> today.requireAvailable(NOW, null, List.of(LIVE)))
        .isInstanceOf(ReplacementConflict.class);
    assertThatThrownBy(() -> today.requireAvailable(NOW, previousId, List.of(LIVE)))
        .isInstanceOf(ReplacementConflict.class);
    assertThatThrownBy(() -> today.requireAvailable(NOW, LIVE.getId(), List.of()))
        .isInstanceOf(ReplacementConflict.class);
  }

  @Test
  @DisplayName("A correction keeps the original start even when it predates today")
  void preservesTheOriginalStart() {
    // Given
    Instant originalStart = Instant.parse("2026-06-07T10:00:00Z");

    // When
    PublicationPeriod period = PublicationPeriod.correcting(originalStart, JUNE_10, NOW);

    // Then
    assertThat(period.startsAt()).isEqualTo(originalStart);
    assertThat(period.endsAt()).isEqualTo(Instant.parse("2026-06-10T22:00:00Z"));
    assertThatThrownBy(() -> PublicationPeriod.correcting(originalStart, JUNE_10.minusDays(1), NOW))
        .isInstanceOf(InvalidAnnouncement.class);
  }

  @Test
  @DisplayName("A June 13 overlap takes priority over live confirmation in either row order")
  void reportsJune13OverlapBeforeConsideringLiveConfirmation() {
    // Given
    PublicationPeriod proposal = starting(JUNE_10, JUNE_10.plusDays(3), NOW);
    Booking scheduled = new Booking(new UUID(0, 3), Instant.parse("2026-06-12T22:00:00Z"));

    // When / Then
    assertThatThrownBy(() -> proposal.requireAvailable(NOW, null, List.of(LIVE, scheduled)))
        .isInstanceOf(ScheduleConflict.class);
    assertThatThrownBy(() -> proposal.requireAvailable(NOW, LIVE.getId(), List.of(scheduled, LIVE)))
        .isInstanceOf(ScheduleConflict.class);
    assertThatThrownBy(() -> proposal.requireAvailable(NOW, scheduled.getId(), List.of(scheduled)))
        .isInstanceOf(ScheduleConflict.class);
  }

  @Test
  @DisplayName("A future start cannot replace a live announcement")
  void rejectsFutureReplacement() {
    // Given
    PublicationPeriod future = starting(JUNE_10.plusDays(1), JUNE_10.plusDays(2), NOW);

    // When / Then
    assertThatThrownBy(() -> future.requireAvailable(NOW, LIVE.getId(), List.of(LIVE)))
        .isInstanceOf(ScheduleConflict.class);
    assertThatThrownBy(() -> future.requireAvailable(NOW, LIVE.getId(), List.of()))
        .isInstanceOf(ReplacementConflict.class);
  }

  @Value
  private static class Booking implements PublicationPeriod.Overlap {
    UUID id;
    Instant startsAt;
  }
}
