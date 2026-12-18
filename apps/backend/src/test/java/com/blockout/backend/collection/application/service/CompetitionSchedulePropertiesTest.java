package com.blockout.backend.collection.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;

@DisplayName("Backend competition schedules from application YAML")
class CompetitionSchedulePropertiesTest {
  private final ApplicationContextRunner context =
      new ApplicationContextRunner()
          .withInitializer(new ConfigDataApplicationContextInitializer())
          .withUserConfiguration(CollectionCadence.class);

  @ParameterizedTest(name = "{0} stable FFVB and {1} LNV opportunities, previous intervals = {2}")
  @CsvSource({"22,44,false", "48,48,true"})
  @DisplayName("One Paris day preserves active and fast opportunities while stable reads slow down")
  void comparesEquivalentDays(long stable, long ordinary, boolean previous) {
    // Given
    Instant midnight = Instant.parse("2026-10-22T22:00:00Z");
    Target ffvb =
        Target.builder()
            .kind(CollectionTargetKindEnum.CALENDAR)
            .provider(CollectionProviderEnum.FFVB)
            .url("https://example.invalid/calendar")
            .lastAttemptAt(midnight.minusSeconds(300))
            .build();
    Target lnv = ffvb.toBuilder().provider(CollectionProviderEnum.LNV).build();
    ApplicationContextRunner configured =
        previous
            ? withEnvironment(
                Map.of(
                    "BLOCKOUT_COLLECTION_SCHEDULES_FFVB_STABLE", "30m",
                    "BLOCKOUT_COLLECTION_SCHEDULES_FFVB_QUIET", "30m",
                    "BLOCKOUT_COLLECTION_SCHEDULES_LNV_QUIET", "30m"))
            : context;

    // When
    configured.run(
        application -> {
          CollectionCadence cadence = application.getBean(CollectionCadence.class);

          // Then
          assertThat(countDay(cadence, midnight, ffvb, true)).isEqualTo(stable);
          assertThat(countDay(cadence, midnight, ffvb, false)).isEqualTo(48);
          assertThat(countDay(cadence, midnight, lnv, false)).isEqualTo(ordinary);
          for (Target calendar : new Target[] {ffvb, lnv}) {
            Target discovery =
                calendar.toBuilder().kind(CollectionTargetKindEnum.DISCOVERY).build();
            assertThat(countDay(cadence, midnight, discovery, false)).isEqualTo(48);
            Instant start = midnight.plus(Duration.ofHours(3));
            Instant end = start.plus(Duration.ofHours(4));
            for (int minute = -60; minute <= 240; minute += 5) {
              Instant now = start.plusSeconds(minute * 60L);
              assertThat(cadence.window(calendar.provider(), now).fastWindowEndsAt(start))
                  .isEqualTo(end);
              assertThat(
                      cadence.due(calendar.toBuilder().fastWindowEndsAt(end).build(), now, false))
                  .isTrue();
            }
          }
        });
  }

  private long countDay(
      CollectionCadence cadence, Instant midnight, Target target, boolean stable) {
    return IntStream.range(0, 288)
        .filter(tick -> cadence.due(target, midnight.plusSeconds(300L * tick), stable))
        .count();
  }

  @Test
  @DisplayName(
      "An overnight Sao Paulo policy changes FFVB's date and intervals independently of LNV")
  void bindsProviderOverrides() {
    // Given
    ApplicationContextRunner configured =
        withEnvironment(
            Map.of(
                "BLOCKOUT_COLLECTION_SCHEDULES_FFVB_HOURS_ZONE", "America/Sao_Paulo",
                "BLOCKOUT_COLLECTION_SCHEDULES_FFVB_HOURS_QUIETSTART", "22:30",
                "BLOCKOUT_COLLECTION_SCHEDULES_FFVB_HOURS_QUIETEND", "03:30",
                "BLOCKOUT_COLLECTION_SCHEDULES_FFVB_HOURS_BEFORE", "2h",
                "BLOCKOUT_COLLECTION_SCHEDULES_FFVB_FAST", "10m",
                "BLOCKOUT_COLLECTION_SCHEDULES_LNV_HOURS_AFTER", "3h"));
    Instant start = Instant.parse("2026-10-25T01:30:00Z");
    Instant end = Instant.parse("2026-10-25T06:30:00Z");
    Target calendar =
        Target.builder()
            .kind(CollectionTargetKindEnum.CALENDAR)
            .url("https://example.invalid/calendar")
            .build();

    // When
    configured.run(
        application -> {
          CompetitionScheduleProperties properties =
              application.getBean(CompetitionScheduleProperties.class);
          CompetitionSchedule ffvb = properties.ffvb();
          CompetitionSchedule lnv = properties.lnv();

          // Then
          assertThat(ffvb.window(start).protectedDate()).isEqualTo(LocalDate.of(2026, 10, 24));
          assertThat(ffvb.window(start).fastThrough()).isEqualTo(start.plus(Duration.ofHours(2)));
          assertThat(lnv.window(start).fastThrough()).isEqualTo(start.plus(Duration.ofHours(1)));
          assertThat(lnv.window(start).fastFrom()).isEqualTo(start.minus(Duration.ofHours(3)));
          assertThat(ffvb.opportunity(calendar, start.minusSeconds(1), true).interval())
              .isEqualTo(Duration.ofHours(1));
          assertThat(ffvb.opportunity(calendar, start, true).interval())
              .isEqualTo(Duration.ofHours(2));
          assertThat(ffvb.opportunity(calendar, end.minusSeconds(1), true).interval())
              .isEqualTo(Duration.ofHours(2));
          assertThat(ffvb.opportunity(calendar, end, true).interval())
              .isEqualTo(Duration.ofHours(1));
          Target fast = calendar.toBuilder().fastWindowEndsAt(end).build();
          assertThat(ffvb.opportunity(fast, start, false).interval())
              .isEqualTo(Duration.ofMinutes(10));
          assertThat(lnv.opportunity(fast, start, false).interval())
              .isEqualTo(Duration.ofMinutes(5));
        });
  }

  private ApplicationContextRunner withEnvironment(Map<String, Object> values) {
    return context.withInitializer(
        application ->
            application
                .getEnvironment()
                .getPropertySources()
                .addFirst(new SystemEnvironmentPropertySource("systemEnvironment", values)));
  }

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
  void followsDaylightSaving(Instant now, boolean quiet) {
    // Given
    Target table =
        Target.builder()
            .kind(CollectionTargetKindEnum.STANDINGS)
            .url("https://example.invalid/table")
            .build();

    // When
    context.run(
        application -> {
          CompetitionScheduleProperties properties =
              application.getBean(CompetitionScheduleProperties.class);

          // Then
          assertThat(properties.ffvb().opportunity(table, now, true).interval())
              .isEqualTo(Duration.ofHours(quiet ? 2 : 1));
          assertThat(properties.lnv().opportunity(table, now, false).interval())
              .isEqualTo(Duration.ofMinutes(quiet ? 60 : 30));
        });
  }

  @ParameterizedTest(name = "invalid {0}")
  @ValueSource(
      strings = {
        "ffvb.hours.zone=Invalid/Place",
        "lnv.hours.zone=+03:00",
        "ffvb.hours.zone=",
        "lnv.hours.quiet-start=06:00",
        "ffvb.hours.quiet-end=25:30",
        "ffvb.hours.before=-1h",
        "ffvb.recent=0s",
        "ffvb.proximity=",
        "ffvb.active=7m",
        "ffvb.quiet=4h",
        "lnv.fast=0s",
        "lnv.day=10m1s",
        "lnv.details=2m",
        "ffvb.fast=20m",
        "lnv.unknown=30m"
      })
  @DisplayName("Invalid or misspelled provider settings prevent startup")
  void rejectsInvalidSettings(String setting) {
    // Given
    ApplicationContextRunner invalid =
        context.withPropertyValues("blockout.collection.schedules." + setting);

    // When / Then
    invalid.run(application -> assertThat(application).hasFailed());
  }
}
