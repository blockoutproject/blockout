package com.blockout.backend.sporting.application;

import static com.blockout.backend.sporting.support.SportingIngestionFixture.CONTROL;
import static com.blockout.backend.sporting.support.SportingIngestionFixture.DIVISION;
import static com.blockout.backend.sporting.support.SportingIngestionFixture.SOURCE;
import static com.blockout.backend.sporting.support.SportingIngestionFixture.candidate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionState;
import com.blockout.backend.collection.application.service.AdmitCollectionCycle;
import com.blockout.backend.collection.application.service.ChangeCollectionControls;
import com.blockout.backend.collection.application.service.CloseCollectionSeason;
import com.blockout.backend.collection.application.service.ReadCollectionWork;
import com.blockout.backend.collection.application.service.RecordCollectionResults;
import com.blockout.backend.collection.application.service.RegisterCollectorRuntime;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.generated.ingestion.model.SportFormatEnum;
import com.blockout.backend.generated.ingestion.model.SportGenderEnum;
import com.blockout.backend.generated.ingestion.model.StandingsPublicationStateEnum;
import com.blockout.backend.sporting.application.model.AcquisitionWindow;
import com.blockout.backend.sporting.application.model.CalendarObservation;
import com.blockout.backend.sporting.application.model.CatalogObservation;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.ObservationOutcome;
import com.blockout.backend.sporting.application.model.PoolKey;
import com.blockout.backend.sporting.application.model.SportingClassification;
import com.blockout.backend.sporting.application.model.SportingViews.MatchView;
import com.blockout.backend.sporting.application.model.SportingVisibility;
import com.blockout.backend.sporting.application.model.SportingVisibility.Kind;
import com.blockout.backend.sporting.application.model.SportingVisibility.Reason;
import com.blockout.backend.sporting.application.model.StandingsObservation;
import com.blockout.backend.sporting.application.model.StandingsView;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import com.blockout.backend.sporting.application.service.ReadCollectionSeasons;
import com.blockout.backend.sporting.application.service.ReadSportingAcquisition;
import com.blockout.backend.sporting.application.service.ReadSportingData;
import com.blockout.backend.sporting.ingestion.AcceptCalendar;
import com.blockout.backend.sporting.ingestion.SportingIngestion;
import com.blockout.backend.sporting.support.SportingIdentityFixture;
import com.blockout.backend.sporting.support.SportingIngestionFixture;
import com.blockout.backend.testsupport.CollectionSelectionFixture;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import jakarta.persistence.EntityManagerFactory;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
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
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Real admitted F01 cycles and committed F02 transactions against the migrated PostgreSQL schema.
 */
@Import({PostgresTestConfiguration.class, SportingIdentityFixture.class})
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Independent visibility reasons and retained sporting history")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SportingVisibilityIntegrationTest {
  @Autowired private PostgreSQLContainer database;
  private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-10-19T12:00:00Z");
  @Autowired private JdbcTemplate sql;
  @Autowired private EntityManagerFactory entityManagerFactory;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private ChangeCollectionSeasons seasons;
  @Autowired private ReadCollectionSeasons seasonReads;
  @Autowired private SportingIdentityFixture identities;
  @Autowired private AdmitCollectionCycle cycles;
  @Autowired private RegisterCollectorRuntime runtimes;
  @Autowired private ReadCollectionWork collectionWork;
  @Autowired private AcceptCalendar calendars;
  @Autowired private SportingIngestion ingestion;
  @Autowired private ReadSportingData reads;
  @Autowired private ReadSportingAcquisition acquisitionReads;
  @Autowired private CloseCollectionSeason closure;
  @Autowired private RecordCollectionResults results;

  @Autowired private ChangeCollectionControls controls;

  private CollectionState.Cycle cycle;
  private UUID pool;
  private UUID season;

  /**
   * Creates real qualified source/classification state, then admits through the production owner.
   *
   * @throws Exception if the disposable fixture cannot be reset
   */
  @BeforeEach
  void admit() throws Exception {
    SportingIngestionFixture.reset(database);
    SportingIngestionFixture.Scope scope =
        SportingIngestionFixture.admit(sql, seasons, identities, cycles, runtimes);
    season = scope.season();
    pool = scope.pool();
    cycle = scope.cycle();
  }

  @ParameterizedTest
  @EnumSource(Kind.class)
  @DisplayName("Visibility reads only authorization facts without materializing sporting content")
  void readsVisibilityWithoutLoadingEntities(Kind kind) {
    // Given
    ObservationOutcome match =
        calendars
            .accept(pool, calendar(1, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))))
            .outcomes()
            .getFirst();
    UUID id =
        switch (kind) {
          case CLUB -> acquisitionReads.team(match.homeTeamId()).orElseThrow().clubId();
          case TEAM -> match.homeTeamId();
          case POOL -> pool;
          case MATCH -> match.resourceId();
        };
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean enabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long loaded = statistics.getEntityLoadCount();

      // When
      SportingVisibility visibility = reads.visibility(kind, id).orElseThrow();

      // Then
      assertThat(visibility.viewable()).isTrue();
      assertThat(statistics.getEntityLoadCount() - loaded).isZero();
    } finally {
      statistics.setStatisticsEnabled(enabled);
    }
  }

  @Test
  @DisplayName("An unknown team has no visibility decision")
  void omitsUnknownTeam() {
    // Given
    UUID unknown = UUID.fromString("00000000-0000-4000-8000-000000000098");

    // When / Then
    assertThat(reads.visibility(Kind.TEAM, unknown)).isEmpty();
  }

  @Test
  @DisplayName("An unclassified retained match keeps every independent hiding reason")
  void retainsUnclassifiedMatchReasons() {
    // Given
    UUID match =
        calendars
            .accept(pool, calendar(1, List.of(candidate("M1", "Home", null))))
            .outcomes()
            .getFirst()
            .resourceId();
    sql.update(
        "UPDATE sporting_pool SET division_id=NULL, format=NULL, gender=NULL, catalog_eligible=FALSE, calendar_empty=TRUE WHERE id=?",
        pool);
    sql.update("UPDATE sporting_match SET present=FALSE WHERE id=?", match);

    // When
    SportingVisibility visibility = reads.visibility(Kind.MATCH, match).orElseThrow();

    // Then
    assertThat(visibility.reasons())
        .containsExactlyInAnyOrder(
            Reason.UNCLASSIFIED,
            Reason.CATALOG_ABSENT,
            Reason.CALENDAR_EMPTY,
            Reason.ITEM_ABSENT,
            Reason.DATE_UNKNOWN,
            Reason.NO_VISIBLE_PARTICIPATION);
  }

  @Test
  @DisplayName("One qualified empty current calendar withdraws retained participations")
  void withdrawsEmptyCalendar() {
    // Given
    calendars.accept(
        pool, calendar(1, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))));

    // When
    ObservationOutcome.Calendar empty = calendars.accept(pool, calendar(2, List.of()));

    // Then
    assertThat(empty.absenceReconciled()).isTrue();
    assertThat(
            sql.queryForObject(
                "SELECT COUNT(*) FROM sporting_participation WHERE current=TRUE", Integer.class))
        .isZero();
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Integer.class))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("A complete nonempty calendar logs the team losing its last visible participation")
  void withdrawsMissingParticipation(CapturedOutput output) {
    // Given
    UUID removedTeam =
        calendars
            .accept(
                pool,
                calendar(1, List.of(candidate("M1", "Home", null), candidate("M2", "Other", null))))
            .outcomes()
            .getLast()
            .homeTeamId();
    assertThat(reads.visibility(Kind.TEAM, removedTeam).orElseThrow().viewable()).isTrue();

    // When
    calendars.accept(pool, calendar(2, List.of(candidate("M1", "Home", null))));

    // Then
    assertThat(
            sql.queryForObject(
                "SELECT COUNT(*) FROM sporting_participation WHERE current=TRUE", Integer.class))
        .isEqualTo(2);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_team", Integer.class))
        .isEqualTo(3);
    assertThat(reads.visibility(Kind.TEAM, removedTeam).orElseThrow().reasons())
        .containsExactly(Reason.NO_VISIBLE_PARTICIPATION);
    assertThat(visibilityEvents(output))
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.path("outcome").asText()).isEqualTo("hidden");
              assertThat(event.path("reason").asText())
                  .isEqualTo("last_visible_participation_removed");
              assertThat(event.path("team_id").asText()).isEqualTo(removedTeam.toString());
              assertThat(event.path("scope").asText()).isEqualTo(pool.toString());
              assertThat(event.path("cycleId").asText()).isEqualTo(cycle.id().toString());
              assertThat(event.path("collection_read_ordinal").asLong()).isEqualTo(2L);
              assertThat(event.path("collection_observed_at").asText())
                  .isEqualTo(NOW.toInstant().toString());
              assertThat(event.path("provider").asText()).isEqualTo("ffvb");
            });
  }

  @Test
  @DisplayName("Catalog rediscovery clears only catalog absence after an empty calendar")
  void keepsIndependentReasons() {
    // Given
    UUID match =
        calendars
            .accept(pool, calendar(1, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))))
            .outcomes()
            .getFirst()
            .resourceId();
    calendars.accept(pool, calendar(2, List.of()));
    ingestion.catalog(SOURCE, new CatalogObservation(context(3), true, List.of()));
    assertThat(reads.visibility(Kind.POOL, pool).orElseThrow().reasons())
        .containsExactlyInAnyOrder(Reason.CALENDAR_EMPTY, Reason.CATALOG_ABSENT);

    // When
    ingestion.catalog(
        SOURCE, new CatalogObservation(context(4), true, List.of(catalogPool("POOL", "Returned"))));

    // Then
    assertThat(reads.visibility(Kind.POOL, pool).orElseThrow().reasons())
        .containsExactly(Reason.CALENDAR_EMPTY);
    assertThat(reads.publicMatch(match)).isEmpty();
    assertThat(
            acquisitionReads.acquisitionPools(
                season,
                CollectionProviderEnum.FFVB,
                Set.of("SYNTHETIC"),
                false,
                new AcquisitionWindow(NOW.toInstant(), Duration.ofMinutes(30), Duration.ofHours(5)),
                null,
                null,
                null,
                Set.of()))
        .extracting(reference -> reference.scopeId())
        .contains(pool);
  }

  @Test
  @DisplayName(
      "Attributable calendar return reuses identities while inactive division still hides them")
  void restoresOnlyCalendarReason() {
    // Given
    ObservationOutcome first =
        calendars
            .accept(pool, calendar(1, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))))
            .outcomes()
            .getFirst();
    calendars.accept(pool, calendar(2, List.of()));
    sql.update("UPDATE sporting_division SET active=FALSE WHERE id=?", DIVISION);

    // When
    ObservationOutcome returned =
        calendars
            .accept(pool, calendar(3, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 2)))))
            .outcomes()
            .getFirst();

    // Then
    assertThat(returned.resourceId()).isEqualTo(first.resourceId());
    assertThat(returned.homeTeamId()).isEqualTo(first.homeTeamId());
    assertThat(reads.visibility(Kind.POOL, pool).orElseThrow().reasons())
        .containsExactly(Reason.DIVISION_INACTIVE);
    assertThat(reads.visibility(Kind.TEAM, first.homeTeamId()).orElseThrow().reasons())
        .containsExactlyInAnyOrder(Reason.DIVISION_INACTIVE, Reason.NO_VISIBLE_PARTICIPATION);
    assertThat(reads.publicMatch(first.resourceId())).isEmpty();
    assertThat(reads.club(acquisitionReads.team(first.homeTeamId()).orElseThrow().clubId()))
        .isPresent();
  }

  @Test
  @DisplayName("A retained team's visibility and pool links follow its remaining participation")
  void exposesOnlyRemainingParticipation(CapturedOutput output) {
    // Given
    UUID other =
        identities
            .createPool(
                new PoolKey(
                    CollectionProviderEnum.FFVB, season, "SYNTHETIC", "COMP", null, null, "OTHER"),
                "PACK",
                "Other pool",
                new SportingClassification(DIVISION, SportFormatEnum._6X6, SportGenderEnum.MALE))
            .id();
    ObservationOutcome first =
        calendars
            .accept(pool, calendar(1, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))))
            .outcomes()
            .getFirst();
    identities.identifyMatch(
        other, "M2", candidate("M2", "Home", null).home(), candidate("M2", "Home", null).away());
    UUID team = first.homeTeamId();
    calendars.accept(pool, calendar(2, List.of()));
    assertThat(reads.visibility(Kind.TEAM, team).orElseThrow().viewable()).isTrue();
    assertThat(reads.publicTeamPoolIds(team)).containsExactly(other);
    assertThat(visibilityEvents(output)).isEmpty();

    // When
    sql.update("UPDATE sporting_pool SET catalog_eligible = FALSE WHERE id = ?", other);

    // Then
    assertThat(reads.visibility(Kind.TEAM, team).orElseThrow().reasons())
        .containsExactly(Reason.NO_VISIBLE_PARTICIPATION);
    assertThat(reads.publicTeamPoolIds(team)).isEmpty();
    assertThat(
            sql.queryForObject(
                "SELECT COUNT(*) FROM sporting_participation WHERE team_id=?", Integer.class, team))
        .isEqualTo(2);
  }

  @Test
  @DisplayName("A club remains publicly consultable with no visible seasonal team")
  void preservesClubBetweenSeasons() {
    // Given
    ObservationOutcome first =
        calendars
            .accept(pool, calendar(1, List.of(candidate("M1", "Home", null))))
            .outcomes()
            .getFirst();
    UUID club = acquisitionReads.team(first.homeTeamId()).orElseThrow().clubId();

    // When
    calendars.accept(pool, calendar(2, List.of()));

    // Then
    assertThat(reads.searchEligibility(Kind.CLUB, Set.of(club)))
        .extracting(input -> input.id())
        .containsExactly(club);
    assertThat(reads.searchEligibility(Kind.TEAM, Set.of(first.homeTeamId()))).isEmpty();
  }

  @Test
  @DisplayName(
      "A successful nonempty calendar hides an absent scored match without deleting its result")
  void retainsWithdrawnResult() {
    // Given
    ObservationOutcome first =
        calendars
            .accept(
                pool,
                calendar(
                    1,
                    List.of(
                        candidate("M1", "Home", LocalDate.of(2026, 10, 1)),
                        candidate("M2", "Other", LocalDate.of(2026, 10, 2)))))
            .outcomes()
            .getFirst();
    sql.update(
        "UPDATE sporting_match SET home_sets=3,away_sets=1,result_state='FINAL' WHERE id=?",
        first.resourceId());

    // When
    calendars.accept(
        pool, calendar(2, List.of(candidate("M2", "Other", LocalDate.of(2026, 10, 2)))));

    // Then
    assertThat(reads.visibility(Kind.MATCH, first.resourceId()).orElseThrow().reasons())
        .contains(Reason.ITEM_ABSENT);
    assertThat(reads.publicMatch(first.resourceId())).isEmpty();
    assertThat(
            sql.queryForObject(
                "SELECT home_sets FROM sporting_match WHERE id=?",
                Integer.class,
                first.resourceId()))
        .isEqualTo(3);
    assertThat(acquisitionReads.match(first.resourceId())).isPresent();
  }

  @Test
  @DisplayName("Partial and failed processing cannot withdraw previously accepted identities")
  void preservesPartialPresence(CapturedOutput output) {
    // Given
    UUID match =
        calendars
            .accept(pool, calendar(1, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))))
            .outcomes()
            .getFirst()
            .resourceId();

    // When
    ObservationOutcome.Calendar partial =
        calendars.accept(
            pool, new CalendarObservation(context(2), false, List.of(), List.of(), List.of()));
    ObservationOutcome.Calendar failed =
        calendars.accept(
            pool,
            new CalendarObservation(
                context(3),
                true,
                List.of(),
                List.of(),
                List.of(new CalendarObservation.Failure("row", URI.create("urn:test:failure")))));

    // Then
    assertThat(partial.absenceReconciled()).isFalse();
    assertThat(failed.absenceReconciled()).isFalse();
    assertThat(reads.publicMatch(match)).isPresent();
    assertThat(visibilityEvents(output)).isEmpty();
  }

  @Test
  @DisplayName("Wrong-season source discovery cannot withdraw another season's pool")
  void preservesOtherSeasonCatalog() {
    // Given
    UUID olderSeason = seasons.getOrCreate(2025).id();
    UUID olderPool =
        identities
            .createPool(
                new PoolKey(
                    CollectionProviderEnum.FFVB,
                    olderSeason,
                    "SYNTHETIC",
                    "COMP",
                    null,
                    null,
                    "POOL"),
                "PACK",
                "Older pool",
                new SportingClassification(DIVISION, SportFormatEnum._6X6, SportGenderEnum.MALE))
            .id();

    // When
    ingestion.catalog(SOURCE, new CatalogObservation(context(1), true, List.of()));

    // Then
    assertThat(reads.visibility(Kind.POOL, pool).orElseThrow().reasons())
        .contains(Reason.CATALOG_ABSENT);
    assertThat(reads.visibility(Kind.POOL, olderPool).orElseThrow().viewable()).isTrue();
  }

  @Test
  @DisplayName("FFVB absence does not withdraw a professional LNV phase")
  void preservesOtherAuthority() {
    // Given
    UUID professional =
        identities
            .createPool(
                new PoolKey(
                    CollectionProviderEnum.LNV, season, "LNV", "CHAMP", null, null, "PHASE"),
                "LNV_PACK",
                "Professional phase",
                new SportingClassification(DIVISION, SportFormatEnum._6X6, SportGenderEnum.MALE))
            .id();

    // When
    ingestion.catalog(SOURCE, new CatalogObservation(context(1), true, List.of()));

    // Then
    assertThat(reads.visibility(Kind.POOL, professional).orElseThrow().viewable()).isTrue();
  }

  @Test
  @DisplayName(
      "Complete source coverage withdraws omitted pools until they return under the same identity")
  void reconcilesCatalogueMembership() {
    // Given
    SportingClassification classification =
        new SportingClassification(DIVISION, SportFormatEnum._6X6, SportGenderEnum.MALE);
    CatalogObservation.Pool listed = catalogPool("POOL", "Synthetic pool");
    CatalogObservation.Pool sibling =
        new CatalogObservation.Pool(
            "YOUTH_PACK", "YOUTH", "POOL", null, null, null, null, "Youth pool");
    UUID siblingId =
        identities
            .createPool(
                new PoolKey(
                    CollectionProviderEnum.FFVB, season, "SYNTHETIC", "YOUTH", null, null, "POOL"),
                "YOUTH_PACK",
                "Youth pool",
                classification)
            .id();
    UUID otherOrganizer =
        identities
            .createPool(
                new PoolKey(
                    CollectionProviderEnum.FFVB, season, "OTHER", "YOUTH", null, null, "POOL"),
                "YOUTH_PACK",
                "Other organizer's youth pool",
                classification)
            .id();
    ObservationOutcome.Catalog initial =
        ingestion.catalog(
            SOURCE, new CatalogObservation(context(1), true, List.of(listed, sibling)));
    assertThat(initial.outcomes())
        .extracting(ObservationOutcome::resourceId)
        .containsExactly(pool, siblingId);

    // When / Then
    ObservationOutcome.Catalog partial =
        ingestion.catalog(SOURCE, new CatalogObservation(context(2), false, List.of(listed)));
    assertThat(partial.absenceReconciled()).isFalse();
    assertThat(reads.visibility(Kind.POOL, siblingId).orElseThrow().viewable()).isTrue();

    ObservationOutcome.Catalog complete =
        ingestion.catalog(SOURCE, new CatalogObservation(context(3), true, List.of(listed)));
    assertThat(complete.absenceReconciled()).isTrue();
    assertThat(reads.visibility(Kind.POOL, siblingId).orElseThrow().reasons())
        .containsExactly(Reason.CATALOG_ABSENT);
    assertThat(reads.visibility(Kind.POOL, pool).orElseThrow().viewable()).isTrue();
    assertThat(reads.visibility(Kind.POOL, otherOrganizer).orElseThrow().viewable()).isTrue();

    ObservationOutcome.Catalog returned =
        ingestion.catalog(
            SOURCE, new CatalogObservation(context(4), true, List.of(listed, sibling)));
    assertThat(returned.outcomes())
        .extracting(ObservationOutcome::resourceId)
        .containsExactly(pool, siblingId);
    assertThat(reads.visibility(Kind.POOL, siblingId).orElseThrow().viewable()).isTrue();
    assertThat(acquisitionReads.pool(siblingId).orElseThrow().classification())
        .isEqualTo(classification);
  }

  @Test
  @DisplayName("Detail and standings enrichment never restore calendar presence")
  void enrichmentDoesNotRestore() {
    // Given
    UUID match =
        calendars
            .accept(pool, calendar(1, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))))
            .outcomes()
            .getFirst()
            .resourceId();
    calendars.accept(pool, calendar(2, List.of()));

    // When
    ingestion.detail(
        new MatchObservation(
            match, context(3), candidate("M1", "Home", LocalDate.of(2026, 10, 3)).facts()));
    ingestion.standings(
        pool,
        new StandingsObservation(
            context(4),
            StandingsPublicationStateEnum.PUBLISHED,
            List.of("points"),
            List.of(new StandingsObservation.Row("Home", null, 1, Map.of("points", "9")))));

    // Then
    assertThat(reads.visibility(Kind.POOL, pool).orElseThrow().reasons())
        .containsExactly(Reason.CALENDAR_EMPTY);
    assertThat(reads.publicMatch(match)).isEmpty();
    assertThat(
            sql.queryForObject(
                "SELECT COUNT(*) FROM sporting_participation WHERE current=TRUE", Integer.class))
        .isZero();
  }

  @Test
  @DisplayName(
      "A retained official row loses only its team link when calendar participation disappears")
  void removesStaleStandingLink() {
    // Given
    ObservationOutcome.Calendar initial =
        calendars.accept(
            pool,
            calendar(1, List.of(candidate("M1", "Home", null), candidate("M2", "Other", null))));
    ingestion.standings(
        pool,
        new StandingsObservation(
            context(2),
            StandingsPublicationStateEnum.PUBLISHED,
            List.of("points"),
            List.of(
                new StandingsObservation.Row("Home", null, 1, Map.of("points", "9")),
                new StandingsObservation.Row("Other", null, 2, Map.of("points", "7")),
                new StandingsObservation.Row(
                    "Unlinked official label", null, 3, Map.of("points", "3")))));
    assertThat(reads.publicStandings(pool).orElseThrow().rows().getFirst().teamId()).isNotNull();

    // When
    calendars.accept(pool, calendar(3, List.of(candidate("M2", "Other", null))));

    // Then
    List<StandingsView.Row> rows = reads.publicStandings(pool).orElseThrow().rows();
    StandingsView.Row row = rows.getFirst();
    assertThat(rows)
        .extracting(StandingsView.Row::sourceName)
        .containsExactly("Home", "Other", "Unlinked official label");
    assertThat(rows).extracting(StandingsView.Row::position).containsExactly(1, 2, 3);
    assertThat(rows.get(1).teamId()).isEqualTo(initial.outcomes().get(1).homeTeamId());
    assertThat(rows.get(2).teamId()).isNull();
    assertThat(row.sourceName()).isEqualTo("Home");
    assertThat(row.position()).isEqualTo(1);
    assertThat(row.statistics()).containsEntry("points", "9");
    assertThat(row.teamId()).isNull();
  }

  @Test
  @DisplayName("The cycle running at real F01 closure finishes once and cannot recollect afterward")
  void finishesRunningCycleAfterClosure() {
    // Given
    UUID account = UUID.fromString("00000000-0000-4000-8000-000000000186");
    sql.update(
        "INSERT INTO account(id,issuer,subject,username,email) VALUES (?,'https://identity.example.invalid/','auth0|186','Operator_186','operator@example.invalid')",
        account);
    sql.update(
        "INSERT INTO account_permission(account_id,permission) VALUES (?,'collection.manage')",
        account);
    UUID match =
        calendars
            .accept(pool, calendar(1, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))))
            .outcomes()
            .getFirst()
            .resourceId();
    closure.close(account, season, "2026/2027");

    // When
    calendars.accept(pool, calendar(2, List.of(candidate("M1", "Home", LocalDate.of(2027, 9, 1)))));
    results.complete(cycle.id(), cycle.startedAt().plusSeconds(1));

    // Then
    assertThat(reads.publicMatch(match)).isPresent();
    assertThat(acquisitionReads.pool(pool).orElseThrow().key().seasonId()).isEqualTo(season);
    assertThatThrownBy(() -> calendars.accept(pool, calendar(3, List.of())))
        .isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(
            () ->
                cycles.admit(
                    new CollectionState.StartCycle(
                        UUID.randomUUID(),
                        cycle.incarnationId(),
                        CONTROL,
                        null,
                        sql.queryForObject(
                            "SELECT revision FROM collection_control WHERE id=?",
                            Long.class,
                            CONTROL),
                        null,
                        CollectionSelectionFixture.discovery(
                            sql, SportingIngestionFixture.SOURCE))))
        .isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName("Initial empty reconstruction retains accepted history and all visibility reasons")
  void preservesHistoricalEmptyInput() {
    // Given
    UUID match =
        calendars
            .accept(pool, calendar(1, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))))
            .outcomes()
            .getFirst()
            .resourceId();
    UUID startup = UUID.randomUUID();
    runtimes.register(collectionWork.current().revision(), startup);
    UUID request = UUID.fromString("00000000-0000-4000-8000-000000000187");
    sql.update("UPDATE sporting_season SET collection_state='PREPARING' WHERE id=?", season);
    sql.update(
        "UPDATE collection_control SET enabled=FALSE,request_id=?,requested_mode='INITIAL_IMPORT' WHERE id=?",
        request,
        CONTROL);
    sql.update(
        "INSERT INTO collection_request_source(control_id,source_binding_id) VALUES (?,?)",
        CONTROL,
        SOURCE);
    long revision =
        sql.queryForObject(
            "SELECT revision FROM collection_control WHERE id=?", Long.class, CONTROL);
    cycle =
        cycles
            .admit(
                new CollectionState.StartCycle(
                    UUID.randomUUID(), startup, CONTROL, null, revision, request))
            .cycle();
    CollectionSelectionFixture.startRead(
        sql, cycle.id(), pool, CollectionTargetKindEnum.CALENDAR, 1, NOW.toInstant());
    CollectionSelectionFixture.startRead(
        sql, cycle.id(), SOURCE, CollectionTargetKindEnum.DISCOVERY, 2, NOW.toInstant());

    // When
    ObservationOutcome.Calendar empty = calendars.accept(pool, calendar(1, List.of()));
    ingestion.catalog(SOURCE, new CatalogObservation(context(2), true, List.of()));

    // Then
    assertThat(empty.absenceReconciled()).isFalse();
    assertThat(reads.publicMatch(match)).isPresent();
    assertThat(reads.visibility(Kind.POOL, pool).orElseThrow().viewable()).isTrue();
  }

  @Test
  @DisplayName(
      "A known match returns immediately under the same identities after calendar withdrawal")
  void restoresRetainedIdentity() {
    // Given
    ObservationOutcome first =
        calendars
            .accept(pool, calendar(1, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))))
            .outcomes()
            .getFirst();
    calendars.accept(pool, calendar(2, List.of()));

    // When
    ObservationOutcome.Calendar returned =
        calendars.accept(
            pool, calendar(3, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))));

    // Then
    assertThat(returned.acceptedCount()).isEqualTo(1);
    assertThat(returned.outcomes().getFirst().resourceId()).isEqualTo(first.resourceId());
    assertThat(returned.outcomes().getFirst().homeTeamId()).isEqualTo(first.homeTeamId());
    assertThat(reads.publicMatch(first.resourceId())).isPresent();
    assertThat(reads.visibility(Kind.TEAM, first.homeTeamId()).orElseThrow().viewable()).isTrue();
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Integer.class))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("A completed empty calendar cannot apply absence twice or be undone by older work")
  void ignoresCompletedOrOlderCalendar() {
    // Given
    calendars.accept(
        pool, calendar(1, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))));
    calendars.accept(pool, calendar(3, List.of()));

    // When
    ObservationOutcome.Calendar repeated = calendars.accept(pool, calendar(3, List.of()));
    ObservationOutcome.Calendar older =
        calendars.accept(
            pool, calendar(2, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))));

    // Then
    assertThat(repeated.absenceReconciled()).isFalse();
    assertThat(older.staleCount()).isEqualTo(1);
    assertThat(reads.visibility(Kind.POOL, pool).orElseThrow().reasons())
        .containsExactly(Reason.CALENDAR_EMPTY);
  }

  @Test
  @DisplayName("A collection pause keeps accepted public history visible")
  void pauseDoesNotHide() {
    // Given
    UUID account = UUID.fromString("00000000-0000-4000-8000-000000000188");
    sql.update(
        "INSERT INTO account(id,issuer,subject,username,email) VALUES (?,'https://identity.example.invalid/','auth0|188','Operator_188','pause@example.invalid')",
        account);
    sql.update(
        "INSERT INTO account_permission(account_id,permission) VALUES (?,'collection.manage')",
        account);
    UUID match =
        calendars
            .accept(pool, calendar(1, List.of(candidate("M1", "Home", LocalDate.of(2026, 10, 1)))))
            .outcomes()
            .getFirst()
            .resourceId();

    // When
    controls.setActivity(account, CONTROL, false);

    // Then
    assertThat(reads.publicMatch(match)).isPresent();
    assertThat(reads.visibility(Kind.POOL, pool).orElseThrow().viewable()).isTrue();
  }

  @Test
  @DisplayName("Dateless matches remain retained while public hydration requires a known date")
  void keepsDatelessMatchPrivate() {
    // Given
    UUID match =
        calendars
            .accept(pool, calendar(1, List.of(candidate("M1", "Home", null))))
            .outcomes()
            .getFirst()
            .resourceId();

    // When
    Optional<MatchView> publicMatch = reads.publicMatch(match);

    // Then
    assertThat(publicMatch).isEmpty();
    assertThat(reads.visibility(Kind.MATCH, match).orElseThrow().reasons())
        .containsExactly(Reason.DATE_UNKNOWN);
    assertThat(acquisitionReads.match(match)).isPresent();
  }

  /**
   * Supplies the original admitted context and a scenario-specific read ordinal.
   *
   * @param ordinal logical pre-read order
   * @return real cycle attribution
   */
  private MatchObservation.Context context(long ordinal) {
    return new MatchObservation.Context(cycle.id(), ordinal, NOW.toInstant(), null);
  }

  /**
   * Builds a complete candidate list; tests state incomplete inputs explicitly.
   *
   * @param ordinal scenario read order
   * @param candidates scenario-owned encounters
   * @return envelope without hidden writes
   */
  private CalendarObservation calendar(long ordinal, List<CalendarObservation.Match> candidates) {
    return new CalendarObservation(context(ordinal), true, candidates, List.of(), List.of());
  }

  /** Selects visibility events from the native structured console output. */
  private static List<JsonNode> visibilityEvents(CapturedOutput output) {
    JsonMapper json = JsonMapper.builder().build();
    return output
        .getOut()
        .lines()
        .filter(line -> line.startsWith("{"))
        .map(json::readTree)
        .filter(event -> event.path("operation").asText().equals("sporting_team_visibility"))
        .toList();
  }

  /**
   * Supplies one qualified native catalog identity without preassigned classification.
   *
   * @param reference native pool reference
   * @param name source label
   * @return contextual discovery row
   */
  private CatalogObservation.Pool catalogPool(String reference, String name) {
    return new CatalogObservation.Pool(
        "PACK",
        "COMP",
        reference,
        null,
        null,
        URI.create("https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php"),
        null,
        name);
  }
}
