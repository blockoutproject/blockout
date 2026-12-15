package com.blockout.backend.sporting.application.service;

import static com.blockout.backend.sporting.support.SportingIngestionFixture.candidate;
import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.backend.collection.application.service.AdmitCollectionCycle;
import com.blockout.backend.collection.application.service.RegisterCollectorRuntime;
import com.blockout.backend.generated.ingestion.model.ResultStateEnum;
import com.blockout.backend.sporting.application.model.CalendarObservation;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.ObservationOutcome;
import com.blockout.backend.sporting.ingestion.AcceptCalendar;
import com.blockout.backend.sporting.support.SportingIdentityFixture;
import com.blockout.backend.sporting.support.SportingIngestionFixture;
import com.blockout.backend.sporting.support.SportingIngestionFixture.Scope;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import jakarta.persistence.EntityManagerFactory;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Opt-in measurements of committed F02 work on isolated, migrated PostgreSQL. */
@Import({PostgresTestConfiguration.class, SportingIdentityFixture.class})
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@EnabledIfSystemProperty(named = "blockout.profile-calendar", matches = "true")
@DisplayName("Calendar observation profile")
class CalendarObservationProfileIntegrationTest {
  private static final Instant OBSERVED = Instant.parse("2026-10-19T12:00:00Z");
  private static final int MATCH_COUNT = 40;

  @Autowired private PostgreSQLContainer database;
  @Autowired private JdbcTemplate sql;
  @Autowired private ChangeCollectionSeasons seasons;
  @Autowired private SportingIdentityFixture identities;
  @Autowired private AdmitCollectionCycle cycles;
  @Autowired private RegisterCollectorRuntime runtimes;
  @Autowired private AcceptCalendar calendars;
  @Autowired private EntityManagerFactory entityManagers;

  @RepeatedTest(6)
  @DisplayName("Profiles an unchanged calendar and a calendar with one new final score")
  void profilesNewOrdinals() throws Exception {
    // Given
    SportingIngestionFixture.reset(database);
    Scope scope = SportingIngestionFixture.admit(sql, seasons, identities, cycles, runtimes);
    List<CalendarObservation.Match> matches =
        IntStream.rangeClosed(1, MATCH_COUNT)
            .mapToObj(index -> candidate("M" + index, "Home", LocalDate.of(2026, 10, 1)))
            .toList();
    List<CalendarObservation.Match> withScore = new ArrayList<>(matches);
    withScore.set(0, withScore(matches.getFirst()));
    assertThat(calendars.accept(scope.pool(), calendar(scope, 1, matches)).acceptedCount())
        .isEqualTo(MATCH_COUNT);

    // When
    ObservationOutcome.Calendar unchanged =
        measure("unchanged", scope, calendar(scope, 2, matches));

    // Then
    assertThat(unchanged.unchangedCount()).isEqualTo(MATCH_COUNT);
    assertThat(unchanged.absenceReconciled()).isTrue();
    assertThat(
            sql.queryForObject(
                """
                SELECT COUNT(*) FROM sporting_match
                WHERE pool_id = ? AND accepted_read_ordinal = 2 AND schedule_observed_at = ?
                """,
                Integer.class,
                scope.pool(),
                OBSERVED.plusSeconds(2).atOffset(ZoneOffset.UTC)))
        .isEqualTo(MATCH_COUNT);

    // When
    ObservationOutcome.Calendar scored =
        measure("one new score", scope, calendar(scope, 3, withScore));

    // Then
    assertThat(scored.acceptedCount()).isOne();
    assertThat(scored.unchangedCount()).isEqualTo(MATCH_COUNT - 1);
    assertThat(scored.outcomes().getFirst().finalResultChanged()).isTrue();
    assertThat(scored.absenceReconciled()).isTrue();
  }

  private ObservationOutcome.Calendar measure(
      String scenario, Scope scope, CalendarObservation observation) {
    Statistics statistics = entityManagers.unwrap(SessionFactory.class).getStatistics();
    boolean statisticsEnabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long transactions = statistics.getTransactionCount();
      long statements = statistics.getPrepareStatementCount();
      long start = System.nanoTime();
      ObservationOutcome.Calendar outcome = calendars.accept(scope.pool(), observation);
      Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
      // Print the opt-in benchmark results in Failsafe without relaxing application log filters.
      System.out.printf(
          "Calendar profile [%s] transactions=%d preparedStatements=%d elapsedMs=%d%n",
          scenario,
          statistics.getTransactionCount() - transactions,
          statistics.getPrepareStatementCount() - statements,
          elapsed.toMillis());
      return outcome;
    } finally {
      statistics.setStatisticsEnabled(statisticsEnabled);
    }
  }

  private CalendarObservation calendar(
      Scope scope, long ordinal, List<CalendarObservation.Match> matches) {
    MatchObservation.Context context =
        new MatchObservation.Context(
            scope.cycle().id(), ordinal, OBSERVED.plusSeconds(ordinal), null);
    return new CalendarObservation(context, true, matches, List.of(), List.of());
  }

  private CalendarObservation.Match withScore(CalendarObservation.Match row) {
    MatchObservation.Facts facts = row.facts();
    return new CalendarObservation.Match(
        row.nativeMatchReference(),
        row.home(),
        row.away(),
        new MatchObservation.Facts(
            facts.localDate(),
            facts.localTime(),
            facts.timeZone(),
            JsonNullable.of(new MatchObservation.Result(ResultStateEnum.FINAL, 3, 1, null)),
            facts.sets(),
            facts.venueName(),
            facts.venueAddress(),
            facts.referees(),
            facts.professionalStreamUrl(),
            facts.informationSheet(),
            facts.scoresheetUrl(),
            facts.statisticsUrl()),
        row.detailUrl());
  }
}
