package com.blockout.backend.sporting.application;

import static com.blockout.backend.sporting.support.SportingIngestionFixture.candidate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.blockout.backend.collection.application.service.AdmitCollectionCycle;
import com.blockout.backend.collection.application.service.RegisterCollectorRuntime;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.MatchFactsInternalRequest;
import com.blockout.backend.generated.ingestion.model.MatchResultInternalRequest;
import com.blockout.backend.generated.ingestion.model.MatchSetScoreInternalRequest;
import com.blockout.backend.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.ResultStateEnum;
import com.blockout.backend.sporting.api.SportingObservationMapper;
import com.blockout.backend.sporting.application.model.CalendarObservation;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.ObservationOutcome;
import com.blockout.backend.sporting.application.model.TeamCandidate;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import com.blockout.backend.sporting.ingestion.AcceptCalendar;
import com.blockout.backend.sporting.ingestion.SportingIngestion;
import com.blockout.backend.sporting.support.SportingIdentityFixture;
import com.blockout.backend.sporting.support.SportingIngestionFixture;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Real calendar/result producer, public-link reads and announcement allocation on PostgreSQL. */
@Import({PostgresTestConfiguration.class, SportingIdentityFixture.class})
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Result producer announcement integration")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ResultAnnouncementIntegrationTest {
  @Autowired private PostgreSQLContainer database;
  @Autowired private JdbcTemplate sql;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private ChangeCollectionSeasons seasons;
  @Autowired private SportingIdentityFixture identities;
  @Autowired private AdmitCollectionCycle cycles;
  @Autowired private RegisterCollectorRuntime runtimes;
  @Autowired private AcceptCalendar calendars;
  @Autowired private SportingIngestion ingestion;
  @Autowired private SportingObservationMapper mapper;
  private SportingIngestionFixture.Scope scope;

  @BeforeEach
  void reset() throws Exception {
    SportingIngestionFixture.reset(database);
  }

  @ParameterizedTest
  @EnumSource(CollectionProviderEnum.class)
  @DisplayName("Commits a provisional score during an F08 outage and preserves its final allowance")
  void acceptsProvisionalWithoutConsumingResult(CollectionProviderEnum provider)
      throws SQLException {
    // Given
    scope = SportingIngestionFixture.admit(sql, seasons, identities, cycles, runtimes, provider);
    CalendarObservation.Match scheduled =
        scheduledMatch(provider, "M1", LocalDate.of(2026, 10, 24));
    UUID matchId =
        calendars.accept(scope.pool(), calendar(1, scheduled)).outcomes().getFirst().resourceId();
    CalendarObservation provisional =
        calendar(
            2,
            withFacts(
                scheduled,
                new MatchFactsInternalRequest()
                    .result(
                        new MatchResultInternalRequest(ResultStateEnum.PROVISIONAL)
                            .homeSets(3)
                            .awaySets(1))));
    contributionReadAvailable(false);

    // When
    ObservationOutcome.Calendar outcome;
    try {
      outcome = calendars.accept(scope.pool(), provisional);
    } finally {
      contributionReadAvailable(true);
    }

    // Then
    assertThat(outcome.acceptedCount()).isEqualTo(1);
    assertThat(outcome.outcomes().getFirst().finalResultChanged()).isFalse();
    assertThat(outcome.absenceReconciled()).isTrue();
    assertThat(
            sql.queryForMap(
                "SELECT result_state, home_sets, away_sets FROM sporting_match WHERE id=?",
                matchId))
        .containsEntry("result_state", "PROVISIONAL")
        .containsEntry("home_sets", 3)
        .containsEntry("away_sets", 1);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM match_announcement", Long.class)).isZero();

    // When the same match later receives a final result.
    ObservationOutcome finalOutcome =
        ingestion.detail(
            new MatchObservation(
                matchId,
                context(3),
                mapper.toFacts(
                    new MatchFactsInternalRequest()
                        .result(
                            new MatchResultInternalRequest(ResultStateEnum.FINAL)
                                .homeSets(3)
                                .awaySets(1)))));

    // Then
    assertThat(finalOutcome.finalResultChanged()).isTrue();
    assertThat(
            sql.queryForObject(
                "SELECT result_composition FROM match_announcement WHERE match_id=?",
                String.class,
                matchId))
        .isEqualTo("PLAIN_RESULT");
  }

  @Test
  @DisplayName("Calendar points enrich the accepted FFVB result without a second announcement")
  void enrichesCalendarResultWithLatePoints(CapturedOutput output) {
    scope = SportingIngestionFixture.admit(sql, seasons, identities, cycles, runtimes);
    CalendarObservation.Match scheduled =
        scheduledMatch(CollectionProviderEnum.FFVB, "M1", LocalDate.of(2026, 10, 24));
    UUID matchId =
        calendars.accept(scope.pool(), calendar(1, scheduled)).outcomes().getFirst().resourceId();
    UUID follower = UUID.fromString("00000000-0000-4000-8000-000000000027");
    sql.update(
        "INSERT INTO account(id,issuer,subject,username,email) VALUES (?, 'https://identity.example.invalid/', 'calendar-points', 'CalendarPointsFollower', 'follower@example.invalid')",
        follower);
    sql.update(
        "INSERT INTO pool_follow(id,account_id,pool_id) VALUES (?,?,?)",
        UUID.randomUUID(),
        follower,
        scope.pool());
    MatchResultInternalRequest first =
        new MatchResultInternalRequest(ResultStateEnum.FINAL).homeSets(2).awaySets(0);
    List<MatchSetScoreInternalRequest> points =
        List.of(new MatchSetScoreInternalRequest(25, 18), new MatchSetScoreInternalRequest(25, 21));

    ObservationOutcome.Calendar official =
        calendars.accept(
            scope.pool(),
            calendar(2, withFacts(scheduled, new MatchFactsInternalRequest().result(first))));
    assertThat(official.outcomes().getFirst().finalResultChanged()).isTrue();
    assertThat(homeSets(matchId)).isEqualTo(2);
    assertThat(playedSets(matchId)).isZero();
    UUID announcement =
        sql.queryForObject("SELECT id FROM notification WHERE match_id=?", UUID.class, matchId);

    ObservationOutcome.Calendar enriched =
        calendars.accept(
            scope.pool(),
            calendar(3, withFacts(scheduled, new MatchFactsInternalRequest().sets(points))));
    assertThat(enriched.absenceReconciled()).isTrue();
    assertThat(enriched.acceptedCount()).isEqualTo(1);
    assertThat(enriched.outcomes().getFirst().finalResultChanged()).isFalse();
    assertThat(homeSets(matchId)).isEqualTo(2);
    assertThat(
            sql.queryForList(
                "SELECT away FROM sporting_match_set WHERE match_id=? ORDER BY set_index",
                Integer.class,
                matchId))
        .containsExactly(18, 21);
    assertThat(
            sql.queryForList("SELECT id FROM notification WHERE match_id=?", UUID.class, matchId))
        .containsExactly(announcement);

    MatchResultInternalRequest correction =
        new MatchResultInternalRequest(ResultStateEnum.FINAL).homeSets(1).awaySets(0);
    calendars.accept(
        scope.pool(),
        calendar(
            5,
            withFacts(scheduled, new MatchFactsInternalRequest().result(correction).sets(points))));
    assertThat(homeSets(matchId)).isEqualTo(1);
    assertThat(playedSets(matchId)).isZero();

    ObservationOutcome.Calendar stale =
        calendars.accept(
            scope.pool(),
            calendar(
                4,
                withFacts(scheduled, new MatchFactsInternalRequest().result(first).sets(points))));
    assertThat(stale.staleCount()).isEqualTo(1);
    assertThat(stale.absenceReconciled()).isFalse();
    assertThat(homeSets(matchId)).isEqualTo(1);
    assertThat(playedSets(matchId)).isZero();

    MatchResultInternalRequest special =
        new MatchResultInternalRequest(ResultStateEnum.UNCONFIRMED).specialLabel("3/F");
    calendars.accept(
        scope.pool(),
        calendar(
            6, withFacts(scheduled, new MatchFactsInternalRequest().result(special).sets(points))));
    assertThat(
            sql.queryForMap(
                "SELECT result_state, home_sets, away_sets, special_label FROM sporting_match WHERE id=?",
                matchId))
        .containsEntry("result_state", "FINAL")
        .containsEntry("special_label", "3/F")
        .containsEntry("home_sets", null)
        .containsEntry("away_sets", null);
    assertThat(playedSets(matchId)).isEqualTo(2);
    assertThat(output.getOut())
        .contains("\"official_score\":\"3/F\"")
        .doesNotContain(follower.toString(), "follower@example.invalid");
    assertThat(
            sql.queryForList("SELECT id FROM notification WHERE match_id=?", UUID.class, matchId))
        .containsExactly(announcement);
  }

  @Test
  @DisplayName("Initial reconstruction stores historical finals without announcing a new result")
  void suppressesReconstruction(CapturedOutput output) {
    scope = SportingIngestionFixture.admit(sql, seasons, identities, cycles, runtimes);
    sql.update("UPDATE collection_cycle SET mode='INITIAL_IMPORT' WHERE id=?", scope.cycle().id());
    CalendarObservation.Match match =
        scheduledMatch(CollectionProviderEnum.FFVB, "M1", LocalDate.of(2026, 10, 24));
    MatchResultInternalRequest score =
        new MatchResultInternalRequest(ResultStateEnum.FINAL).homeSets(3).awaySets(1);

    var result =
        calendars.accept(
            scope.pool(),
            calendar(1, withFacts(match, new MatchFactsInternalRequest().result(score))));

    assertThat(homeSets(result.outcomes().getFirst().resourceId())).isEqualTo(3);
    assertThat(output.getOut()).doesNotContain("sporting_final_result", "expo_push_evidence");
  }

  @Test
  @DisplayName("Groups repeated calendar failures without losing individual outcomes")
  void groupsRefusals(CapturedOutput output) {
    // Given
    scope = SportingIngestionFixture.admit(sql, seasons, identities, cycles, runtimes);
    CalendarObservation.Match original = candidate("M3", "Home", LocalDate.of(2026, 10, 4));
    ObservationOutcome retained =
        calendars
            .accept(
                scope.pool(),
                calendar(1, candidate("M1", "Home", null), candidate("M2", "Home", null), original))
            .outcomes()
            .getLast();
    CalendarObservation.Match valid = candidate("M4", "Home", LocalDate.of(2026, 10, 5));
    CalendarObservation.Match reversed =
        new CalendarObservation.Match("M3", original.away(), original.home(), valid.facts(), null);
    CalendarObservation.Match missingClub =
        new CalendarObservation.Match(
            "UNLINKED",
            new TeamCandidate(null, "Missing club", null, null),
            valid.away(),
            valid.facts(),
            null);

    // When
    ObservationOutcome.Calendar result =
        calendars.accept(
            scope.pool(),
            calendar(
                2,
                candidate("M1", "Unknown replacement", null),
                candidate("M2", "Unknown replacement", null),
                missingClub,
                reversed,
                valid));

    // Then
    assertThat(result.acceptedCount()).isEqualTo(1);
    assertThat(result.rejectedCount()).isEqualTo(4);
    assertThat(
            sql.queryForMap(
                "SELECT home_team_id, away_team_id, local_date FROM sporting_match WHERE id=?",
                retained.resourceId()))
        .containsEntry("home_team_id", retained.homeTeamId())
        .containsEntry("away_team_id", retained.awayTeamId())
        .containsEntry("local_date", java.sql.Date.valueOf("2026-10-04"));
    assertThat(result.outcomes().subList(0, 4))
        .extracting(outcome -> outcome.reasonType().toString())
        .containsOnly("urn:blockout:problem:unprocessable-content");
    assertThat(result.absenceReconciled()).isFalse();
    assertThat(result.outcomes())
        .extracting(ObservationOutcome::outcome)
        .containsExactly(
            ObservationOutcomeEnum.REJECTED,
            ObservationOutcomeEnum.REJECTED,
            ObservationOutcomeEnum.REJECTED,
            ObservationOutcomeEnum.REJECTED,
            ObservationOutcomeEnum.ACCEPTED);
    JsonMapper json = JsonMapper.builder().build();
    assertThat(
            output
                .getOut()
                .lines()
                .filter(line -> line.contains("sporting_match_acceptance"))
                .map(json::readTree))
        .allSatisfy(
            event -> {
              assertThat(event.path("cycleId").asText()).isEqualTo(scope.cycle().id().toString());
              assertThat(event.path("collection_read_ordinal").asLong()).isEqualTo(2L);
              assertThat(event.toString())
                  .doesNotContain("Unknown replacement", "Missing club", "UNLINKED");
            })
        .extracting(
            event -> event.path("reason").asText(), event -> event.path("affected_count").asInt())
        .containsExactlyInAnyOrder(
            tuple("unrecognized_participant", 2),
            tuple("missing_ffvb_club", 1),
            tuple("different_known_participant", 1));
  }

  @Test
  @DisplayName("Reports a newly discovered final and its correction once each after commit")
  void reportsChangedFinalResults(CapturedOutput output) {
    // Given
    scope =
        SportingIngestionFixture.admit(
            sql, seasons, identities, cycles, runtimes, CollectionProviderEnum.LNV);
    CalendarObservation.Match match =
        scheduledMatch(CollectionProviderEnum.LNV, "M1", LocalDate.of(2026, 10, 24));
    MatchResultInternalRequest first =
        new MatchResultInternalRequest(ResultStateEnum.FINAL).homeSets(3).awaySets(0);
    MatchResultInternalRequest correction =
        new MatchResultInternalRequest(ResultStateEnum.FINAL).homeSets(3).awaySets(1);

    // When
    ObservationOutcome.Calendar discovered =
        calendars.accept(
            scope.pool(),
            calendar(1, withFacts(match, new MatchFactsInternalRequest().result(first))));
    UUID matchId = discovered.outcomes().getFirst().resourceId();
    MatchObservation proposedCorrection =
        new MatchObservation(
            matchId,
            context(2),
            mapper.toFacts(new MatchFactsInternalRequest().result(correction)));
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            status -> {
              ingestion.detail(proposedCorrection);
              status.setRollbackOnly();
            });
    ObservationOutcome corrected = ingestion.detail(proposedCorrection);
    ObservationOutcome.Calendar reread =
        calendars.accept(
            scope.pool(),
            calendar(
                3,
                withFacts(
                    match,
                    new MatchFactsInternalRequest()
                        .result(correction)
                        .venueName("Synthetic arena"))));

    // Then
    assertThat(discovered.outcomes().getFirst().finalResultChanged()).isTrue();
    assertThat(corrected.finalResultChanged()).isTrue();
    assertThat(reread.outcomes().getFirst().outcome()).isEqualTo(ObservationOutcomeEnum.ACCEPTED);
    assertThat(reread.outcomes().getFirst().finalResultChanged()).isFalse();
    JsonMapper json = JsonMapper.builder().build();
    assertThat(
            output
                .getOut()
                .lines()
                .filter(line -> line.startsWith("{"))
                .map(json::readTree)
                .filter(event -> event.path("operation").asText().equals("sporting_final_result")))
        .allSatisfy(
            event -> {
              assertThat(event.path("provider").asText()).isEqualTo("lnv");
              assertThat(event.path("home_team").asText()).isEqualTo("Professional home");
              assertThat(event.path("away_team").asText()).isEqualTo("Professional away");
              assertThat(event.toString()).doesNotContain("Synthetic arena", "referees", "venue");
              assertThat(event.path("match_id").asText()).isEqualTo(matchId.toString());
              assertThat(event.path("scope").asText()).isEqualTo(scope.pool().toString());
              assertThat(event.path("cycleId").asText()).isEqualTo(scope.cycle().id().toString());
              assertThat(Instant.parse(event.path("collection_observed_at").asText()))
                  .isEqualTo(context(1).observedAt());
            })
        .extracting(
            event -> event.path("outcome").asText(),
            event -> event.path("collection_read_ordinal").asLong(),
            event -> event.path("official_score").asText())
        .containsExactly(tuple("became_final", 1L, "3-0"), tuple("corrected_final", 2L, "3-1"));
  }

  @ParameterizedTest
  @EnumSource(CollectionProviderEnum.class)
  @DisplayName("Commits and reconciles a date-only calendar when the F08 reader fails")
  void acceptsDateWithoutContributionRead(CollectionProviderEnum provider) throws SQLException {
    // Given
    scope = SportingIngestionFixture.admit(sql, seasons, identities, cycles, runtimes, provider);
    LocalDate date = LocalDate.of(2026, 10, 24);
    CalendarObservation calendar = calendar(1, scheduledMatch(provider, "M1", date));
    contributionReadAvailable(false);

    // When
    ObservationOutcome.Calendar outcome;
    try {
      outcome = calendars.accept(scope.pool(), calendar);
    } finally {
      contributionReadAvailable(true);
    }

    // Then
    assertSoftly(
        softly -> {
          softly.assertThat(outcome.acceptedCount()).isEqualTo(1);
          softly.assertThat(outcome.rejectedCount()).isZero();
          softly.assertThat(outcome.absenceReconciled()).isTrue();
          softly
              .assertThat(
                  sql.queryForObject(
                      "SELECT completed_read_ordinal FROM sporting_pool WHERE id=?",
                      Long.class,
                      scope.pool()))
              .isEqualTo(1L);
          softly
              .assertThat(
                  sql.queryForList(
                      "SELECT local_date FROM sporting_match WHERE pool_id=?",
                      LocalDate.class,
                      scope.pool()))
              .containsExactly(date);
          softly
              .assertThat(sql.queryForObject("SELECT COUNT(*) FROM match_announcement", Long.class))
              .isZero();
          softly
              .assertThat(sql.queryForObject("SELECT COUNT(*) FROM notification", Long.class))
              .isZero();
        });
  }

  @ParameterizedTest
  @EnumSource(CollectionProviderEnum.class)
  @DisplayName(
      "Rolls back an eligible final with a failed F08 read while its dated sibling commits")
  void rollsBackRequiredContributionRead(CollectionProviderEnum provider) throws SQLException {
    // Given
    scope = SportingIngestionFixture.admit(sql, seasons, identities, cycles, runtimes, provider);
    LocalDate retainedDate = LocalDate.of(2026, 10, 24);
    CalendarObservation.Match existing = scheduledMatch(provider, "M1", retainedDate);
    UUID matchId =
        calendars.accept(scope.pool(), calendar(1, existing)).outcomes().getFirst().resourceId();
    CalendarObservation.Match result =
        withFacts(
            existing,
            new MatchFactsInternalRequest()
                ._localDate(LocalDate.of(2026, 10, 25))
                .result(
                    new MatchResultInternalRequest(ResultStateEnum.FINAL).homeSets(1).awaySets(0))
                .sets(List.of(new MatchSetScoreInternalRequest(25, 18))));
    LocalDate siblingDate = LocalDate.of(2026, 10, 27);
    CalendarObservation.Match sibling = scheduledMatch(provider, "M2", siblingDate);
    contributionReadAvailable(false);

    // When
    ObservationOutcome.Calendar outcome;
    try {
      outcome = calendars.accept(scope.pool(), calendar(2, result, sibling));
    } finally {
      contributionReadAvailable(true);
    }

    // Then
    assertThat(outcome.outcomes())
        .extracting(ObservationOutcome::outcome)
        .containsExactly(ObservationOutcomeEnum.REJECTED, ObservationOutcomeEnum.ACCEPTED);
    assertThat(outcome.absenceReconciled()).isFalse();
    assertThat(
            sql.queryForList(
                "SELECT local_date FROM sporting_match WHERE pool_id=? ORDER BY reference",
                LocalDate.class,
                scope.pool()))
        .containsExactly(retainedDate, siblingDate);
    assertThat(
            sql.queryForObject(
                "SELECT COUNT(*) FROM sporting_match WHERE result_state IS NOT NULL", Long.class))
        .isZero();
    assertThat(playedSets(matchId)).isZero();
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM match_announcement", Long.class)).isZero();
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM notification", Long.class)).isZero();
  }

  @ParameterizedTest
  @EnumSource(CollectionProviderEnum.class)
  @DisplayName("A final forfeit without set totals consumes its fact even with no followers")
  void consumesResultWithEmptyAudience(CollectionProviderEnum provider) {
    // Given
    scope = SportingIngestionFixture.admit(sql, seasons, identities, cycles, runtimes, provider);
    UUID matchId =
        calendars
            .accept(
                scope.pool(),
                calendar(1, scheduledMatch(provider, "M1", LocalDate.of(2026, 10, 24))))
            .outcomes()
            .getFirst()
            .resourceId();
    MatchObservation observation =
        new MatchObservation(
            matchId,
            context(2),
            mapper.toFacts(
                new MatchFactsInternalRequest()
                    .result(
                        new MatchResultInternalRequest(ResultStateEnum.FINAL).specialLabel("F"))));

    // When
    ingestion.detail(observation);

    // Then
    assertThat(
            sql.queryForObject(
                "SELECT special_label FROM sporting_match WHERE id=? AND result_state='FINAL'",
                String.class,
                matchId))
        .isEqualTo("F");
    assertThat(
            sql.queryForObject(
                "SELECT COUNT(*) FROM match_announcement WHERE match_id=? AND result_processed=TRUE",
                Long.class,
                matchId))
        .isEqualTo(1);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM notification", Long.class)).isZero();
  }

  private Integer homeSets(UUID matchId) {
    return sql.queryForObject(
        "SELECT home_sets FROM sporting_match WHERE id=?", Integer.class, matchId);
  }

  private long playedSets(UUID matchId) {
    return sql.queryForObject(
        "SELECT COUNT(*) FROM sporting_match_set WHERE match_id=?", Long.class, matchId);
  }

  private void contributionReadAvailable(boolean available) throws SQLException {
    try (Connection connection =
            DriverManager.getConnection(
                database.getJdbcUrl().replace("/postgres", "/blockout"),
                "blockout_migration",
                "harmless-migration");
        Statement fixture = connection.createStatement()) {
      fixture.execute(
          available
              ? "GRANT SELECT ON contribution_version TO blockout_app"
              : "REVOKE SELECT ON contribution_version FROM blockout_app");
    }
  }

  private CalendarObservation.Match scheduledMatch(
      CollectionProviderEnum provider, String reference, LocalDate date) {
    return switch (provider) {
      case FFVB -> candidate(reference, "Home", date);
      case LNV ->
          new CalendarObservation.Match(
              reference,
              new TeamCandidate("HOME", "Professional home", null, null),
              new TeamCandidate("AWAY", "Professional away", null, null),
              mapper.toFacts(new MatchFactsInternalRequest()._localDate(date)),
              null);
    };
  }

  private CalendarObservation.Match withFacts(
      CalendarObservation.Match match, MatchFactsInternalRequest facts) {
    return new CalendarObservation.Match(
        match.nativeMatchReference(),
        match.home(),
        match.away(),
        mapper.toFacts(facts),
        match.detailUrl());
  }

  private CalendarObservation calendar(long ordinal, CalendarObservation.Match... candidates) {
    return new CalendarObservation(
        context(ordinal), true, List.of(candidates), List.of(), List.of());
  }

  /**
   * Supplies ordered synthetic source attribution without provider access.
   *
   * @param ordinal explicit read order within the admitted cycle
   * @return original attributable context
   */
  private MatchObservation.Context context(long ordinal) {
    return new MatchObservation.Context(
        scope.cycle().id(), ordinal, Instant.parse("2026-10-24T12:00:00Z"), null);
  }
}
