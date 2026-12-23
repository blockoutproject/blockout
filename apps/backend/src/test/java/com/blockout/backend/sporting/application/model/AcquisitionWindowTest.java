package com.blockout.backend.sporting.application.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Provider-specific acquisition windows")
class AcquisitionWindowTest {
  private static final Instant NOW = Instant.parse("2026-10-24T22:30:00Z");

  @Test
  @DisplayName("Known starts on both boundaries remain in the configured LNV window")
  void usesCustomFastBounds() {
    // Given
    AcquisitionWindow window =
        new AcquisitionWindow(NOW, Duration.ofMinutes(30), Duration.ofHours(2));
    Instant earliest = Instant.parse("2026-10-24T20:30:00Z");
    Instant latest = Instant.parse("2026-10-24T23:00:00Z");

    // When / Then
    assertThat(window.fastFrom()).isEqualTo(earliest);
    assertThat(window.fastThrough()).isEqualTo(latest);
    assertThat(window.fastWindowEndsAt(earliest)).isEqualTo(NOW);
    assertThat(window.fastWindowEndsAt(latest)).isEqualTo(Instant.parse("2026-10-25T01:00:00Z"));
    assertThat(window.fastWindowEndsAt(earliest.minusSeconds(1))).isNull();
    assertThat(window.fastWindowEndsAt(latest.plusSeconds(1))).isNull();
    assertThat(window.fastWindowEndsAt(null)).isNull();
  }
}
