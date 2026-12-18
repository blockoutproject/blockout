package com.blockout.backend.sporting.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;

import com.blockout.backend.collection.application.service.CollectionCadence;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.generated.ingestion.model.SportFormatEnum;
import com.blockout.backend.generated.ingestion.model.SportGenderEnum;
import com.blockout.backend.sporting.application.exception.UnresolvedSportingIdentityException;
import com.blockout.backend.sporting.application.model.AcquisitionReference;
import com.blockout.backend.sporting.application.model.PoolKey;
import com.blockout.backend.sporting.application.model.SportingClassification;
import com.blockout.backend.sporting.application.model.SportingViews.CollectionSeasonView;
import com.blockout.backend.sporting.application.model.SportingViews.MatchView;
import com.blockout.backend.sporting.application.model.SportingViews.PoolView;
import com.blockout.backend.sporting.application.model.SportingViews.SeasonView;
import com.blockout.backend.sporting.application.model.SportingViews.TeamView;
import com.blockout.backend.sporting.application.model.TeamCandidate;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import com.blockout.backend.sporting.application.service.EstablishMatchIdentity;
import com.blockout.backend.sporting.application.service.ReadSportingAcquisition;
import com.blockout.backend.sporting.application.service.ReadSportingData;
import com.blockout.backend.sporting.support.SportingIdentityFixture;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Exercises committed identity decisions through the real services and migrated PostgreSQL. */
@Import({PostgresTestConfiguration.class, SportingIdentityFixture.class})
@SpringBootTest
@DisplayName("Persistent sporting identities")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SportingIdentityIntegrationTest {
  @Autowired private PostgreSQLContainer database;
  private static final UUID DIVISION = UUID.fromString("00000000-0000-4000-8000-000000000010");
  @Autowired private ChangeCollectionSeasons seasons;
  @Autowired private SportingIdentityFixture identities;
  @Autowired private EstablishMatchIdentity identityParticipant;
  @Autowired private ReadSportingData reads;
  @Autowired private ReadSportingAcquisition acquisitionReads;
  @Autowired private CollectionCadence schedules;
  @Autowired private JdbcTemplate sql;
  @Autowired private PlatformTransactionManager transactions;
  @MockitoSpyBean private JpaSportingStore store;

  /**
   * Clears disposable data as its migration owner, then creates only the required division fixture.
   *
   * @throws Exception if isolated fixture cleanup fails
   */
  @BeforeEach
  void prepareOwners() throws Exception {
    try (Connection connection =
            DriverManager.getConnection(
                database.getJdbcUrl().replace("/postgres", "/blockout"),
                "blockout_migration",
                "harmless-migration");
        Statement fixture = connection.createStatement()) {
      fixture.execute("TRUNCATE sporting_season, sporting_club, sporting_division CASCADE");
    }
    sql.update(
        "INSERT INTO sporting_division(id, name, active, color) VALUES (?, 'Synthetic division', TRUE, '#112233')",
        DIVISION);
  }

  @Test
  @DisplayName("Refuses identity writes without an accepting caller transaction")
  void refusesIdentityOutsideAcceptance() {
    // Given
    SeasonView season = seasons.getOrCreate(2026L);
    PoolView pool = pool(season, "A", null, CollectionProviderEnum.FFVB);

    // When / Then
    assertThatThrownBy(
            () ->
                identityParticipant.identifyMatch(
                    pool.id(), "M1", ffvb("Home", "0001"), ffvb("Away", "0002"), null))
        .isInstanceOf(IllegalTransactionStateException.class);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Long.class)).isZero();
  }

  @Test
  @DisplayName("Season identity resolution cannot retain lifecycle from before its write lock")
  void locksCurrentSeasonAfterIdentityLookup() {
    // Given
    SeasonView season = seasons.getOrCreate(2026L);
    TransactionTemplate original = new TransactionTemplate(transactions);
    TransactionTemplate concurrent = new TransactionTemplate(transactions);
    concurrent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

    // When
    CollectionSeasonView locked =
        original.execute(
            status -> {
              SeasonView resolved = seasons.getOrCreate(2026L);
              concurrent.executeWithoutResult(
                  other -> {
                    seasons.lockCollectionState(season.id());
                    seasons.closeCollectionSeason(season.id());
                  });
              return seasons.lockCollectionState(resolved.id());
            });

    // Then
    assertThat(locked.collectionState()).isEqualTo(CollectionSeasonStateEnum.CLOSED);
  }

  @Test
  @DisplayName("Uses the latest reliable match start inside the pool's current fast window")
  void selectsLatestStartWithinWindow() {
    // Given
    SeasonView season = seasons.getOrCreate(2026L);
    PoolView pool = pool(season, "A", null, CollectionProviderEnum.FFVB);
    Instant now = Instant.parse("2026-10-19T10:00:00Z");
    sql.update(
        "UPDATE sporting_pool SET setting_division_id = ?, setting_format = '_6X6', setting_gender = 'MIXED', calendar_url = 'https://www.ffvb.org/calendar' WHERE id = ?",
        DIVISION,
        pool.id());
    Map<String, Instant> starts =
        Map.of(
            "earlier", Instant.parse("2026-10-19T08:00:00Z"),
            "latest", Instant.parse("2026-10-19T10:30:00Z"),
            "outside", Instant.parse("2026-10-19T12:00:00Z"));
    for (Map.Entry<String, Instant> start : starts.entrySet()) {
      MatchView match =
          identities.identifyMatch(
              pool.id(), start.getKey(), ffvb("Home", "0001"), ffvb("Away", "0002"));
      sql.update(
          "UPDATE sporting_match SET reliable_start = ? WHERE id = ?",
          Timestamp.from(start.getValue()),
          match.id());
    }

    // When
    List<AcquisitionReference> references =
        acquisitionReads.acquisitionPools(
            season.id(),
            CollectionProviderEnum.FFVB,
            "LIG",
            false,
            schedules.window(CollectionProviderEnum.FFVB, now),
            null);

    // Then
    assertThat(references)
        .singleElement()
        .satisfies(
            reference -> {
              assertThat(reference.poolId()).isEqualTo(pool.id());
              assertThat(reference.kind()).isEqualTo(CollectionTargetKindEnum.CALENDAR);
              assertThat(reference.quietWindowEligible()).isFalse();
              assertThat(reference.fastWindowEndsAt())
                  .isEqualTo(Instant.parse("2026-10-19T14:30:00Z"));
            });
  }

  @ParameterizedTest(name = "start offset {0}s, date {1}, present {2}, quiet {3}")
  @CsvSource({
    "-86401,,true,true",
    "-86400,,true,false",
    "86400,,true,false",
    "86401,,true,true",
    "0,,false,true",
    ",2026-10-24,true,true",
    ",2026-10-25,true,false",
    ",2026-10-26,true,true",
    ",2026-10-25,false,true"
  })
  @DisplayName("Only nearby present FFVB matches or a Paris date today protect both pool reads")
  void checksPoolProximity(Long offset, LocalDate date, boolean present, boolean quiet) {
    // Given Paris has already crossed midnight on the day the clocks change.
    Instant now = Instant.parse("2026-10-24T22:30:00Z");
    SeasonView season = seasons.getOrCreate(2026L);
    PoolView pool = pool(season, "A", null, CollectionProviderEnum.FFVB);
    sql.update(
        """
        UPDATE sporting_pool SET setting_division_id = ?, setting_format = '_6X6',
          setting_gender = 'MIXED', calendar_url = 'https://www.ffvb.org/calendar',
          standings_url = 'https://www.ffvb.org/standings' WHERE id = ?
        """,
        DIVISION,
        pool.id());
    MatchView match =
        identities.identifyMatch(pool.id(), "M1", ffvb("Home", "0001"), ffvb("Away", "0002"));
    sql.update(
        "UPDATE sporting_match SET reliable_start = ?, local_date = ?, present = ? WHERE id = ?",
        offset == null ? null : Timestamp.from(now.plusSeconds(offset)),
        date,
        present,
        match.id());

    // When
    List<AcquisitionReference> references =
        acquisitionReads.acquisitionPools(
            season.id(),
            CollectionProviderEnum.FFVB,
            "LIG",
            false,
            schedules.window(CollectionProviderEnum.FFVB, now),
            null);

    // Then
    assertThat(references)
        .extracting(AcquisitionReference::kind)
        .containsExactly(CollectionTargetKindEnum.CALENDAR, CollectionTargetKindEnum.STANDINGS);
    assertThat(references)
        .allSatisfy(
            reference -> {
              assertThat(reference.quietWindowEligible()).isEqualTo(quiet);
              assertThat(reference.fastWindowEndsAt()).isNull();
            });
  }

  @Test
  @DisplayName(
      "Reuses canonical years and cross-season clubs while keeping seasonal teams separate")
  void separatesSeasons() {
    // Given
    SeasonView first = seasons.getOrCreate(2026L);
    SeasonView next = seasons.getOrCreate(2027L);
    PoolView firstPool = pool(first, "A", null, CollectionProviderEnum.FFVB);
    PoolView nextPool = pool(next, "A", null, CollectionProviderEnum.FFVB);

    // When
    MatchView firstMatch =
        identities.identifyMatch(
            firstPool.id(), "M1", ffvb("Synthetic home", "0001"), ffvb("Synthetic away", "0002"));
    MatchView nextMatch =
        identities.identifyMatch(
            nextPool.id(), "M1", ffvb("Synthetic home", "0001"), ffvb("Synthetic away", "0002"));

    // Then
    assertThat(seasons.getOrCreate(2026L)).isEqualTo(first);
    assertThat(first.label()).isEqualTo("2026/2027");
    assertThat(firstMatch.id()).isNotEqualTo(nextMatch.id());
    TeamView firstTeam = acquisitionReads.team(firstMatch.homeTeamId()).orElseThrow();
    TeamView nextTeam = acquisitionReads.team(nextMatch.homeTeamId()).orElseThrow();
    assertThat(firstTeam.id()).isNotEqualTo(nextTeam.id());
    assertThat(firstTeam.clubId()).isEqualTo(nextTeam.clubId());
    assertThat(reads.club(firstTeam.clubId()).orElseThrow().reference()).isEqualTo("0001");
    assertThat(reads.club(firstTeam.clubId()).orElseThrow().sourceName()).isNull();
  }

  @Test
  @DisplayName(
      "Shares one contextual team across compatible pools and retains distinct named teams")
  void sharesCompatibleTeams() {
    // Given
    SeasonView season = seasons.getOrCreate(2026L);
    PoolView first = pool(season, "A", null, CollectionProviderEnum.FFVB);
    PoolView second = pool(season, "B", null, CollectionProviderEnum.FFVB);

    // When
    MatchView one =
        identities.identifyMatch(
            first.id(), "M1", ffvb("Saint d’Or 1", "0001"), ffvb("Visitors", "0002"));
    MatchView two =
        identities.identifyMatch(
            second.id(), "M2", ffvb("SAINT  D'OR 1", "0001"), ffvb("Saint d’Or 2", "0001"));

    // Then
    assertThat(one.homeTeamId()).isEqualTo(two.homeTeamId());
    assertThat(two.homeTeamId()).isNotEqualTo(two.awayTeamId());
    assertThat(
            sql.queryForObject(
                "SELECT COUNT(*) FROM sporting_participation WHERE team_id = ?",
                Long.class,
                one.homeTeamId()))
        .isEqualTo(2L);
    assertThat(acquisitionReads.team(two.homeTeamId()).orElseThrow().sourceName())
        .isEqualTo("SAINT  D'OR 1");
  }

  @Test
  @DisplayName(
      "Keeps match references scoped to pools independently from dates and participant pairs")
  void scopesMatchReferences() {
    // Given
    SeasonView season = seasons.getOrCreate(2026L);
    PoolView first = pool(season, "A", null, CollectionProviderEnum.FFVB);
    PoolView second = pool(season, "A", "tour-2", CollectionProviderEnum.FFVB);
    MatchView match =
        identities.identifyMatch(first.id(), "M1", ffvb("Home", "0001"), ffvb("Away", "0002"));
    sql.update("UPDATE sporting_match SET local_date = DATE '2027-02-01' WHERE id = ?", match.id());

    // When
    MatchView postponed =
        identities.identifyMatch(first.id(), "M1", ffvb("Home", "0001"), ffvb("Away", "0002"));
    MatchView repeated =
        identities.identifyMatch(first.id(), "M2", ffvb("Home", "0001"), ffvb("Away", "0002"));
    MatchView otherContext =
        identities.identifyMatch(second.id(), "M1", ffvb("Home", "0001"), ffvb("Away", "0002"));

    // Then
    assertThat(postponed).isEqualTo(match);
    assertThat(repeated.id()).isNotEqualTo(match.id());
    assertThat(otherContext.id()).isNotEqualTo(match.id());
    assertThat(
            sql.queryForObject(
                "SELECT local_date FROM sporting_match WHERE id = ?", LocalDate.class, match.id()))
        .isEqualTo(LocalDate.of(2027, 2, 1));
    assertThat(
            sql.queryForObject(
                "SELECT local_date FROM sporting_match WHERE id = ?",
                LocalDate.class,
                repeated.id()))
        .isNull();
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "NULL",
      textBlock =
          """
      NULL, NULL
      tour-1, NULL
      NULL, group-1
      tour-1, group-1
      """)
  @DisplayName("Resolves the native pool identity with present or absent tour and group")
  void resolvesOptionalPoolContext(String tour, String group) {
    // Given
    SeasonView season = seasons.getOrCreate(2026L);
    PoolKey key =
        new PoolKey(
            CollectionProviderEnum.FFVB, season.id(), "LIG", "competition", tour, group, "A");
    SportingClassification classification =
        new SportingClassification(DIVISION, SportFormatEnum._6X6, SportGenderEnum.MIXED);
    PoolView existing = identities.createPool(key, "pack", "Synthetic pool", classification);

    // When
    PoolView repeated =
        new TransactionTemplate(transactions).execute(status -> store.pool(key).orElseThrow());

    // Then
    assertThat(repeated).isEqualTo(existing);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_pool", Long.class)).isEqualTo(1L);
  }

  @Test
  @DisplayName("Preserves known matches when an FFVB participant cannot be associated")
  void refusesUnrecognizedReplacement() {
    // Given
    PoolView pool = pool(seasons.getOrCreate(2026L), "A", null, CollectionProviderEnum.FFVB);
    MatchView match =
        identities.identifyMatch(pool.id(), "M1", ffvb("Home 1", "0001"), ffvb("Away", "0002"));

    // When / Then
    assertThatThrownBy(
            () ->
                identities.identifyMatch(
                    pool.id(), "M1", ffvb("Home 2", "0001"), ffvb("Away", "0002")))
        .isInstanceOf(UnresolvedSportingIdentityException.class);
    assertThat(acquisitionReads.match(match.id())).contains(match);
    assertThat(acquisitionReads.team(match.homeTeamId()).orElseThrow().sourceName())
        .isEqualTo("Home 1");
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_team", Long.class)).isEqualTo(2L);
  }

  @Test
  @DisplayName("Uses scoped verified aliases without merging a similarly named club")
  void resolvesVerifiedAlias() {
    // Given
    PoolView pool = pool(seasons.getOrCreate(2026L), "A", null, CollectionProviderEnum.FFVB);
    MatchView match =
        identities.identifyMatch(pool.id(), "M1", ffvb("Home 1", "0001"), ffvb("Away", "0002"));
    sql.update(
        "INSERT INTO sporting_team_alias(team_id, season_id, organizer_reference, competition_reference, comparison_name) VALUES (?, ?, 'LIG', 'competition', 'renamed home')",
        match.homeTeamId(),
        pool.key().seasonId());

    // When
    MatchView renamed =
        identities.identifyMatch(
            pool.id(), "M1", ffvb("Renamed home", "0001"), ffvb("Away", "0002"));
    MatchView otherClub =
        identities.identifyMatch(
            pool.id(), "M2", ffvb("Renamed home", "0003"), ffvb("Away", "0002"));

    // Then
    assertThat(renamed).isEqualTo(match);
    assertThat(otherClub.homeTeamId()).isNotEqualTo(match.homeTeamId());
    assertThat(acquisitionReads.team(match.homeTeamId()).orElseThrow().sourceName())
        .isEqualTo("Renamed home");
  }

  @Test
  @DisplayName("Keeps qualified LNV teams through labels and optional club association")
  void preservesProfessionalIdentity() {
    // Given
    PoolView pool = pool(seasons.getOrCreate(2026L), "phase", null, CollectionProviderEnum.LNV);
    MatchView match =
        identities.identifyMatch(
            pool.id(),
            "M1",
            new TeamCandidate("T1", "Home", null, null),
            new TeamCandidate("T2", "Away", null, null));
    assertThat(acquisitionReads.team(match.homeTeamId()).orElseThrow().clubId()).isNull();

    // When
    MatchView renamed =
        identities.identifyMatch(
            pool.id(),
            "M1",
            new TeamCandidate("T1", "Renamed home", null, null),
            new TeamCandidate("T2", "Away", null, null));

    // Then
    assertThat(renamed).isEqualTo(match);
    assertThat(acquisitionReads.team(match.homeTeamId()).orElseThrow().sourceName())
        .isEqualTo("Renamed home");
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_club", Long.class)).isZero();
  }

  @Test
  @DisplayName("An exact LNV reversal still requires verification")
  void refusesProfessionalReversal() {
    PoolView pool = pool(seasons.getOrCreate(2026L), "phase", null, CollectionProviderEnum.LNV);
    TeamCandidate home = new TeamCandidate("T1", "Home", null, null);
    TeamCandidate away = new TeamCandidate("T2", "Away", null, null);
    MatchView match = identities.identifyMatch(pool.id(), "M1", home, away);

    assertThatThrownBy(() -> identities.identifyMatch(pool.id(), "M1", away, home))
        .isInstanceOf(UnresolvedSportingIdentityException.class)
        .hasMessage("REVERSED_PARTICIPANTS");
    assertThat(acquisitionReads.match(match.id())).contains(match);
  }

  @Test
  @DisplayName("Refuses to replace a retained LNV participant with a same-named established TeamID")
  void refusesDifferentProfessionalParticipant() {
    // Given
    UUID season = seasons.getOrCreate(2026L).id();
    PoolView pool =
        identities.createPool(
            new PoolKey(CollectionProviderEnum.LNV, season, "901", "901", null, null, "902"),
            "901",
            "Regular season",
            new SportingClassification(DIVISION, SportFormatEnum._6X6, SportGenderEnum.MIXED));
    TeamCandidate away = new TeamCandidate("T2", "Away", null, null);
    TeamCandidate otherHome = new TeamCandidate("T3", "Home", null, null);
    MatchView first =
        identities.identifyMatch(
            pool.id(), "M1", new TeamCandidate("T1", "Home", null, null), away);
    MatchView second = identities.identifyMatch(pool.id(), "M2", otherHome, away);

    // When / Then
    assertThatThrownBy(() -> identities.identifyMatch(pool.id(), "M1", otherHome, away))
        .isInstanceOf(UnresolvedSportingIdentityException.class);
    assertThat(acquisitionReads.match(first.id())).contains(first);
    assertThat(second.homeTeamId()).isNotEqualTo(first.homeTeamId());
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_team", Long.class)).isEqualTo(3L);
  }

  @Test
  @DisplayName(
      "Reuses LNV TeamIDs across phases of one championship and scopes them across championships")
  void scopesProfessionalIdentityToChampionship() {
    // Given
    UUID season = seasons.getOrCreate(2026L).id();
    SportingClassification classification =
        new SportingClassification(DIVISION, SportFormatEnum._6X6, SportGenderEnum.MIXED);
    PoolView regular =
        identities.createPool(
            new PoolKey(CollectionProviderEnum.LNV, season, "A", "A", null, "1", "regular"),
            "A",
            "Regular season",
            classification);
    PoolView playoff =
        identities.createPool(
            new PoolKey(CollectionProviderEnum.LNV, season, "A", "A", null, "2", "playoff"),
            "A",
            "Playoff",
            classification);
    PoolView other =
        identities.createPool(
            new PoolKey(CollectionProviderEnum.LNV, season, "B", "B", null, "1", "regular"),
            "B",
            "Other championship",
            classification);
    TeamCandidate home = new TeamCandidate("T1", "Home", null, null);
    TeamCandidate away = new TeamCandidate("T2", "Away", null, null);

    // When
    MatchView first = identities.identifyMatch(regular.id(), "M1", home, away);
    MatchView later = identities.identifyMatch(playoff.id(), "M1", home, away);
    MatchView different = identities.identifyMatch(other.id(), "M1", home, away);

    // Then
    assertThat(later.homeTeamId()).isEqualTo(first.homeTeamId());
    assertThat(later.awayTeamId()).isEqualTo(first.awayTeamId());
    assertThat(different.homeTeamId()).isNotEqualTo(first.homeTeamId());
    assertThat(different.awayTeamId()).isNotEqualTo(first.awayTeamId());
  }

  @Test
  @DisplayName("Rolls back a complete encounter when the other FFVB club cannot be identified")
  void rollsBackUnidentifiedClub() {
    // Given
    PoolView pool = pool(seasons.getOrCreate(2026L), "A", null, CollectionProviderEnum.FFVB);

    // When / Then
    assertThatThrownBy(
            () ->
                identities.identifyMatch(pool.id(), "M1", ffvb("Home", "0001"), ffvb("Away", null)))
        .isInstanceOf(UnresolvedSportingIdentityException.class);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_club", Long.class)).isZero();
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_team", Long.class)).isZero();
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Long.class)).isZero();
  }

  @Test
  @DisplayName("Rejects a verified alias outside its qualified competition")
  void confinesAliasContext() {
    // Given
    SeasonView season = seasons.getOrCreate(2026L);
    PoolView first = pool(season, "A", null, CollectionProviderEnum.FFVB);
    PoolView other =
        identities.createPool(
            new PoolKey(
                CollectionProviderEnum.FFVB,
                season.id(),
                "LIG",
                "other-competition",
                null,
                null,
                "A"),
            "pack",
            "Synthetic pool",
            first.classification());
    MatchView match =
        identities.identifyMatch(first.id(), "M1", ffvb("Home", "0001"), ffvb("Away", "0002"));
    MatchView otherMatch =
        identities.identifyMatch(other.id(), "M1", ffvb("Home", "0001"), ffvb("Away", "0002"));
    sql.update(
        "INSERT INTO sporting_team_alias(team_id, season_id, organizer_reference, competition_reference, comparison_name) VALUES (?, ?, 'LIG', 'competition', 'renamed home')",
        match.homeTeamId(),
        season.id());

    // When / Then
    assertThatThrownBy(
            () ->
                identities.identifyMatch(
                    other.id(), "M1", ffvb("Renamed home", "0001"), ffvb("Away", "0002")))
        .isInstanceOf(UnresolvedSportingIdentityException.class);
    assertThat(acquisitionReads.match(otherMatch.id())).contains(otherMatch);
    assertThat(acquisitionReads.team(match.homeTeamId()).orElseThrow().sourceName())
        .isEqualTo("Home");
  }

  @Test
  @DisplayName(
      "Retains a technical professional club association without transferring it to another season")
  void retainsOptionalProfessionalClub() {
    // Given
    PoolView pool = pool(seasons.getOrCreate(2026L), "phase", null, CollectionProviderEnum.LNV);
    MatchView match =
        identities.identifyMatch(
            pool.id(),
            "M1",
            new TeamCandidate("T1", "Home", null, null),
            new TeamCandidate("T2", "Away", null, null));
    UUID club = UUID.fromString("00000000-0000-4000-8000-000000000020");
    sql.update(
        "INSERT INTO sporting_club(id, provider, reference) VALUES (?, 'FFVB', '0001')", club);
    sql.update("UPDATE sporting_team SET club_id = ? WHERE id = ?", club, match.homeTeamId());
    PoolView next = pool(seasons.getOrCreate(2027L), "phase", null, CollectionProviderEnum.LNV);

    // When
    MatchView current =
        identities.identifyMatch(
            pool.id(),
            "M1",
            new TeamCandidate("T1", "Renamed home", null, null),
            new TeamCandidate("T2", "Away", null, null));
    MatchView newSeason =
        identities.identifyMatch(
            next.id(),
            "M1",
            new TeamCandidate("T1", "Renamed home", null, null),
            new TeamCandidate("T2", "Away", null, null));

    // Then
    assertThat(current.id()).isEqualTo(match.id());
    assertThat(acquisitionReads.team(current.homeTeamId()).orElseThrow().clubId()).isEqualTo(club);
    assertThat(newSeason.homeTeamId()).isNotEqualTo(current.homeTeamId());
    assertThat(acquisitionReads.team(newSeason.homeTeamId()).orElseThrow().clubId()).isNull();
  }

  @Test
  @DisplayName("Enforces FFVB uniqueness at database commit, independently from lookup")
  void enforcesTeamUniqueness() {
    // Given
    PoolView pool = pool(seasons.getOrCreate(2026L), "A", null, CollectionProviderEnum.FFVB);
    MatchView match =
        identities.identifyMatch(pool.id(), "M1", ffvb("Home", "0001"), ffvb("Away", "0002"));
    TeamView home = acquisitionReads.team(match.homeTeamId()).orElseThrow();
    TransactionTemplate transaction = new TransactionTemplate(transactions);

    // When / Then
    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    state -> store.createTeam(pool, home.clubId(), ffvb("Home", "0001"), "home")))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasStackTraceContaining("uk_team_ffvb");
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_team", Long.class)).isEqualTo(2L);
  }

  @Test
  @DisplayName(
      "Enforces LNV uniqueness by championship and native TeamID independently from label or club")
  void enforcesProfessionalUniqueness() {
    // Given
    PoolView pool = pool(seasons.getOrCreate(2026L), "phase", null, CollectionProviderEnum.LNV);
    identities.identifyMatch(
        pool.id(),
        "M1",
        new TeamCandidate("T1", "Home", null, null),
        new TeamCandidate("T2", "Away", null, null));
    TransactionTemplate transaction = new TransactionTemplate(transactions);

    // When / Then
    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    state ->
                        store.createTeam(
                            pool,
                            null,
                            new TeamCandidate("T1", "Different label", null, null),
                            "different label")))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasStackTraceContaining("uk_team_lnv");
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_team", Long.class)).isEqualTo(2L);
  }

  @Test
  @DisplayName("Treats absent tour and group as one unique native pool context")
  void enforcesOptionalPoolContextUniqueness() {
    // Given
    PoolView pool = pool(seasons.getOrCreate(2026L), "A", null, CollectionProviderEnum.FFVB);
    TransactionTemplate transaction = new TransactionTemplate(transactions);

    // When / Then
    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    state ->
                        store.createPool(
                            pool.key(), "pack", "Changed label", pool.classification())))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasStackTraceContaining("uk_pool_identity");
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_pool", Long.class)).isEqualTo(1L);
  }

  @Test
  @DisplayName("Keeps one canonical row per qualified sporting start year")
  void enforcesCanonicalSeasonUniqueness() {
    // Given
    seasons.getOrCreate(2026L);
    TransactionTemplate transaction = new TransactionTemplate(transactions);

    // When / Then
    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    state -> store.createSeason(2026L, "Another provider label")))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasStackTraceContaining("uk_season_identity");
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_season", Long.class))
        .isEqualTo(1L);
  }

  @Test
  @DisplayName("Rejects a division name differing only by case")
  void protectsDivisionName() {
    // Given
    UUID other = UUID.fromString("00000000-0000-4000-8000-000000000011");

    // When / Then
    assertThatThrownBy(
            () ->
                sql.update(
                    "INSERT INTO sporting_division(id, name, active, color) VALUES (?, 'SYNTHETIC DIVISION', TRUE, '#112233')",
                    other))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThat(reads.division(DIVISION).orElseThrow().name()).isEqualTo("Synthetic division");
    assertThat(reads.division(other)).isEmpty();
  }

  @Test
  @DisplayName("Keeps controlled search terms unique on their real division owner")
  void protectsDivisionTerms() {
    // Given
    sql.update(
        "INSERT INTO sporting_division_term(division_id, term) VALUES (?, 'National')", DIVISION);

    // When / Then
    assertThatThrownBy(
            () ->
                sql.update(
                    "INSERT INTO sporting_division_term(division_id, term) VALUES (?, 'National')",
                    DIVISION))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThat(reads.division(DIVISION).orElseThrow().searchTerms()).containsExactly("National");
  }

  @Test
  @DisplayName("Rejects a participation whose team owner does not exist")
  void enforcesOwnerForeignKeys() {
    // Given
    PoolView pool = pool(seasons.getOrCreate(2026L), "A", null, CollectionProviderEnum.FFVB);

    // When / Then
    assertThatThrownBy(
            () ->
                sql.update(
                    "INSERT INTO sporting_participation(id, team_id, pool_id, current) VALUES (?, ?, ?, TRUE)",
                    UUID.fromString("00000000-0000-4000-8000-000000000030"),
                    UUID.fromString("00000000-0000-4000-8000-000000000031"),
                    pool.id()))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_participation", Long.class))
        .isZero();
  }

  @Test
  @DisplayName(
      "Rolls back the losing cross-season club creation without replay or partial identities")
  void isolatesConcurrentClubCreation() throws Exception {
    // Given
    PoolView first = pool(seasons.getOrCreate(2026L), "A", null, CollectionProviderEnum.FFVB);
    UUID otherDivision = UUID.fromString("00000000-0000-4000-8000-000000000011");
    sql.update(
        "INSERT INTO sporting_division(id, name, active, color) VALUES (?, 'Other division', TRUE, '#112233')",
        otherDivision);
    PoolView second =
        identities.createPool(
            new PoolKey(
                CollectionProviderEnum.FFVB,
                seasons.getOrCreate(2027L).id(),
                "LIG",
                "competition",
                null,
                null,
                "A"),
            "pack",
            "Synthetic pool",
            new SportingClassification(otherDivision, SportFormatEnum._6X6, SportGenderEnum.MIXED));
    CyclicBarrier bothRead = new CyclicBarrier(2);
    // Configure Mockito without entering transaction advice; application actions retain their
    // proxy.
    JpaSportingStore persistence = AopTestUtils.getUltimateTargetObject(store);
    doAnswer(
            invocation -> {
              Object existing = invocation.callRealMethod();
              bothRead.await(10, TimeUnit.SECONDS);
              return existing;
            })
        .when(persistence)
        .club(CollectionProviderEnum.FFVB, "race-club");

    try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
      // When
      Future<MatchView> one =
          workers.submit(
              () ->
                  identities.identifyMatch(
                      first.id(), "M1", ffvb("Home", "race-club"), ffvb("Away", "away-one")));
      Future<MatchView> two =
          workers.submit(
              () ->
                  identities.identifyMatch(
                      second.id(), "M1", ffvb("Home", "race-club"), ffvb("Away", "away-two")));
      List<Object> outcomes = List.of(outcome(one), outcome(two));

      // Then
      assertThat(outcomes.stream().filter(MatchView.class::isInstance)).hasSize(1);
      assertThat(outcomes.stream().filter(DataIntegrityViolationException.class::isInstance))
          .hasSize(1);
      assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Long.class))
          .isEqualTo(1L);
      assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_team", Long.class))
          .isEqualTo(2L);
      assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_club", Long.class))
          .isEqualTo(2L);
    }
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({"FFVB,,0001,,0002", "LNV,T1,,T2,"})
  @DisplayName("Shares the same participants across concurrently accepted compatible pools")
  void sharesTeamsDuringConcurrentAcceptance(
      CollectionProviderEnum provider,
      String homeReference,
      String homeClub,
      String awayReference,
      String awayClub)
      throws Exception {
    // Given
    UUID season = seasons.getOrCreate(2026L).id();
    SportingClassification classification =
        new SportingClassification(DIVISION, SportFormatEnum._6X6, SportGenderEnum.MIXED);
    PoolView firstPool =
        identities.createPool(
            new PoolKey(provider, season, "LEAGUE", "LEAGUE", null, null, "A"),
            "LEAGUE",
            "Pool A",
            classification);
    PoolView secondPool =
        identities.createPool(
            new PoolKey(provider, season, "LEAGUE", "LEAGUE", null, null, "B"),
            "LEAGUE",
            "Pool B",
            classification);
    TeamCandidate home = new TeamCandidate(homeReference, "Home", homeClub, null);
    TeamCandidate away = new TeamCandidate(awayReference, "Away", awayClub, null);
    CyclicBarrier start = new CyclicBarrier(2);

    try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
      // When
      Future<MatchView> first =
          workers.submit(
              () -> {
                start.await(10, TimeUnit.SECONDS);
                return identities.identifyMatch(firstPool.id(), "M1", home, away);
              });
      Future<MatchView> second =
          workers.submit(
              () -> {
                start.await(10, TimeUnit.SECONDS);
                return identities.identifyMatch(secondPool.id(), "M1", home, away);
              });

      // Then
      MatchView firstMatch = first.get(15, TimeUnit.SECONDS);
      MatchView secondMatch = second.get(15, TimeUnit.SECONDS);
      assertThat(secondMatch.id()).isNotEqualTo(firstMatch.id());
      assertThat(secondMatch.homeTeamId()).isEqualTo(firstMatch.homeTeamId());
      assertThat(secondMatch.awayTeamId()).isEqualTo(firstMatch.awayTeamId());
      assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_team", Long.class))
          .isEqualTo(2L);
    }
  }

  @Test
  @DisplayName("Reads the committed classification only after acquiring the season lock")
  void readsClassificationAfterLock() throws Exception {
    // Given
    PoolView pool = pool(seasons.getOrCreate(2026L), "A", null, CollectionProviderEnum.FFVB);
    CompletableFuture<Void> attempted = new CompletableFuture<>();
    // Configure Mockito without entering transaction advice; application actions retain their
    // proxy.
    JpaSportingStore persistence = AopTestUtils.getUltimateTargetObject(store);
    doAnswer(
            invocation -> {
              attempted.complete(null);
              return invocation.callRealMethod();
            })
        .when(persistence)
        .lockPoolSeason(pool.id());
    TransactionTemplate correction = new TransactionTemplate(transactions);

    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      // When
      Future<MatchView> work =
          correction.execute(
              state -> {
                store.lockSeason(pool.key().seasonId());
                sql.update("UPDATE sporting_pool SET format = '_4X4' WHERE id = ?", pool.id());
                Future<MatchView> pending =
                    worker.submit(
                        () ->
                            identities.identifyMatch(
                                pool.id(), "M1", ffvb("Home", "0001"), ffvb("Away", "0002")));
                attempted.orTimeout(10, TimeUnit.SECONDS).join();
                return pending;
              });

      MatchView result = work.get(15, TimeUnit.SECONDS);

      // Then
      assertThat(acquisitionReads.team(result.homeTeamId()).orElseThrow().classification().format())
          .isEqualTo(SportFormatEnum._4X4);
      assertThat(acquisitionReads.team(result.awayTeamId()).orElseThrow().classification().format())
          .isEqualTo(SportFormatEnum._4X4);
    }
  }

  /**
   * Observes one bounded concurrent transaction, retaining its actual failure for assertions.
   *
   * @param work submitted application operation
   * @return committed identity or the transaction's actual rejection
   * @throws Exception if workers fail to finish within the test boundary
   */
  private static Object outcome(Future<MatchView> work) throws Exception {
    try {
      return work.get(15, TimeUnit.SECONDS);
    } catch (ExecutionException failure) {
      return failure.getCause();
    }
  }

  /**
   * Supplies qualified pool context while exposing the identity-changing native parts.
   *
   * @param season explicitly selected canonical season
   * @param reference native pool or phase reference
   * @param tour independently published tour, or null
   * @param provider designated sporting source
   * @return persisted pool with the test's established classification
   */
  private PoolView pool(
      SeasonView season, String reference, String tour, CollectionProviderEnum provider) {
    return identities.createPool(
        new PoolKey(provider, season.id(), "LIG", "competition", tour, null, reference),
        "pack",
        "Synthetic pool",
        new SportingClassification(DIVISION, SportFormatEnum._6X6, SportGenderEnum.MIXED));
  }

  /**
   * Keeps the FFVB club reference explicit; no club-page evidence is fabricated.
   *
   * @param name exact source team label
   * @param club qualified club reference, including leading zeros
   * @return attributable calendar participant
   */
  private static TeamCandidate ffvb(String name, String club) {
    return new TeamCandidate(null, name, club, null);
  }
}
