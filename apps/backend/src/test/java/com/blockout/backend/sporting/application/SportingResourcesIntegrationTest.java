package com.blockout.backend.sporting.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.blockout.backend.collection.application.service.AdmitCollectionCycle;
import com.blockout.backend.collection.application.service.RegisterCollectorRuntime;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.SportFormatEnum;
import com.blockout.backend.generated.ingestion.model.SportGenderEnum;
import com.blockout.backend.generated.mobile.model.ContactModeEnum;
import com.blockout.backend.generated.mobile.model.TeamLogoSelectionEnum;
import com.blockout.backend.sporting.application.ConsultationRequest.ClubSeasonRequest;
import com.blockout.backend.sporting.application.exception.SportingResourceNotFoundException;
import com.blockout.backend.sporting.application.exception.SportingValidationException;
import com.blockout.backend.sporting.application.model.PoolKey;
import com.blockout.backend.sporting.application.model.SportingClassification;
import com.blockout.backend.sporting.application.model.SportingPresentation.ContactEdit;
import com.blockout.backend.sporting.application.model.SportingPresentation.ContactField;
import com.blockout.backend.sporting.application.model.SportingPresentation.Image;
import com.blockout.backend.sporting.application.model.SportingViews.MatchView;
import com.blockout.backend.sporting.application.model.TeamCandidate;
import com.blockout.backend.sporting.application.service.ChangeClubContacts;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import com.blockout.backend.sporting.application.service.ReadSportingAcquisition;
import com.blockout.backend.sporting.application.service.RestrictClubContacts;
import com.blockout.backend.sporting.support.SportingIdentityFixture;
import com.blockout.backend.sporting.support.SportingImageFixture;
import com.blockout.backend.sporting.support.SportingIngestionFixture;
import com.blockout.backend.sporting.support.SportingIngestionFixture.Scope;
import com.blockout.backend.testsupport.InMemoryS3;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import jakarta.persistence.EntityManagerFactory;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.postgresql.PostgreSQLContainer;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

/** Real F02 identities/effective values and migrated PostgreSQL; no provider or native evidence. */
@Import({PostgresTestConfiguration.class, SportingIdentityFixture.class})
@SpringBootTest
@DisplayName("Current public sporting projections")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SportingResourcesIntegrationTest {
  @Autowired private PostgreSQLContainer database;
  @Autowired private JdbcTemplate sql;
  @MockitoSpyBean private InMemoryS3 images;
  @Autowired private EntityManagerFactory entityManagerFactory;
  @Autowired private ReadSportingResources resources;
  @Autowired private ReadSportingAcquisition acquisitionReads;
  @Autowired private SportingIdentityFixture identities;
  @Autowired private ChangeCollectionSeasons seasons;
  @Autowired private ChangeClubContacts contacts;
  @Autowired private RestrictClubContacts contactRestrictions;
  @Autowired private AdmitCollectionCycle cycles;
  @Autowired private RegisterCollectorRuntime runtimes;
  private Scope scope;
  private MatchView match;
  private UUID club;

  /**
   * Creates exact current participants through F02, with explicit synthetic accepted schedule.
   *
   * @throws Exception if disposable fixture reset fails
   */
  @BeforeEach
  void prepareOwners() throws Exception {
    SportingIngestionFixture.reset(database);
    sql.update("DELETE FROM collection_control");
    scope = SportingIngestionFixture.admit(sql, seasons, identities, cycles, runtimes);
    match =
        identities.identifyMatch(
            scope.pool(),
            "READ",
            new TeamCandidate(null, "Zulu", "00203", "Club"),
            new TeamCandidate(null, "Away", "00204", "Other"));
    club = acquisitionReads.team(match.homeTeamId()).orElseThrow().clubId();
    sql.update(
        "UPDATE sporting_match SET local_date='2026-10-24', schedule_observed_at='2026-10-20T12:00:00Z' WHERE id=?",
        match.id());
  }

  @Test
  @DisplayName("Uses effective contacts while refusing restricted source reappearance")
  void usesEffectivePermittedContacts() {
    // Given
    sql.update(
        "UPDATE sporting_club SET email='source@example.invalid', email_manual='corrected@example.invalid', email_mode='MANUAL', phone='0102030405', phone_mode='HIDDEN' WHERE id=?",
        club);

    // When
    ConsultationViews.ClubDetail corrected = resources.club(club);
    contactRestrictions.restrict(club, Set.of(ContactField.EMAIL));
    sql.update("UPDATE sporting_club SET email='reappeared@example.invalid' WHERE id=?", club);
    ConsultationViews.ClubDetail restricted = resources.club(club);

    // Then
    assertThat(corrected.contacts().email()).isEqualTo("corrected@example.invalid");
    assertThat(corrected.contacts().phone()).isNull();
    assertThat(restricted.contacts().email()).isNull();
  }

  @Test
  @DisplayName("A website correction with an invalid port cannot replace the last usable URL")
  void refusesUnusableWebsiteCorrection() {
    // Given
    UUID operator = UUID.randomUUID();
    sql.update(
        "INSERT INTO account(id,issuer,subject,username,email) VALUES (?, ?, ?, ?, ?)",
        operator,
        "https://identity.example.invalid/",
        operator.toString(),
        "ClubOperator",
        "club@example.invalid");
    sql.update(
        "INSERT INTO account_permission(account_id,permission) VALUES (?, 'sporting-presentation.manage')",
        operator);
    URI website = URI.create("https://club.example.invalid:65535/");
    contacts.correct(
        operator,
        club,
        Map.of(ContactField.WEBSITE, new ContactEdit(ContactModeEnum.MANUAL, website.toString())));
    ContactEdit invalid =
        new ContactEdit(ContactModeEnum.MANUAL, "https://club.example.invalid:65536/");

    // When / Then
    assertThatThrownBy(
            () -> contacts.correct(operator, club, Map.of(ContactField.WEBSITE, invalid)))
        .isInstanceOf(SportingValidationException.class);
    assertThat(resources.club(club).contacts().website()).isEqualTo(website);
  }

  @Test
  @DisplayName("An unusable retained website cannot block the other public club contacts")
  void omitsUnusableWebsite() {
    // Given
    sql.update(
        "UPDATE sporting_club SET website=?, phone=? WHERE id=?",
        "https://club.example.invalid:65536/",
        "0102030405",
        club);

    // When
    ConsultationViews.Contacts current = resources.club(club).contacts();

    // Then
    assertThat(current.website()).isNull();
    assertThat(current.phone()).isEqualTo("0102030405");
  }

  @Test
  @DisplayName("Does not reuse a locality after its municipal context is restricted")
  void suppressesRestrictedLocality() {
    // Given
    sql.update(
        "UPDATE sporting_club SET municipality='Paris', municipality_mode='SOURCE', latitude=48.85, longitude=2.35 WHERE id=?",
        club);
    ConsultationViews.ClubDetail known = resources.club(club);

    // When
    contactRestrictions.restrict(club, Set.of(ContactField.CITY));
    ConsultationViews.ClubDetail restricted = resources.club(club);

    // Then
    assertThat(known.location()).isNotNull();
    assertThat(restricted.location()).isNull();
  }

  @Test
  @DisplayName("Orders future and closed club seasons from viewable teams only")
  void ordersViewableSeasons() {
    // Given
    UUID future = seasons.getOrCreate(2027).id();
    UUID past = seasons.getOrCreate(2024).id();
    UUID futurePool = pool(future, CollectionProviderEnum.FFVB, "FUTURE");
    UUID pastPool = pool(past, CollectionProviderEnum.FFVB, "PAST");
    identities.identifyMatch(
        futurePool,
        "F",
        new TeamCandidate(null, "Future", "00203", "Club"),
        new TeamCandidate(null, "Other", "00205", null));
    identities.identifyMatch(
        pastPool,
        "P",
        new TeamCandidate(null, "Past", "00203", "Club"),
        new TeamCandidate(null, "Other", "00206", null));
    sql.update("UPDATE sporting_season SET collection_state='CLOSED' WHERE id=?", past);

    // When
    ConsultationViews.ClubDetail before = resources.club(club);
    sql.update("UPDATE sporting_pool SET catalog_eligible=FALSE WHERE id=?", futurePool);
    ConsultationViews.ClubDetail after = resources.club(club);

    // Then
    assertThat(before.seasons())
        .extracting(value -> value.id())
        .containsExactly(future, scope.season(), past);
    assertThat(after.seasons())
        .extracting(value -> value.id())
        .containsExactly(scope.season(), past);
    assertThat(resources.clubTeams(new ClubSeasonRequest(club, future)).items()).isEmpty();
    assertThatThrownBy(() -> resources.clubTeams(new ClubSeasonRequest(club, UUID.randomUUID())))
        .isInstanceOf(SportingResourceNotFoundException.class);
  }

  @Test
  @DisplayName("Orders every club team by its effective name and exact UUID")
  void ordersClubTeams() {
    // Given
    MatchView second =
        identities.identifyMatch(
            scope.pool(),
            "SECOND",
            new TeamCandidate(null, "Alpha", "00203", null),
            new TeamCandidate(null, "Other", "00207", null));
    sql.update("UPDATE sporting_team SET manual_name='Aardvark' WHERE id=?", match.homeTeamId());

    // When
    ConsultationViews.ClubTeams result =
        resources.clubTeams(new ClubSeasonRequest(club, scope.season()));

    // Then
    assertThat(result.items())
        .extracting(value -> value.team().id())
        .containsExactly(match.homeTeamId(), second.homeTeamId());
    assertThat(result.items().getFirst().team().name()).isEqualTo("Aardvark");
  }

  @Test
  @DisplayName("Reading another team in the same club season adds no per-team SQL reads")
  void avoidsPerTeamLookups() {
    // Given
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean enabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long before = statistics.getPrepareStatementCount();
      resources.clubTeams(new ClubSeasonRequest(club, scope.season()));
      long singleReads = statistics.getPrepareStatementCount() - before;
      identities.identifyMatch(
          scope.pool(),
          "SECOND",
          new TeamCandidate(null, "Alpha", "00203", "Club"),
          new TeamCandidate(null, "Away", "00204", "Other"));

      // When
      before = statistics.getPrepareStatementCount();
      ConsultationViews.ClubTeams result =
          resources.clubTeams(new ClubSeasonRequest(club, scope.season()));
      long multipleReads = statistics.getPrepareStatementCount() - before;

      // Then
      assertThat(result.items()).hasSize(2);
      assertThat(multipleReads).isEqualTo(singleReads);
    } finally {
      statistics.setStatisticsEnabled(enabled);
    }
  }

  @Test
  @DisplayName("Club season discovery does not hydrate more team search inputs as history grows")
  void selectsSeasonsWithoutTeamHydration() {
    // Given
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean enabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long before = statistics.getPrepareStatementCount();
      resources.club(club);
      long singleReads = statistics.getPrepareStatementCount() - before;
      UUID future = seasons.getOrCreate(2027).id();
      UUID futurePool = pool(future, CollectionProviderEnum.FFVB, "FUTURE");
      identities.identifyMatch(
          futurePool,
          "FUTURE",
          new TeamCandidate(null, "Future", "00203", "Club"),
          new TeamCandidate(null, "Away", "00204", "Other"));

      // When
      before = statistics.getPrepareStatementCount();
      ConsultationViews.ClubDetail result = resources.club(club);
      long multipleReads = statistics.getPrepareStatementCount() - before;

      // Then
      assertThat(result.seasons())
          .extracting(value -> value.id())
          .containsExactly(future, scope.season());
      assertThat(multipleReads).isEqualTo(singleReads);
    } finally {
      statistics.setStatisticsEnabled(enabled);
    }
  }

  @Test
  @DisplayName("Keeps a professional clubless team and all visible participations")
  void keepsClublessTeam() {
    // Given
    UUID first = pool(scope.season(), CollectionProviderEnum.LNV, "PRO1");
    UUID second = pool(scope.season(), CollectionProviderEnum.LNV, "PRO2");
    TeamCandidate home = new TeamCandidate("PRO-HOME", "Professional", null, null);
    TeamCandidate away = new TeamCandidate("PRO-AWAY", "Professional away", null, null);
    MatchView professional = identities.identifyMatch(first, "PRO1", home, away);
    identities.identifyMatch(second, "PRO2", home, away);
    List<UUID> byUuid =
        List.of(first, second).stream()
            .sorted(java.util.Comparator.comparing(UUID::toString))
            .toList();
    sql.update("UPDATE sporting_pool SET manual_name='Zulu' WHERE id=?", byUuid.getFirst());
    sql.update("UPDATE sporting_pool SET manual_name='Alpha' WHERE id=?", byUuid.getLast());

    // When
    ConsultationViews.TeamDetail result = resources.team(professional.homeTeamId());

    // Then
    assertThat(result.team().professional()).isTrue();
    assertThat(result.team().club()).isNull();
    assertThat(result.participations())
        .extracting(value -> value.pool().id())
        .containsExactly(byUuid.getLast(), byUuid.getFirst());
  }

  @Test
  @DisplayName("Reads every club team beyond F02's batch size without publishing hidden seasons")
  void readsCompleteLargeClub() {
    // Given
    for (int index = 0; index < 200; index++) {
      identities.identifyMatch(
          scope.pool(),
          "LARGE-" + index,
          new TeamCandidate(null, "Team " + index, "00203", "Club"),
          new TeamCandidate(null, "Away", "00204", "Other"));
    }
    UUID hiddenSeason = seasons.getOrCreate(2024).id();
    UUID hiddenPool = pool(hiddenSeason, CollectionProviderEnum.FFVB, "HIDDEN");
    identities.identifyMatch(
        hiddenPool,
        "RETAINED",
        new TeamCandidate(null, "Retained", "00203", "Club"),
        new TeamCandidate(null, "Other", "00206", null));
    sql.update("UPDATE sporting_pool SET catalog_eligible=FALSE WHERE id=?", hiddenPool);

    // When
    ConsultationViews.ClubDetail detail = resources.club(club);
    ConsultationViews.ClubTeams teams =
        resources.clubTeams(new ClubSeasonRequest(club, scope.season()));

    // Then
    assertThat(detail.seasons()).extracting(value -> value.id()).containsExactly(scope.season());
    assertThat(teams.items()).hasSize(201);
    assertThat(teams.items()).extracting(value -> value.team().id()).doesNotHaveDuplicates();
  }

  @Test
  @DisplayName("Projects the published calendar of the match's exact professional phase")
  void readsExactProfessionalPhaseCalendar() {
    // Given
    UUID regularPool = pool(scope.season(), CollectionProviderEnum.LNV, "902");
    UUID playoffPool = pool(scope.season(), CollectionProviderEnum.LNV, "904");
    URI regularCalendar =
        URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902");
    URI playoffCalendar =
        URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=904");
    sql.update(
        "UPDATE sporting_pool SET calendar_url=? WHERE id=?",
        regularCalendar.toString(),
        regularPool);
    sql.update(
        "UPDATE sporting_pool SET calendar_url=? WHERE id=?",
        playoffCalendar.toString(),
        playoffPool);
    TeamCandidate home = new TeamCandidate("PRO-HOME", "Professional", null, null);
    TeamCandidate away = new TeamCandidate("PRO-AWAY", "Professional away", null, null);
    MatchView regular = identities.identifyMatch(regularPool, "MATCH", home, away);
    MatchView playoff = identities.identifyMatch(playoffPool, "MATCH", home, away);
    sql.update(
        "UPDATE sporting_match SET local_date='2026-10-24' WHERE id IN (?,?)",
        regular.id(),
        playoff.id());

    // When
    ConsultationViews.MatchDetail regularDetail = resources.match(regular.id());
    ConsultationViews.MatchDetail playoffDetail = resources.match(playoff.id());

    // Then
    assertThat(regularDetail.officialCalendarUrl()).isEqualTo(regularCalendar);
    assertThat(playoffDetail.officialCalendarUrl()).isEqualTo(playoffCalendar);
  }

  @Test
  @DisplayName("Preserves independent schedule result and set freshness on partial match detail")
  void preservesPartialMatch() {
    // Given
    sql.update(
        "UPDATE sporting_match SET result_state='PROVISIONAL',home_sets=1,away_sets=0,result_observed_at='2026-10-21T12:00:00Z',sets_available=TRUE,sets_observed_at='2026-10-22T12:00:00Z',venue_name='Synthetic venue',referees_available=TRUE WHERE id=?",
        match.id());
    sql.update(
        "INSERT INTO sporting_match_set(match_id,set_index,home,away) VALUES (?,0,25,20)",
        match.id());

    // When
    ConsultationViews.MatchDetail result = resources.match(match.id());

    // Then
    assertThat(result.match().home().id()).isEqualTo(match.homeTeamId());
    assertThat(result.match().pool().pool().id()).isEqualTo(scope.pool());
    assertThat(result.match().schedule().observedAt().toInstant())
        .hasToString("2026-10-20T12:00:00Z");
    assertThat(result.match().result().observedAt().toInstant())
        .hasToString("2026-10-21T12:00:00Z");
    assertThat(result.sets().observedAt().toInstant()).hasToString("2026-10-22T12:00:00Z");
    assertThat(result.referees()).isEmpty();
    assertThat(result.venueAddress()).isNull();
    assertThat(result.documents()).isEmpty();
    assertThat(result.stream()).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"local_date=NULL", "present=FALSE"})
  @DisplayName("Hides retained final results after date or whole-match withdrawal")
  void hidesWithdrawnMatch(String withdrawal) {
    // Given
    sql.update(
        "UPDATE sporting_match SET result_state='FINAL',home_sets=3,away_sets=0,"
            + withdrawal
            + " WHERE id=?",
        match.id());

    // When / Then
    assertThatThrownBy(() -> resources.match(match.id()))
        .isInstanceOf(SportingResourceNotFoundException.class);
  }

  @Test
  @DisplayName("Applies current parent restrictions to every affected resource")
  void hidesRestrictedParent() {
    // Given
    sql.update("UPDATE sporting_pool SET catalog_eligible=FALSE WHERE id=?", scope.pool());

    // When / Then
    assertThatThrownBy(() -> resources.match(match.id()))
        .isInstanceOf(SportingResourceNotFoundException.class);
    assertThatThrownBy(() -> resources.team(match.homeTeamId()))
        .isInstanceOf(SportingResourceNotFoundException.class);
    assertThatThrownBy(() -> resources.pool(scope.pool()))
        .isInstanceOf(SportingResourceNotFoundException.class);
  }

  @Test
  @DisplayName("Selects effective or automatic team artwork under current visibility")
  void selectsCurrentLogos() throws Exception {
    // Given
    Image clubImage = new Image(SportingImageFixture.image("PNG", 0x112233), "image/png");
    Image manualImage = new Image(SportingImageFixture.image("JPEG", 0x334455), "image/jpeg");
    sql.update(
        "UPDATE sporting_club SET logo_key=?, logo_sha256=?, logo_media_type='image/png' WHERE id=?",
        images.putImage(clubImage.bytes(), clubImage.mediaType()),
        clubImage.sha256(),
        club);
    sql.update(
        "UPDATE sporting_team SET logo_key=?, logo_sha256=?, logo_media_type='image/jpeg' WHERE id=?",
        images.putImage(manualImage.bytes(), manualImage.mediaType()),
        manualImage.sha256(),
        match.homeTeamId());
    doAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
              return invocation.callRealMethod();
            })
        .when(images)
        .getObjectAsBytes(any(GetObjectRequest.class));

    // When
    byte[] effective =
        resources
            .teamLogo(match.homeTeamId(), TeamLogoSelectionEnum.EFFECTIVE, manualImage.sha256())
            .bytes();
    byte[] automatic =
        resources
            .teamLogo(match.homeTeamId(), TeamLogoSelectionEnum.AUTOMATIC, clubImage.sha256())
            .bytes();

    // Then
    assertThat(effective).isEqualTo(manualImage.bytes());
    assertThat(automatic).isEqualTo(clubImage.bytes());
    assertThatThrownBy(
            () ->
                resources.teamLogo(
                    match.homeTeamId(), TeamLogoSelectionEnum.EFFECTIVE, clubImage.sha256()))
        .isInstanceOf(SportingResourceNotFoundException.class);
    sql.update(
        "UPDATE sporting_division SET active=FALSE WHERE id=?", SportingIngestionFixture.DIVISION);
    assertThatThrownBy(
            () -> resources.teamLogo(match.homeTeamId(), TeamLogoSelectionEnum.AUTOMATIC, null))
        .isInstanceOf(SportingResourceNotFoundException.class);
    assertThatThrownBy(() -> resources.divisionLogo(SportingIngestionFixture.DIVISION, null))
        .isInstanceOf(SportingResourceNotFoundException.class);
    verify(images, times(2)).getObjectAsBytes(any(GetObjectRequest.class));
  }

  /**
   * Establishes another real F02 pool without inventing classification or participation rules.
   *
   * @param season exact canonical season
   * @param provider designated sporting authority
   * @param reference unique synthetic pool reference
   * @return established pool identity
   */
  private UUID pool(UUID season, CollectionProviderEnum provider, String reference) {
    return identities
        .createPool(
            new PoolKey(provider, season, "SYNTHETIC", "COMP", null, null, reference),
            "PACK",
            reference,
            new SportingClassification(
                SportingIngestionFixture.DIVISION, SportFormatEnum._6X6, SportGenderEnum.MALE))
        .id();
  }
}
