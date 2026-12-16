package com.blockout.backend.sporting.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.backend.generated.mobile.model.CalendarCategoryEnum;
import com.blockout.backend.sporting.application.ConsultationRequest.CalendarRequest;
import com.blockout.backend.sporting.application.model.SportingVisibility.Kind;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Pure calendar selector invariants shared by HTTP and application callers. */
@DisplayName("Calendar request selectors")
class ConsultationRequestTest {
  private static final UUID ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

  @ParameterizedTest(name = "{0}, season supplied: {1}")
  @CsvSource({"CLUB,false", "TEAM,true", "POOL,true", "MATCH,false"})
  @DisplayName("Rejects a calendar selector with an unsupported resource or season")
  void rejectsInvalidSelector(Kind kind, boolean withSeason) {
    // Given
    UUID season = withSeason ? ID : null;
    ZoneId groupingZone = ZoneId.of("Europe/Paris");

    // When / Then
    assertThatThrownBy(
            () ->
                new CalendarRequest(
                    kind, ID, season, CalendarCategoryEnum.UPCOMING, groupingZone, null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
