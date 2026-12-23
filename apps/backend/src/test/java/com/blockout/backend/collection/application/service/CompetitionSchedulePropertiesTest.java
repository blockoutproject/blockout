package com.blockout.backend.collection.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;

@DisplayName("Backend competition schedules from application YAML")
class CompetitionSchedulePropertiesTest {
  private final ApplicationContextRunner context =
      new ApplicationContextRunner()
          .withInitializer(new ScheduleTestInitializer())
          .withUserConfiguration(CollectionCadence.class);

  @Test
  @DisplayName("Non-nested FFVB minute intervals are independent from LNV quiet hours")
  void bindsProviderOverrides() {
    // Given
    ApplicationContextRunner configured =
        withEnvironment(
            Map.of(
                "BLOCKOUT_COLLECTION_SCHEDULES_FFVB_FAST", "3m",
                "BLOCKOUT_COLLECTION_SCHEDULES_FFVB_ACTIVE", "7m",
                "BLOCKOUT_COLLECTION_SCHEDULES_LNV_HOURS_AFTER", "3h",
                "BLOCKOUT_COLLECTION_SCHEDULES_LNV_HOURS_QUIETSTART", "22:30",
                "BLOCKOUT_COLLECTION_SCHEDULES_LNV_HOURS_QUIETEND", "03:30"));
    Instant now = Instant.parse("2026-10-25T01:00:00Z");

    // When
    configured.run(
        application -> {
          CompetitionScheduleProperties properties =
              application.getBean(CompetitionScheduleProperties.class);

          // Then
          assertThat(properties.ffvb().fast()).isEqualTo(Duration.ofMinutes(3));
          assertThat(properties.ffvb().active()).isEqualTo(Duration.ofMinutes(7));
          assertThat(properties.ffvb().window(now).fastThrough())
              .isEqualTo(now.plus(Duration.ofMinutes(30)));
          assertThat(properties.ffvb().window(now).fastFrom())
              .isEqualTo(now.minus(Duration.ofHours(5)));
          assertThat(properties.lnv().window(now).fastFrom())
              .isEqualTo(now.minus(Duration.ofHours(3)));
          assertThat(properties.lnv().hours().quietAt(now)).isTrue();
          assertThat(properties.lnv().fast()).isEqualTo(Duration.ofMinutes(5));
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

  @ParameterizedTest(name = "invalid {0}")
  @ValueSource(
      strings = {
        "lnv.hours.zone=Invalid/Place",
        "lnv.hours.zone=+03:00",
        "lnv.hours.zone=",
        "lnv.hours.quiet-start=06:00",
        "lnv.hours.quiet-end=25:30",
        "lnv.hours.before=-1h",
        "ffvb.fast=0s",
        "ffvb.active=70s",
        "ffvb.fast-until=45m",
        "ffvb.active-until=180m",
        "ffvb.empty=0m",
        "ffvb.monitoring=-1m",
        "lnv.fast=0s",
        "lnv.day=10m1s",
        "lnv.details=2m",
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
