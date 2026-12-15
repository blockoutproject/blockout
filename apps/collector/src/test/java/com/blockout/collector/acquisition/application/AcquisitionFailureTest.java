package com.blockout.collector.acquisition.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.blockout.collector.acquisition.application.SportingObservation.Failure;
import com.blockout.collector.acquisition.application.SportingObservation.ScoreNotation;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Calendar acquisition diagnostics")
class AcquisitionFailureTest {
  @ParameterizedTest
  @ValueSource(
      strings = {
        "X/X extra",
        "private@example.invalid",
        "AB/CD",
        "X/X/X",
        "4/P",
        "3/FP",
        "X\nY",
        "X\tX",
        "É",
        "3/0",
        ""
      })
  @DisplayName("Discards unsafe notation before a failure can retain it")
  void excludesUnsafeNotation(String value) {
    Failure failure = Failure.invalidResult("TEST", ScoreNotation.parse(value));

    assertThat(failure.unknownNotation()).isNull();
    assertThat(AcquisitionFailure.calendarReason(List.of(failure)))
        .isEqualTo("urn:blockout:acquisition:invalid-result");
  }

  @Test
  @DisplayName("Only a blocking result failure can carry a notation")
  void confinesEvidenceToInvalidResults() {
    ScoreNotation token = ScoreNotation.parse("X/X");
    assertThat(Failure.invalidResult("TEST", token).toString()).doesNotContain("X/X");

    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new Failure(
                    "TEST", URI.create("urn:blockout:acquisition:invalid-date"), true, token));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new Failure(
                    "TEST", URI.create("urn:blockout:acquisition:invalid-result"), false, token));
  }

  @Test
  @DisplayName("Preserves the first category and samples distinct tokens in encounter order")
  void boundsUnknownNotations() {
    List<Failure> failures = new ArrayList<>();
    assertThat(AcquisitionFailure.calendarReason(failures)).isNull();
    failures.add(new Failure("TEST", URI.create("urn:blockout:acquisition:invalid-date")));
    for (String token : List.of("X", "X", "Y", "Z", "Q", "R", "Y")) {
      failures.add(Failure.invalidResult("TEST", ScoreNotation.parse(token)));
    }

    assertThat(AcquisitionFailure.calendarReason(failures))
        .isEqualTo("urn:blockout:acquisition:invalid-date (unknown notation X, Y, Z, Q, R)");
    failures.add(Failure.invalidResult("TEST", ScoreNotation.parse("V")));
    assertThat(AcquisitionFailure.calendarReason(failures))
        .isEqualTo("urn:blockout:acquisition:invalid-date (unknown notation X, Y, Z, Q, R, ...)");
    assertThat(failures).hasSize(9);
  }
}
