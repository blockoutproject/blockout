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
  private static final Booking LIVE = new Booking(UUID.randomUUID(), NOW.minusSeconds(30));

  @Test
  void usesParisMidnightsForAdjacentBookingsAndLeavesJune14Free() {
    Instant earlier = Instant.parse("2026-06-01T10:00:00Z");
    PublicationPeriod first = starting(JUNE_10, JUNE_10.plusDays(2), earlier);
    PublicationPeriod second = starting(JUNE_10.plusDays(3), JUNE_10.plusDays(3), earlier);
    PublicationPeriod third = starting(JUNE_10.plusDays(5), JUNE_10.plusDays(6), earlier);

    assertThat(first.startsAt()).isEqualTo(Instant.parse("2026-06-09T22:00:00Z"));
    assertThat(first.endsAt())
        .isEqualTo(second.startsAt())
        .isEqualTo(Instant.parse("2026-06-12T22:00:00Z"));
    assertThat(second.endsAt()).isEqualTo(Instant.parse("2026-06-13T22:00:00Z"));
    assertThat(third.startsAt()).isEqualTo(Instant.parse("2026-06-14T22:00:00Z"));
    assertThat(third.endsAt()).isEqualTo(Instant.parse("2026-06-16T22:00:00Z"));
  }

  @ParameterizedTest
  @CsvSource({"2026-03-29,23", "2026-10-25,25"})
  void honorsTheLengthOfTheSelectedParisDay(LocalDate day, long hours) {
    PublicationPeriod period = starting(day, day, Instant.parse("2026-01-01T12:00:00Z"));

    assertThat(Duration.between(period.startsAt(), period.endsAt()))
        .isEqualTo(Duration.ofHours(hours));
  }

  @Test
  void rejectsPastReversedAndIncompleteDates() {
    assertThatThrownBy(() -> starting(JUNE_10.minusDays(1), JUNE_10, NOW))
        .isInstanceOf(InvalidAnnouncement.class);
    assertThatThrownBy(() -> starting(JUNE_10.plusDays(1), JUNE_10, NOW))
        .isInstanceOf(InvalidAnnouncement.class);
    assertThatThrownBy(() -> starting(null, JUNE_10, NOW)).isInstanceOf(InvalidAnnouncement.class);
    assertThatThrownBy(() -> starting(JUNE_10, null, NOW)).isInstanceOf(InvalidAnnouncement.class);
  }

  @Test
  void startsTodayAtAcceptanceAndRequiresTheExactLiveTarget() {
    PublicationPeriod today = starting(JUNE_10, JUNE_10, NOW);

    assertThat(today.startsAt()).isEqualTo(NOW);
    assertThat(today.endsAt()).isEqualTo(Instant.parse("2026-06-10T22:00:00Z"));
    today.requireAvailable(NOW, null, List.of());
    today.requireAvailable(NOW, LIVE.getId(), List.of(LIVE));
    assertThatThrownBy(() -> today.requireAvailable(NOW, null, List.of(LIVE)))
        .isInstanceOf(ReplacementConflict.class);
    assertThatThrownBy(() -> today.requireAvailable(NOW, UUID.randomUUID(), List.of(LIVE)))
        .isInstanceOf(ReplacementConflict.class);
    assertThatThrownBy(() -> today.requireAvailable(NOW, LIVE.getId(), List.of()))
        .isInstanceOf(ReplacementConflict.class);
  }

  @Test
  void reportsJune13OverlapBeforeConsideringLiveConfirmation() {
    PublicationPeriod proposal = starting(JUNE_10, JUNE_10.plusDays(3), NOW);
    Booking scheduled = new Booking(UUID.randomUUID(), Instant.parse("2026-06-12T22:00:00Z"));

    assertThatThrownBy(() -> proposal.requireAvailable(NOW, null, List.of(LIVE, scheduled)))
        .isInstanceOf(ScheduleConflict.class);
    assertThatThrownBy(() -> proposal.requireAvailable(NOW, LIVE.getId(), List.of(scheduled, LIVE)))
        .isInstanceOf(ScheduleConflict.class);
    assertThatThrownBy(() -> proposal.requireAvailable(NOW, scheduled.getId(), List.of(scheduled)))
        .isInstanceOf(ScheduleConflict.class);
    starting(JUNE_10, JUNE_10.plusDays(2), NOW).requireAvailable(NOW, LIVE.getId(), List.of(LIVE));
  }

  @Test
  void aFutureStartCannotReplaceALiveAnnouncement() {
    PublicationPeriod future = starting(JUNE_10.plusDays(1), JUNE_10.plusDays(2), NOW);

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
