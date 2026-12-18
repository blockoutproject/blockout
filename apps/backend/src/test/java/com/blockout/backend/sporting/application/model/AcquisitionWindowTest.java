package com.blockout.backend.sporting.application.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Provider-specific acquisition windows")
class AcquisitionWindowTest {
  private static final Instant NOW = Instant.parse("2026-10-24T22:30:00Z");

  @Test
  @DisplayName("A shorter proximity interval never truncates the fast window")
  void usesCustomFastBounds() {
    // Given
    AcquisitionWindow window =
        new AcquisitionWindow(
            NOW,
            ZoneId.of("Europe/Paris"),
            Duration.ofMinutes(30),
            Duration.ofHours(2),
            Duration.ofMinutes(15),
            Duration.ofHours(1));
    Instant earliest = Instant.parse("2026-10-24T20:30:00Z");
    Instant latest = Instant.parse("2026-10-24T23:00:00Z");

    // When / Then
    assertThat(window.earliestStart()).isEqualTo(earliest);
    assertThat(window.latestStart()).isEqualTo(latest);
    assertThat(window.fastWindowEndsAt(earliest)).isEqualTo(NOW);
    assertThat(window.fastWindowEndsAt(latest)).isEqualTo(Instant.parse("2026-10-25T01:00:00Z"));
    assertThat(window.fastWindowEndsAt(earliest.minusSeconds(1))).isNull();
    assertThat(window.fastWindowEndsAt(latest.plusSeconds(1))).isNull();
  }

  @Test
  @DisplayName("Match proximity and protection after a change have independent durations")
  void separatesProximityFromRecentChanges() {
    // Given
    AcquisitionWindow window =
        new AcquisitionWindow(
            NOW,
            ZoneId.of("America/Sao_Paulo"),
            Duration.ofHours(1),
            Duration.ofHours(2),
            Duration.ofHours(6),
            Duration.ofHours(3));
    Instant threshold = Instant.parse("2026-10-24T19:30:00Z");

    // When / Then
    assertThat(window.protectedDate()).isEqualTo(LocalDate.of(2026, 10, 24));
    assertThat(window.earliestStart()).isEqualTo(Instant.parse("2026-10-24T16:30:00Z"));
    assertThat(window.latestStart()).isEqualTo(Instant.parse("2026-10-25T04:30:00Z"));
    assertThat(window.quietWindowEligible(false, threshold.plusSeconds(1))).isFalse();
    assertThat(window.quietWindowEligible(false, threshold)).isTrue();
    assertThat(window.quietWindowEligible(true, threshold)).isFalse();
  }
}
