package com.blockout.collector.acquisition.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.blockout.collector.acquisition.application.SportingObservation.Failure;
import com.blockout.collector.acquisition.application.SportingObservation.ScoreNotation;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Calendar acquisition diagnostics")
class AcquisitionFailureTest {
  @ParameterizedTest(name = "{0} evidence")
  @CsvSource({
    "ACQUISITION, urn:blockout:acquisition:partial, unknown notation X/X",
    "INTEGRATION, https://example.invalid/private?token=synthetic-secret, private-provider-body"
  })
  @DisplayName("An evidence write failure keeps only the outcome for an unrecognized reason")
  void excludesResultTextAndUnknownUris(CollectionPhaseEnum phase, URI type, String reason) {
    // Given
    CollectionBackend.Result result =
        new CollectionBackend.Result(
            UUID.fromString("00000000-0000-4000-8000-000000000154"),
            CollectionStageEnum.CALENDAR,
            phase,
            1,
            Instant.parse("2026-10-21T08:00:00Z"),
            CollectionOutcomeEnum.PARTIAL,
            type,
            reason,
            2L,
            1L);

    // When / Then
    assertThat(AcquisitionFailure.logReason(result)).isEqualTo("partial");
  }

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
