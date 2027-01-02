package com.blockout.backend.sporting.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.collection.application.service.AdmitCollectionCycle;
import com.blockout.backend.collection.application.service.RegisterCollectorRuntime;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.MatchFactsInternalRequest;
import com.blockout.backend.generated.ingestion.model.MatchResultInternalRequest;
import com.blockout.backend.generated.ingestion.model.ResultStateEnum;
import com.blockout.backend.sporting.application.model.CalendarObservation;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.ObservationOutcome;
import com.blockout.backend.sporting.application.model.TeamCandidate;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import com.blockout.backend.sporting.ingestion.AcceptCalendar;
import com.blockout.backend.sporting.ingestion.SportingIngestion;
import com.blockout.backend.sporting.support.SportingIdentityFixture;
import com.blockout.backend.sporting.support.SportingIngestionFixture;
import com.blockout.backend.sporting.support.SportingIngestionFixture.Scope;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Exercises accepted schedules through the generated anonymous GET and migrated PostgreSQL. */
@SpringBootTest
@AutoConfigureMockMvc
@Import({PostgresTestConfiguration.class, SportingIdentityFixture.class})
@DisplayName("Public match detail")
class MatchDetailIntegrationTest {
  private static final Instant OBSERVED = Instant.parse("2026-10-20T12:00:00Z");
  @Autowired private SportingIngestion ingestion;
  @Autowired private PostgreSQLContainer database;
  @Autowired private JdbcTemplate sql;
  @Autowired private AcceptCalendar calendars;
  @Autowired private SportingObservationMapper observations;
  @Autowired private ChangeCollectionSeasons seasons;
  @Autowired private SportingIdentityFixture identities;
  @Autowired private AdmitCollectionCycle cycles;
  @Autowired private RegisterCollectorRuntime runtimes;
  @Autowired private MockMvc mvc;

  @ParameterizedTest(name = "{0} in {1}")
  @CsvSource({
    "FFVB, Europe/Berlin, 2026-10-24T16:30:00Z, https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php",
    "LNV, Europe/London, 2026-10-24T17:30:00Z, https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=1"
  })
  @DisplayName("Reads the resolved source time and calendar for a match without documents")
  void readsDatedMatchWithoutDocuments(
      CollectionProviderEnum provider, String zone, String start, String calendar)
      throws Exception {
    // Given
    Scope scope = admit(provider);
    UUID matchId =
        acceptMatch(
            scope, provider, new MatchFactsInternalRequest()._localTime("18:30").timeZone(zone));

    // When / Then
    mvc.perform(get("/matches/{id}", matchId))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.match.id").value(matchId.toString()))
        .andExpect(jsonPath("$.match.schedule.localDate").value("2026-10-24"))
        .andExpect(jsonPath("$.match.schedule.instant").value(start))
        .andExpect(jsonPath("$.match.schedule.timeZone").value(zone))
        .andExpect(jsonPath("$.match.schedule.observedAt").value(OBSERVED.toString()))
        .andExpect(jsonPath("$.officialCalendarUrl").value(calendar))
        .andExpect(jsonPath("$.documents").isArray())
        .andExpect(jsonPath("$.documents").isEmpty())
        .andExpect(jsonPath("$.match.result").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.streamUrl").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.streamContributionId").doesNotHaveJsonPath());
  }

  @ParameterizedTest(name = "{0}, {1}")
  @CsvSource({
    "FFVB, UNCONFIRMED, final, true",
    "LNV, UNCONFIRMED, unconfirmed, false",
    "LNV, FINAL, final, false"
  })
  @DisplayName("Only FFVB awards set points for an administrative verdict without published points")
  void readsAdministrativeResult(
      CollectionProviderEnum provider, ResultStateEnum submitted, String state, boolean awarded)
      throws Exception {
    // Given
    Scope scope = admit(provider);
    MatchResultInternalRequest score =
        new MatchResultInternalRequest(submitted).specialLabel("3/F");
    UUID matchId = acceptMatch(scope, provider, new MatchFactsInternalRequest().result(score));

    // When
    ResultActions detail = mvc.perform(get("/matches/{id}", matchId));

    // Then
    detail
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.match.result.state").value(state))
        .andExpect(jsonPath("$.match.result.specialLabel").value("3/F"));
    if (awarded) {
      detail
          .andExpect(jsonPath("$.sets.observedAt").value(OBSERVED.toString()))
          .andExpect(jsonPath("$.sets.items[*].home").value(contains(25, 25, 25)))
          .andExpect(jsonPath("$.sets.items[*].away").value(contains(0, 0, 0)));
    } else {
      detail.andExpect(jsonPath("$.sets").doesNotHaveJsonPath());
    }
    assertThat(
            sql.queryForObject(
                "SELECT COUNT(*) FROM sporting_match_set WHERE match_id = ?", Long.class, matchId))
        .isZero();
  }

  @Test
  @DisplayName(
      "An invalid professional stream update preserves only the previous link and its freshness")
  void readsProfessionalStream() throws Exception {
    // Given
    Scope scope = admit(CollectionProviderEnum.LNV);
    URI usable = URI.create("https://stream.example.invalid:65535/match");
    UUID matchId =
        acceptMatch(
            scope,
            CollectionProviderEnum.LNV,
            new MatchFactsInternalRequest().professionalStreamUrl(usable));

    // When
    ingestion.detail(
        new MatchObservation(
            matchId,
            new MatchObservation.Context(scope.cycle().id(), 2, OBSERVED.plusSeconds(60), null),
            observations.toFacts(
                new MatchFactsInternalRequest()
                    .venueName("New venue")
                    .professionalStreamUrl(
                        URI.create("https://stream.example.invalid:65536/match")))));

    // Then
    mvc.perform(get("/matches/{id}", matchId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.venueName").value("New venue"))
        .andExpect(jsonPath("$.streamUrl").value(usable.toString()))
        .andExpect(jsonPath("$.streamContributionId").doesNotHaveJsonPath());
    assertThat(
            sql.queryForObject(
                    "SELECT stream_observed_at FROM sporting_match WHERE id=?",
                    Timestamp.class,
                    matchId)
                .toInstant())
        .isEqualTo(OBSERVED);

    // When
    ingestion.detail(
        new MatchObservation(
            matchId,
            new MatchObservation.Context(scope.cycle().id(), 3, OBSERVED.plusSeconds(120), null),
            observations.toFacts(new MatchFactsInternalRequest().professionalStreamUrl(null))));

    // Then
    mvc.perform(get("/matches/{id}", matchId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.streamUrl").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.streamContributionId").doesNotHaveJsonPath());
  }

  @Test
  @DisplayName("A bad detail port refuses only its match and prevents absence reconciliation")
  void isolatesInvalidDetailPort() throws Exception {
    // Given
    Scope scope = admit(CollectionProviderEnum.LNV);
    String body =
        """
        {"context":{"cycleId":"%s","readOrdinal":1,"observedAt":"%s"},
         "complete":true,"contextSlots":[],"failures":[],"matches":[
          {"nativeMatchReference":"M1","home":{"nativeTeamReference":"T1","sourceName":"Home"},
           "away":{"nativeTeamReference":"T2","sourceName":"Away"},"facts":{"localDate":"2026-10-24"}},
          {"nativeMatchReference":"M2","detailUrl":"https://sport.example.invalid:65536/match",
           "home":{"nativeTeamReference":"T2","sourceName":"Away"},
           "away":{"nativeTeamReference":"T1","sourceName":"Home"},"facts":{"localDate":"2026-10-25"}}]}
        """
            .formatted(scope.cycle().id(), OBSERVED);

    // When / Then
    mvc.perform(
            post("/ingestion/pools/{poolId}/calendar-observations", scope.pool())
                .with(
                    jwt()
                        .jwt(token -> token.claim("azp", "collector-test"))
                        .authorities(new SimpleGrantedAuthority("SCOPE_sporting:ingest")))
                .contentType("application/json")
                .content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.outcomes[0].outcome").value("accepted"))
        .andExpect(jsonPath("$.outcomes[1].outcome").value("rejected"))
        .andExpect(jsonPath("$.absenceReconciled").value(false));
    assertThat(
            sql.queryForList(
                "SELECT reference FROM sporting_match WHERE pool_id=?", String.class, scope.pool()))
        .containsExactly("M1");
  }

  private Scope admit(CollectionProviderEnum provider) throws Exception {
    SportingIngestionFixture.reset(database);
    return SportingIngestionFixture.admit(sql, seasons, identities, cycles, runtimes, provider);
  }

  private UUID acceptMatch(
      Scope scope, CollectionProviderEnum provider, MatchFactsInternalRequest facts) {
    TeamCandidate home =
        provider == CollectionProviderEnum.FFVB
            ? new TeamCandidate(null, "Home", "00259", null)
            : new TeamCandidate("PRO-HOME", "Home", null, null);
    TeamCandidate away =
        provider == CollectionProviderEnum.FFVB
            ? new TeamCandidate(null, "Away", "00260", null)
            : new TeamCandidate("PRO-AWAY", "Away", null, null);
    MatchObservation.Facts schedule =
        observations.toFacts(facts._localDate(LocalDate.of(2026, 10, 24)));
    ObservationOutcome match =
        calendars
            .accept(
                scope.pool(),
                new CalendarObservation(
                    new MatchObservation.Context(scope.cycle().id(), 1, OBSERVED, null),
                    true,
                    List.of(new CalendarObservation.Match("DETAIL259", home, away, schedule, null)),
                    List.of(),
                    List.of()))
            .outcomes()
            .getFirst();
    assertThat(match.resourceId()).isNotNull();

    return match.resourceId();
  }
}
