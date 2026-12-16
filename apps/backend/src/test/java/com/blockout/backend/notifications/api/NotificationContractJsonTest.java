package com.blockout.backend.notifications.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.backend.config.HttpConfiguration;
import com.blockout.backend.generated.mobile.model.CalendarCategoryEnum;
import com.blockout.backend.generated.mobile.model.MatchResultResponse;
import com.blockout.backend.generated.mobile.model.MatchScheduleResponse;
import com.blockout.backend.generated.mobile.model.MatchSummaryResponse;
import com.blockout.backend.generated.mobile.model.NotificationFamilyEnum;
import com.blockout.backend.generated.mobile.model.NotificationResponse;
import com.blockout.backend.generated.mobile.model.PoolSummaryResponse;
import com.blockout.backend.generated.mobile.model.ResultStateEnum;
import com.blockout.backend.generated.mobile.model.SportingClassificationResponse;
import com.blockout.backend.generated.mobile.model.SportingDivisionResponse;
import com.blockout.backend.generated.mobile.model.SportingIdentityResponse;
import com.blockout.backend.generated.mobile.model.SportingSeasonResponse;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Exercises configured Jackson precision and sporting absences without servlet or persistence. */
@JsonTest
@Import(HttpConfiguration.class)
@DisplayName("Notification generated JSON contract")
class NotificationContractJsonTest {
  @Autowired private JsonMapper json;

  @Test
  @DisplayName("Preserves original microseconds and meaningful sporting absences")
  void preservesSportingPresence() {
    // Given
    UUID id = UUID.fromString("00000000-0000-4000-8000-000000000237");
    NotificationResponse entry = result(id);
    entry.putAdditionalProperty("future", true);
    entry.getMatch().putAdditionalProperty("future", true);

    // When
    JsonNode encoded = json.readTree(json.writeValueAsString(entry));

    // Then
    assertThat(encoded.path("family").asString()).isEqualTo("result");
    assertThat(encoded.path("id").asString()).isEqualTo(id.toString());
    assertThat(encoded.path("createdAt").asString()).isEqualTo("2026-10-24T01:02:03.123456Z");
    assertThat(encoded.at("/match/result/homeSets").isMissingNode()).isTrue();
    assertThat(encoded.at("/match/schedule/instant").isMissingNode()).isTrue();
    assertThat(encoded.at("/match/schedule/localDate").asString()).isEqualTo("2026-10-24");
    assertThat(encoded.at("/division/gradient").isNull()).isTrue();
    assertThat(encoded.path("future").asBoolean()).isTrue();
    assertThat(encoded.at("/match/future").asBoolean()).isTrue();
  }

  private static NotificationResponse result(UUID id) {
    OffsetDateTime created = OffsetDateTime.parse("2026-10-24T01:02:03.123456Z");
    MatchSummaryResponse match =
        new MatchSummaryResponse(
                id,
                new PoolSummaryResponse(
                    new SportingIdentityResponse(id, "Pool"),
                    new SportingSeasonResponse(id, "2026-2027", 2026L),
                    new SportingClassificationResponse()),
                new SportingIdentityResponse(id, "Home"),
                new SportingIdentityResponse(id, "Away"),
                new MatchScheduleResponse(LocalDate.of(2026, 10, 24), created)
                    .timeZone("Europe/Paris"),
                CalendarCategoryEnum.COMPLETED)
            .result(
                new MatchResultResponse(ResultStateEnum.FINAL, created).specialLabel("Forfait"));
    return new NotificationResponse(
        id,
        created,
        NotificationFamilyEnum.RESULT,
        false,
        "Le résultat est disponible",
        match,
        new SportingDivisionResponse(id, "Division", "#112233", null));
  }
}
