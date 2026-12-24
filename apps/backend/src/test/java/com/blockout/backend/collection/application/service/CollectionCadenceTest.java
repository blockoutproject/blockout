package com.blockout.backend.collection.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import java.time.Duration;
import java.time.Instant;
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
    boolean samePeriod = cadence.due(target, tick.plusSeconds(seconds - 1));
    boolean nextPeriod = cadence.due(target, tick.plusSeconds(seconds));
    boolean delayedAdmission = cadence.due(target, tick.plusSeconds(seconds + 1));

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
    boolean delayedPoll = cadence.due(target, Instant.parse("2026-10-24T09:05:00Z"));
    boolean nextOpportunity = cadence.due(target, Instant.parse(nextScheduledAt));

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
    boolean beforeDelay = cadence.due(target, tick.plusSeconds(seconds));
    boolean atDelay = cadence.due(target, tick.plusSeconds(seconds + 1));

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
    boolean eligible = cadence.due(target, now);

    // Then
    assertThat(eligible).isTrue();
  }
}
