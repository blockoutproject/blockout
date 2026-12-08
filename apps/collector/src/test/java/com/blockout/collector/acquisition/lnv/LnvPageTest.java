package com.blockout.collector.acquisition.lnv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.collector.acquisition.application.SportingObservation;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("LNV rendered clock input")
class LnvPageTest {
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu");

  @ParameterizedTest
  @ValueSource(strings = {" - ", " \t-\n "})
  @DisplayName("Reads the published clock across supported date separators")
  void readsClockAcrossSupportedSeparators(String separator) {
    // Given
    String rendered = "17/10/2026" + separator + "20:30";

    // When
    SportingObservation.Facts time = LnvPage.time(rendered, DATE);

    // Then
    assertThat(time.localDate().get()).isEqualTo(LocalDate.of(2026, 10, 17));
    assertThat(time.localTime().get()).isEqualTo("22:30");
  }

  @Test
  @Timeout(3)
  @DisplayName("A long whitespace run without a separator is refused without repeated rescanning")
  void rejectsLongMalformedClock() {
    // Given: bounded provider input can contain a long run that is not followed by the delimiter.
    String rendered = "17/10/2026" + " ".repeat(150_000) + "invalid";

    // When / Then
    assertThatThrownBy(() -> LnvPage.time(rendered, DATE))
        .isInstanceOf(LnvAcquisitionException.class);
  }
}
