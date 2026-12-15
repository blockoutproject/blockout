package com.blockout.backend.sporting.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.accounts.application.AccountStore;
import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionState;
import com.blockout.backend.collection.application.service.AdmitCollectionCycle;
import com.blockout.backend.collection.application.service.ReadCollectionWork;
import com.blockout.backend.collection.application.service.RegisterCollectorRuntime;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.GeocodingOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.backend.generated.mobile.model.ClubContactsResponse;
import com.blockout.backend.generated.mobile.model.ContactFieldRequest;
import com.blockout.backend.generated.mobile.model.ContactModeEnum;
import com.blockout.backend.generated.mobile.model.LogoActionEnum;
import com.blockout.backend.generated.mobile.model.SetClubContactsRequest;
import com.blockout.backend.generated.mobile.model.TeamLogoSelectionEnum;
import com.blockout.backend.sporting.application.exception.SportingConflictException;
import com.blockout.backend.sporting.application.exception.SportingResourceNotFoundException;
import com.blockout.backend.sporting.application.exception.SportingValidationException;
import com.blockout.backend.sporting.application.model.ClubAcquisitionReference;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.ObservationOrder;
import com.blockout.backend.sporting.application.model.ObservationOutcome;
import com.blockout.backend.sporting.application.model.PoolKey;
import com.blockout.backend.sporting.application.model.SportingPresentation;
import com.blockout.backend.sporting.application.model.SportingPresentation.ClubObservation;
import com.blockout.backend.sporting.application.model.SportingPresentation.ContactEdit;
import com.blockout.backend.sporting.application.model.SportingPresentation.ContactField;
import com.blockout.backend.sporting.application.model.SportingPresentation.ContactValue;
import com.blockout.backend.sporting.application.model.SportingPresentation.Contacts;
import com.blockout.backend.sporting.application.model.SportingPresentation.Edit;
import com.blockout.backend.sporting.application.model.SportingPresentation.Image;
import com.blockout.backend.sporting.application.model.SportingPresentation.LocalityObservation;
import com.blockout.backend.sporting.application.model.SportingViews.DivisionDetail;
import com.blockout.backend.sporting.application.model.SportingViews.MatchView;
import com.blockout.backend.sporting.application.model.SportingVisibility.Kind;
import com.blockout.backend.sporting.application.model.TeamCandidate;
import com.blockout.backend.sporting.application.port.SportingStore;
import com.blockout.backend.sporting.application.service.ChangeClubContacts;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import com.blockout.backend.sporting.application.service.ChangeDivisionLifecycle;
import com.blockout.backend.sporting.application.service.ChangeSportingClassification;
import com.blockout.backend.sporting.application.service.ChangeSportingPresentation;
import com.blockout.backend.sporting.application.service.ReadSportingAcquisition;
import com.blockout.backend.sporting.application.service.ReadSportingConfiguration;
import com.blockout.backend.sporting.application.service.ReadSportingData;
import com.blockout.backend.sporting.application.service.RestrictClubContacts;
import com.blockout.backend.sporting.application.service.ValidateSportingImage;
import com.blockout.backend.sporting.ingestion.SportingIngestion;
import com.blockout.backend.sporting.ingestion.SportingIngestion.SourceTarget;
import com.blockout.backend.sporting.support.SportingIdentityFixture;
import com.blockout.backend.sporting.support.SportingImageFixture;
import com.blockout.backend.sporting.support.SportingIngestionFixture;
import com.blockout.backend.sporting.support.SportingIngestionFixture.Scope;
import com.blockout.backend.testsupport.InMemoryS3;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import com.blockout.backend.testsupport.PostgresTestDatabase;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openapitools.jackson.nullable.JsonNullable;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import tools.jackson.databind.json.JsonMapper;

/** Proves presentation transactions and current reads against explicitly migrated PostgreSQL. */
@Import({PostgresTestConfiguration.class, SportingIdentityFixture.class})
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
@DisplayName("Atomic sporting presentation")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SportingPresentationIntegrationTest {
  @Autowired private PostgreSQLContainer database;
  @MockitoSpyBean private InMemoryS3 images;
  @MockitoSpyBean private SportingProjectionChanges projectionChanges;
  @Autowired private com.blockout.backend.access.application.CurrentPermissions permissions;
  @Autowired private MockMvc mvc;
  @Autowired private JsonMapper json;
  @Autowired private ReadSportingData reads;
  @Autowired private ReadSportingResources resources;
  @Autowired private SportingStore sportingStore;
  @Autowired private ReadSportingAcquisition acquisitionReads;
  @Autowired private SportingIdentityFixture identities;
  @Autowired private ChangeCollectionSeasons seasons;
  @Autowired private AdmitCollectionCycle cycles;
  @Autowired private RegisterCollectorRuntime runtimes;
  @Autowired private ReadCollectionWork collectionWork;
  @Autowired private AccountStore accounts;
  @Autowired private JdbcTemplate sql;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private ChangeDivisionLifecycle divisions;
  @Autowired private ChangeSportingClassification classifications;
  @Autowired private ReadSportingConfiguration configurationReads;
  @Autowired private SportingIngestion ingestion;
  @Autowired private ApplicationEvents events;
  @Autowired private ChangeClubContacts details;
  @Autowired private RestrictClubContacts contactRestrictions;

  @Autowired private ChangeSportingPresentation presentation;

  private Scope scope;
  private UUID account;
  private UUID club;
  private UUID team;

  /**
   * Establishes a real F01 cycle and an explicitly granted synthetic operator.
   *
   * @throws Exception if isolated fixture reset fails
   */
  @BeforeEach
  void prepareOwners() throws Exception {
    SportingIngestionFixture.reset(database);
    sql.update("DELETE FROM collection_control");
    sql.update("DELETE FROM account");
    scope = SportingIngestionFixture.admit(sql, seasons, identities, cycles, runtimes);
    account =
        new TransactionTemplate(transactions)
            .execute(
                state ->
                    accounts
                        .create(
                            "https://identity.example.invalid/",
                            "auth0|presentation",
                            "Operator_193",
                            "operator@example.invalid")
                        .id());
    sql.update(
        "INSERT INTO account_permission(account_id,permission) VALUES (?, 'sporting-presentation.manage')",
        account);
    team =
        identities
            .identifyMatch(
                scope.pool(),
                "PRESENTATION",
                new TeamCandidate(null, "Home", "00193", "Club"),
                new TeamCandidate(null, "Away", "00194", "Other"))
            .homeTeamId();
    club = acquisitionReads.team(team).orElseThrow().clubId();
  }

  @Test
  @DisplayName("Publishes a manual pool name while preserving the independent source label")
  void publishesIndependentManualPoolName() throws Exception {
    // Given
    UUID pool = scope.pool();

    // When
    mvc.perform(
            put("/administration/pools/{id}/presentation", pool)
                .with(operator())
                .contentType("application/json")
                .content("{\"manualName\":\"Manual pool\",\"manualShortName\":null}"))
        .andExpect(status().isOk());

    // Then
    assertThat(reads.indexInputs(Kind.POOL, Set.of(pool)))
        .singleElement()
        .satisfies(
            value -> {
              assertThat(value.effectiveName()).isEqualTo("Manual pool");
              assertThat(value.sourceName()).isEqualTo("Synthetic pool");
            });
  }

  @Test
  @DisplayName("Keeps independent team names across source refresh and restoration")
  void preservesIndependentNames() {
    // Given
    presentation.set(
        account,
        SportingProjectionChanges.Kind.TEAM,
        team,
        new Edit("Manual full", "Manual short", LogoActionEnum.KEEP, null));

    // When
    identities.identifyMatch(
        scope.pool(),
        "PRESENTATION",
        new TeamCandidate(null, "HOME", "00193", "Club"),
        new TeamCandidate(null, "Away", "00194", "Other"));
    SportingPresentation.View refreshed =
        configurationReads.presentation(account, SportingProjectionChanges.Kind.TEAM, team);
    SportingPresentation.View restored =
        presentation.set(
            account,
            SportingProjectionChanges.Kind.TEAM,
            team,
            new Edit(null, "Manual short", LogoActionEnum.KEEP, null));

    // Then
    assertThat(refreshed.names().sourceName()).isEqualTo("HOME");
    assertThat(refreshed.names().effectiveName()).isEqualTo("Manual full");
    assertThat(restored.names().effectiveName()).isEqualTo("HOME");
    assertThat(restored.names().effectiveShortName()).isEqualTo("Manual short");
    assertThat(reads.indexInputs(Kind.TEAM, Set.of(team)))
        .singleElement()
        .satisfies(
            input -> {
              assertThat(input.effectiveName()).isEqualTo("HOME");
              assertThat(input.effectiveShortName()).isEqualTo("Manual short");
            });
  }

  @Test
  @DisplayName("An older valid presentation draft can replace a newer manual name")
  void appliesOlderPresentationDraft() {
    // Given
    Edit older = new Edit("Older draft", null, LogoActionEnum.KEEP, null);
    presentation.set(
        account,
        SportingProjectionChanges.Kind.CLUB,
        club,
        new Edit("Newer value", null, LogoActionEnum.KEEP, null));

    // When
    SportingPresentation.View saved =
        presentation.set(account, SportingProjectionChanges.Kind.CLUB, club, older);

    // Then
    assertThat(saved.names().manualName()).isEqualTo("Older draft");
    assertThat(configurationReads.presentation(account, SportingProjectionChanges.Kind.CLUB, club))
        .isEqualTo(saved);
  }

  @Test
  @DisplayName(
      "Retains independent contact modes through repeated collection and explicit source restoration")
  void preservesContactModes() {
    // Given
    CollectionState.Cycle sheets = admitFamily("CLUB_SHEETS");
    ingestion.club(
        club,
        new ClubObservation(
            context(sheets, 1),
            "Source club",
            Map.of(
                ContactField.PHONE,
                JsonNullable.of("0100000001"),
                ContactField.EMAIL,
                JsonNullable.of("source@example.invalid"),
                ContactField.WEBSITE,
                JsonNullable.of("https://example.invalid/"))));
    Contacts corrected =
        details.correct(
            account,
            club,
            Map.of(
                ContactField.PHONE, new ContactEdit(ContactModeEnum.MANUAL, "0100000099"),
                ContactField.EMAIL, new ContactEdit(ContactModeEnum.HIDDEN, null)));

    // When
    ingestion.club(
        club,
        new ClubObservation(
            context(sheets, 2),
            "New source name",
            Map.of(
                ContactField.PHONE,
                JsonNullable.of("0100000002"),
                ContactField.EMAIL,
                JsonNullable.of("new@example.invalid"),
                ContactField.WEBSITE,
                JsonNullable.of("https://example.invalid/new"))));
    Contacts refreshed = configurationReads.clubContacts(account, club);
    Contacts restored =
        details.correct(
            account,
            club,
            Map.of(ContactField.PHONE, new ContactEdit(ContactModeEnum.SOURCE, null)));

    // Then
    assertThat(corrected.fields().get(ContactField.PHONE).effectiveValue()).isEqualTo("0100000099");
    assertThat(refreshed.fields().get(ContactField.PHONE).effectiveValue()).isEqualTo("0100000099");
    assertThat(refreshed.fields().get(ContactField.EMAIL).effectiveValue()).isNull();
    assertThat(refreshed.fields().get(ContactField.WEBSITE).effectiveValue())
        .isEqualTo("https://example.invalid/new");
    assertThat(restored.fields().get(ContactField.PHONE).effectiveValue()).isEqualTo("0100000002");
    assertThat(restored.fields().get(ContactField.EMAIL).mode()).isEqualTo(ContactModeEnum.HIDDEN);
    assertThat(reads.publicClubContacts(club).get(ContactField.EMAIL)).isNull();
  }

  @Test
  @DisplayName(
      "Preserves valid automatic contacts on invalid proposals and withdraws only explicit nulls")
  void preservesValidSourceValues() {
    // Given
    CollectionState.Cycle sheets = admitFamily("CLUB_SHEETS");
    ingestion.club(
        club,
        new ClubObservation(
            context(sheets, 1),
            null,
            Map.of(
                ContactField.EMAIL,
                JsonNullable.of("source@example.invalid"),
                ContactField.PHONE,
                JsonNullable.of("0100000001"))));

    // When
    ingestion.club(
        club,
        new ClubObservation(
            context(sheets, 2),
            null,
            Map.of(
                ContactField.EMAIL,
                JsonNullable.of("invalid email"),
                ContactField.PHONE,
                JsonNullable.undefined())));
    Contacts retained = configurationReads.clubContacts(account, club);
    ingestion.club(
        club,
        new ClubObservation(
            context(sheets, 3), null, Map.of(ContactField.EMAIL, JsonNullable.of(null))));
    ObservationOutcome stale =
        ingestion.club(
            club,
            new ClubObservation(
                context(sheets, 2),
                "Old name",
                Map.of(ContactField.WEBSITE, JsonNullable.of("https://old.example.invalid/"))));

    // Then
    assertThat(retained.fields().get(ContactField.EMAIL).effectiveValue())
        .isEqualTo("source@example.invalid");
    assertThat(
            configurationReads
                .clubContacts(account, club)
                .fields()
                .get(ContactField.EMAIL)
                .effectiveValue())
        .isNull();
    assertThat(
            configurationReads
                .clubContacts(account, club)
                .fields()
                .get(ContactField.PHONE)
                .effectiveValue())
        .isEqualTo("0100000001");
    assertThat(stale.outcome()).isEqualTo(ObservationOutcomeEnum.STALE);
    assertThat(
            configurationReads
                .clubContacts(account, club)
                .fields()
                .get(ContactField.WEBSITE)
                .effectiveValue())
        .isNull();
  }

  @Test
  @DisplayName("Refuses a whole contact correction if one field is invalid or restricted")
  void refusesWholeContactCorrection() {
    // Given
    contactRestrictions.restrict(club, Set.of(ContactField.EMAIL));
    Contacts current = configurationReads.clubContacts(account, club);

    // When / Then
    assertThatThrownBy(
            () ->
                details.correct(
                    account,
                    club,
                    Map.of(
                        ContactField.PHONE, new ContactEdit(ContactModeEnum.MANUAL, "0100000001"),
                        ContactField.EMAIL,
                            new ContactEdit(ContactModeEnum.MANUAL, "manual@example.invalid"))))
        .isInstanceOf(SportingConflictException.class);
    assertThat(configurationReads.clubContacts(account, club)).isEqualTo(current);
    assertThatThrownBy(
            () ->
                details.correct(
                    account,
                    club,
                    Map.of(
                        ContactField.PHONE, new ContactEdit(ContactModeEnum.MANUAL, "0100000001"),
                        ContactField.WEBSITE,
                            new ContactEdit(
                                ContactModeEnum.MANUAL, "https://user:secret@example.invalid/"))))
        .isInstanceOf(SportingValidationException.class);
    assertThat(configurationReads.clubContacts(account, club)).isEqualTo(current);
  }

  @ParameterizedTest
  @CsvSource({
    "ADDRESS, 1 rue du Test, 2 rue du Test",
    "CITY, Paris, Lyon",
    "POSTAL_CODE, 75001, 69001",
    "EMAIL, source@example.invalid, manual@example.invalid",
    "PHONE, 0100000001, 0100000002",
    "WEBSITE, https://source.example.invalid/, https://manual.example.invalid/"
  })
  @DisplayName(
      "Clears restricted source/manual values and prevents collection or ordinary restoration from republishing them")
  void preservesRestrictions(ContactField field, String sourceValue, String manualValue)
      throws Exception {
    // Given
    CollectionState.Cycle sheets = admitFamily("CLUB_SHEETS");
    ContactField unrelated =
        field == ContactField.WEBSITE ? ContactField.PHONE : ContactField.WEBSITE;
    String unrelatedValue =
        unrelated == ContactField.PHONE ? "0100000009" : "https://club.example.invalid/";
    // Column names come only from the closed owner enum, never from a request or provider.
    String column =
        field == ContactField.CITY ? "municipality" : field.name().toLowerCase(Locale.ROOT);
    String inspect =
        "SELECT "
            + column
            + ","
            + column
            + "_manual,"
            + column
            + "_restricted FROM sporting_club WHERE id=?";
    ingestion.club(
        club,
        new ClubObservation(
            context(sheets, 1),
            null,
            Map.of(
                field, JsonNullable.of(sourceValue), unrelated, JsonNullable.of(unrelatedValue))));
    details.correct(
        account, club, Map.of(field, new ContactEdit(ContactModeEnum.MANUAL, manualValue)));

    UUID match =
        sql.queryForObject("SELECT id FROM sporting_match WHERE home_team_id=?", UUID.class, team);
    contactRestrictions.restrict(club, Set.of(field));
    Map<String, Object> cleared = sql.queryForMap(inspect, club);

    // When
    ingestion.club(
        club,
        new ClubObservation(context(sheets, 2), null, Map.of(field, JsonNullable.of(sourceValue))));
    details.correct(account, club, Map.of(field, new ContactEdit(ContactModeEnum.SOURCE, null)));
    UUID reconstructedTeam =
        identities
            .identifyMatch(
                scope.pool(),
                "PRESENTATION",
                new TeamCandidate(null, "Home", "00193", "Club"),
                new TeamCandidate(null, "Away", "00194", "Other"))
            .homeTeamId();
    // Synthetic restoration of forbidden old columns cannot bypass the durable current flag.
    sql.update(
        "UPDATE sporting_club SET " + column + "=?, " + column + "_manual=? WHERE id=?",
        sourceValue,
        manualValue,
        club);
    Contacts restored = configurationReads.clubContacts(account, club);
    contactRestrictions.restrict(club, Set.of(field));

    // Then
    assertThat(restored.fields().get(field))
        .isEqualTo(new ContactValue(null, null, ContactModeEnum.SOURCE, true));
    assertThat(reads.publicClubContacts(club).get(field)).isNull();
    assertThat(cleared)
        .containsEntry(column, null)
        .containsEntry(column + "_manual", null)
        .containsEntry(column + "_restricted", true);
    assertThat(sql.queryForMap(inspect, club))
        .containsEntry(column, null)
        .containsEntry(column + "_manual", null)
        .containsEntry(column + "_restricted", true);
    assertThat(reads.publicClubContacts(club).get(unrelated)).isEqualTo(unrelatedValue);
    assertThat(reconstructedTeam).isEqualTo(team);
    assertThat(acquisitionReads.team(team).orElseThrow().clubId()).isEqualTo(club);
    assertThat(acquisitionReads.match(match).orElseThrow().homeTeamId()).isEqualTo(team);
    String property =
        field == ContactField.POSTAL_CODE ? "postalCode" : field.name().toLowerCase(Locale.ROOT);
    mvc.perform(get("/administration/clubs/{id}/contacts", club).with(operator()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$." + property + ".sourceValue").value(nullValue()))
        .andExpect(jsonPath("$." + property + ".manualValue").value(nullValue()))
        .andExpect(jsonPath("$." + property + ".effectiveValue").value(nullValue()));
    mvc.perform(get("/clubs/{id}", club))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.contacts." + property).doesNotExist());
  }

  @ParameterizedTest
  @EnumSource(ContactModeEnum.class)
  @DisplayName("A prior contact draft cannot restore a currently restricted value")
  void rejectsEditorsPredatingRestriction(ContactModeEnum mode) throws Exception {
    // Given

    contactRestrictions.restrict(club, Set.of(ContactField.EMAIL));
    SetClubContactsRequest request =
        new SetClubContactsRequest()
            .email(
                new ContactFieldRequest(mode)
                    .value(mode == ContactModeEnum.MANUAL ? "private@example.invalid" : null));

    // When
    mvc.perform(
            patch("/administration/clubs/{id}/contacts", club)
                .with(operator())
                .contentType("application/json")
                .content(json.writeValueAsString(request)))
        .andExpect(status().is(mode == ContactModeEnum.MANUAL ? 409 : 200));

    // Then
    String body =
        mvc.perform(get("/administration/clubs/{id}/contacts", club).with(operator()))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    ClubContactsResponse response = json.readValue(body, ClubContactsResponse.class);
    assertThat(response.getEmail().getSourceValue()).isEqualTo(JsonNullable.of(null));
    assertThat(response.getEmail().getManualValue()).isEqualTo(JsonNullable.of(null));
    assertThat(response.getEmail().getEffectiveValue()).isEqualTo(JsonNullable.of(null));
  }

  @Test
  @DisplayName("Division reactivation cannot authorize a restricted contact from the source")
  void preservesRestrictionAcrossReactivation() {
    // Given
    CollectionState.Cycle sheets = admitFamily("CLUB_SHEETS");
    contactRestrictions.restrict(club, Set.of(ContactField.EMAIL));
    sql.update(
        "INSERT INTO account_permission(account_id,permission) VALUES (?, 'division-lifecycle.manage')",
        account);
    divisions.setActive(account, SportingIngestionFixture.DIVISION, false);

    // When
    divisions.setActive(account, SportingIngestionFixture.DIVISION, true);
    ingestion.club(
        club,
        new ClubObservation(
            context(sheets, 1),
            null,
            Map.of(ContactField.EMAIL, JsonNullable.of("source@example.invalid"))));

    // Then
    assertThat(configurationReads.clubContacts(account, club).fields().get(ContactField.EMAIL))
        .isEqualTo(new ContactValue(null, null, ContactModeEnum.SOURCE, true));
    assertThat(
            sql.queryForMap(
                "SELECT email,email_manual,email_restricted FROM sporting_club WHERE id=?", club))
        .containsEntry("email", null)
        .containsEntry("email_manual", null)
        .containsEntry("email_restricted", true);
    assertThat(reads.publicClubContacts(club).get(ContactField.EMAIL)).isNull();
    assertThat(acquisitionReads.team(team).orElseThrow().clubId()).isEqualTo(club);
  }

  @Test
  @DisplayName("A current restricted manual write returns 409 without changing another contact")
  void rejectsRestrictedContactRouteAtomically() throws Exception {
    // Given
    contactRestrictions.restrict(club, Set.of(ContactField.EMAIL));
    Contacts current = configurationReads.clubContacts(account, club);

    // When
    mvc.perform(
            patch("/administration/clubs/{id}/contacts", club)
                .with(operator())
                .contentType("application/json")
                .content(
                    """
                    {"email":{"mode":"manual","value":"private@example.invalid"},
                     "phone":{"mode":"manual","value":"0100000001"}}
                    """))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:conflict"));

    // Then
    assertThat(configurationReads.clubContacts(account, club)).isEqualTo(current);
    mvc.perform(get("/clubs/{id}", club))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.contacts.email").doesNotExist())
        .andExpect(jsonPath("$.contacts.phone").doesNotExist());
  }

  @Test
  @DisplayName("A restriction waits for collection before clearing only the requested field")
  void restrictsLatestCollectedValues() throws Exception {
    // Given
    CollectionState.Cycle sheets = admitFamily("CLUB_SHEETS");
    CompletableFuture<Integer> pid = new CompletableFuture<>();
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      // When
      Future<?> pending =
          transaction.execute(
              status -> {
                ingestion.club(
                    club,
                    new ClubObservation(
                        context(sheets, 1),
                        null,
                        Map.of(
                            ContactField.EMAIL, JsonNullable.of("source@example.invalid"),
                            ContactField.PHONE, JsonNullable.of("0100000009"))));
                Future<?> restriction =
                    worker.submit(
                        () ->
                            transaction.executeWithoutResult(
                                other -> {
                                  pid.complete(
                                      sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                                  contactRestrictions.restrict(club, Set.of(ContactField.EMAIL));
                                }));
                PostgresTestDatabase.awaitBlocked(sql, pid);
                return restriction;
              });
      pending.get(15, TimeUnit.SECONDS);

      // Then
      assertThat(
              sql.queryForMap(
                  "SELECT email,email_manual,email_restricted,phone FROM sporting_club WHERE id=?",
                  club))
          .containsEntry("email", null)
          .containsEntry("email_manual", null)
          .containsEntry("email_restricted", true)
          .containsEntry("phone", "0100000009");
      assertThat(reads.publicClubContacts(club).get(ContactField.EMAIL)).isNull();
      assertThat(reads.publicClubContacts(club).get(ContactField.PHONE)).isEqualTo("0100000009");
    }
  }

  @Test
  @DisplayName(
      "A contact edit waiting on a restriction refuses restricted manual values without partial writes")
  void rejectsEditWaitingOnRestriction() throws Exception {
    // Given

    CompletableFuture<Integer> pid = new CompletableFuture<>();
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      // When
      Future<Contacts> pending =
          transaction.execute(
              status -> {
                contactRestrictions.restrict(club, Set.of(ContactField.EMAIL));
                Future<Contacts> correction =
                    worker.submit(
                        () ->
                            transaction.execute(
                                other -> {
                                  pid.complete(
                                      sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                                  return details.correct(
                                      account,
                                      club,
                                      Map.of(
                                          ContactField.EMAIL,
                                              new ContactEdit(
                                                  ContactModeEnum.MANUAL,
                                                  "private@example.invalid"),
                                          ContactField.PHONE,
                                              new ContactEdit(
                                                  ContactModeEnum.MANUAL, "0100000001")));
                                }));
                PostgresTestDatabase.awaitBlocked(sql, pid);
                return correction;
              });

      // Then
      assertThatThrownBy(() -> pending.get(15, TimeUnit.SECONDS))
          .isInstanceOf(ExecutionException.class)
          .hasCauseInstanceOf(SportingConflictException.class);
      assertThat(configurationReads.clubContacts(account, club).fields().get(ContactField.EMAIL))
          .isEqualTo(new ContactValue(null, null, ContactModeEnum.SOURCE, true));
      assertThat(reads.publicClubContacts(club).get(ContactField.PHONE)).isNull();
    }
  }

  @Test
  @DisplayName("A restriction waiting on a manual edit clears the newly committed personal value")
  void restrictsLatestManualValues() throws Exception {
    // Given
    CompletableFuture<Integer> pid = new CompletableFuture<>();
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      // When
      Future<?> pending =
          transaction.execute(
              status -> {
                details.correct(
                    account,
                    club,
                    Map.of(
                        ContactField.EMAIL,
                        new ContactEdit(ContactModeEnum.MANUAL, "manual326@example.invalid"),
                        ContactField.PHONE,
                        new ContactEdit(ContactModeEnum.MANUAL, "0100000326")));
                Future<?> restriction =
                    worker.submit(
                        () ->
                            transaction.executeWithoutResult(
                                other -> {
                                  pid.complete(
                                      sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                                  contactRestrictions.restrict(club, Set.of(ContactField.EMAIL));
                                }));
                PostgresTestDatabase.awaitBlocked(sql, pid);
                return restriction;
              });
      pending.get(15, TimeUnit.SECONDS);

      // Then
      Contacts current = configurationReads.clubContacts(account, club);
      assertThat(current.fields().get(ContactField.EMAIL))
          .isEqualTo(new ContactValue(null, null, ContactModeEnum.MANUAL, true));
      assertThat(
              sql.queryForMap(
                  "SELECT email,email_manual,email_restricted FROM sporting_club WHERE id=?", club))
          .containsEntry("email", null)
          .containsEntry("email_manual", null)
          .containsEntry("email_restricted", true);
      assertThat(reads.publicClubContacts(club).get(ContactField.PHONE)).isEqualTo("0100000326");
    }
  }

  @Test
  @DisplayName("Keeps the postal code corrected from mobile in the current geocoding target")
  void keepsMobilePostalCorrectionInGeocodingTarget() throws Exception {
    // Given
    CollectionState.Cycle sheets = admitFamily("CLUB_SHEETS");
    ingestion.club(
        club,
        new ClubObservation(
            context(sheets, 1),
            null,
            Map.of(
                ContactField.CITY, JsonNullable.of("Paris"),
                ContactField.ADDRESS, JsonNullable.of("Synthetic street"),
                ContactField.POSTAL_CODE, JsonNullable.of("69001"))));
    String sourceRevision = reads.publicLocality(club).orElseThrow().revision();

    // When
    mvc.perform(
            patch("/administration/clubs/{id}/contacts", club)
                .with(operator())
                .contentType("application/json")
                .content(
                    """
                    {"postalCode":{"mode":"manual","value":"75001"}}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.postalCode.sourceValue").value("69001"))
        .andExpect(jsonPath("$.postalCode.effectiveValue").value("75001"));
    CollectionState.Cycle geocoding = admitFamily("GEOCODING");
    CollectionState.ServedTarget corrected =
        collectionWork.targets(geocoding.id(), 0, 50).items().stream()
            .filter(item -> item.target().clubId().equals(club))
            .findFirst()
            .orElseThrow();
    ingestion.club(
        club,
        new ClubObservation(
            context(sheets, 2), null, Map.of(ContactField.POSTAL_CODE, JsonNullable.of("13001"))));

    // Then
    assertThat(corrected.postalCode()).isEqualTo("75001");
    assertThat(corrected.address()).isEqualTo("Synthetic street");
    assertThat(corrected.localityRevision()).isNotEqualTo(sourceRevision);
    mvc.perform(get("/administration/clubs/{id}/contacts", club).with(operator()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.postalCode.mode").value("manual"))
        .andExpect(jsonPath("$.postalCode.sourceValue").value("13001"))
        .andExpect(jsonPath("$.postalCode.effectiveValue").value("75001"));
    assertThat(collectionWork.targets(geocoding.id(), 0, 50).items())
        .filteredOn(item -> item.target().clubId().equals(club))
        .singleElement()
        .satisfies(
            target -> {
              assertThat(target.postalCode()).isEqualTo("75001");
              assertThat(target.localityRevision()).isEqualTo(corrected.localityRevision());
            });
  }

  @Test
  @DisplayName("Preserves the point when current source changes remain masked by corrections")
  void reconcilesEffectiveLocality() {
    // Given
    CollectionState.Cycle sheets = admitFamily("CLUB_SHEETS");
    ingestion.club(
        club,
        new ClubObservation(
            context(sheets, 1),
            null,
            Map.of(
                ContactField.CITY,
                JsonNullable.of("Paris"),
                ContactField.POSTAL_CODE,
                JsonNullable.of("75001"),
                ContactField.ADDRESS,
                JsonNullable.of("Synthetic street"))));
    CollectionState.Cycle geocoding = admitFamily("GEOCODING");
    String originalRevision = reads.publicLocality(club).orElseThrow().revision();
    ingestion.locality(
        club,
        new LocalityObservation(
            context(geocoding, 1), originalRevision, GeocodingOutcomeEnum.LOCATED, 48.86, 2.34));
    details.correct(
        account,
        club,
        Map.of(
            ContactField.CITY,
            new ContactEdit(ContactModeEnum.MANUAL, "Paris"),
            ContactField.ADDRESS,
            new ContactEdit(ContactModeEnum.MANUAL, "Synthetic street")));

    // When
    ingestion.club(
        club,
        new ClubObservation(
            context(sheets, 2),
            null,
            Map.of(
                ContactField.CITY,
                JsonNullable.of("Lyon"),
                ContactField.ADDRESS,
                JsonNullable.of("Changed source street"))));
    SportingPresentation.Locality masked = reads.publicLocality(club).orElseThrow();
    details.correct(
        account, club, Map.of(ContactField.CITY, new ContactEdit(ContactModeEnum.SOURCE, null)));
    SportingPresentation.Locality changed = reads.publicLocality(club).orElseThrow();
    ObservationOutcome late =
        ingestion.locality(
            club,
            new LocalityObservation(
                context(geocoding, 2),
                originalRevision,
                GeocodingOutcomeEnum.LOCATED,
                48.86,
                2.34));

    // Then
    assertThat(masked.revision()).isEqualTo(originalRevision);
    assertThat(masked.latitude()).isEqualTo(48.86);
    assertThat(changed.revision()).isNotEqualTo(originalRevision);
    assertThat(changed.latitude()).isNull();
    assertThat(late.outcome()).isEqualTo(ObservationOutcomeEnum.STALE);
    assertThat(reads.publicLocality(club).orElseThrow().latitude()).isNull();
    assertThat(acquisitionReads.acquisitionClubs(true, null))
        .filteredOn(reference -> reference.clubId().equals(club))
        .singleElement()
        .satisfies(reference -> assertThat(reference.normalLocalityResult()).isFalse());
  }

  @ParameterizedTest
  @EnumSource(ContactModeEnum.class)
  @DisplayName("Invalidates a street point after an effective address mode or value change")
  void invalidatesStreetContext(ContactModeEnum mode) {
    // Given
    CollectionState.Cycle sheets = admitFamily("CLUB_SHEETS");
    ingestion.club(
        club,
        new ClubObservation(
            context(sheets, 1),
            null,
            Map.of(
                ContactField.CITY,
                JsonNullable.of("Paris"),
                ContactField.ADDRESS,
                JsonNullable.of("Original synthetic street"))));
    details.correct(
        account,
        club,
        Map.of(
            ContactField.ADDRESS,
            new ContactEdit(ContactModeEnum.MANUAL, "Current synthetic street")));
    CollectionState.Cycle geocoding = admitFamily("GEOCODING");
    String revision = reads.publicLocality(club).orElseThrow().revision();
    ingestion.locality(
        club,
        new LocalityObservation(
            context(geocoding, 1), revision, GeocodingOutcomeEnum.LOCATED, 48.86, 2.34));

    // When
    details.correct(
        account,
        club,
        Map.of(
            ContactField.ADDRESS,
            new ContactEdit(
                mode, mode == ContactModeEnum.MANUAL ? "Changed synthetic street" : null)));
    ObservationOutcome late =
        ingestion.locality(
            club,
            new LocalityObservation(
                context(geocoding, 2), revision, GeocodingOutcomeEnum.LOCATED, 48.86, 2.34));

    // Then
    assertThat(reads.publicLocality(club).orElseThrow().revision()).isNotEqualTo(revision);
    assertThat(reads.publicLocality(club).orElseThrow().latitude()).isNull();
    assertThat(late.outcome()).isEqualTo(ObservationOutcomeEnum.STALE);
    assertThat(acquisitionReads.acquisitionClubs(true, null))
        .filteredOn(reference -> reference.clubId().equals(club))
        .singleElement()
        .satisfies(reference -> assertThat(reference.normalLocalityResult()).isFalse());
  }

  @Test
  @DisplayName("A current municipal point creates no further geocoding candidate")
  void excludesLocatedClubFromGeocoding() {
    // Given
    details.correct(
        account, club, Map.of(ContactField.CITY, new ContactEdit(ContactModeEnum.MANUAL, "Paris")));
    CollectionState.Cycle geocoding = admitFamily("GEOCODING");
    String revision = reads.publicLocality(club).orElseThrow().revision();

    // When
    ingestion.locality(
        club,
        new LocalityObservation(
            context(geocoding, 1), revision, GeocodingOutcomeEnum.LOCATED, 48.86, 2.34));

    // Then
    assertThat(acquisitionReads.acquisitionClubs(true, null))
        .extracting(ClubAcquisitionReference::clubId)
        .doesNotContain(club);
  }

  @ParameterizedTest
  @EnumSource(
      value = GeocodingOutcomeEnum.class,
      names = {"EMPTY", "AMBIGUOUS"})
  @DisplayName("Reports accepted unresolved locality metadata for F01 scheduling")
  void reportsCurrentUnresolvedResult(GeocodingOutcomeEnum outcome) {
    // Given
    details.correct(
        account,
        club,
        Map.of(
            ContactField.CITY,
            new ContactEdit(ContactModeEnum.MANUAL, "Paris"),
            ContactField.POSTAL_CODE,
            new ContactEdit(ContactModeEnum.MANUAL, "75001")));
    CollectionState.Cycle geocoding = admitFamily("GEOCODING");
    String revision = reads.publicLocality(club).orElseThrow().revision();

    // When
    ingestion.locality(
        club, new LocalityObservation(context(geocoding, 1), revision, outcome, null, null));

    // Then
    assertThat(reads.publicLocality(club).orElseThrow().latitude()).isNull();
    assertThat(acquisitionReads.acquisitionClubs(true, null))
        .filteredOn(reference -> reference.clubId().equals(club))
        .singleElement()
        .satisfies(
            reference -> {
              assertThat(reference.normalLocalityResult()).isTrue();
              assertThat(reference.localityOrder())
                  .isEqualTo(new ObservationOrder(geocoding.cycleOrder(), 1));
            });
  }

  @Test
  @DisplayName(
      "Rejects incomplete or out-of-range coordinates without erasing a current valid point")
  void preservesPointOnInvalidSubmission() {
    // Given
    details.correct(
        account,
        club,
        Map.of(
            ContactField.CITY,
            new ContactEdit(ContactModeEnum.MANUAL, "Paris"),
            ContactField.POSTAL_CODE,
            new ContactEdit(ContactModeEnum.MANUAL, "75001")));
    CollectionState.Cycle geocoding = admitFamily("GEOCODING");
    String revision = reads.publicLocality(club).orElseThrow().revision();
    ingestion.locality(
        club,
        new LocalityObservation(
            context(geocoding, 1), revision, GeocodingOutcomeEnum.LOCATED, 48.86, 2.34));

    // When / Then
    assertThatThrownBy(
            () ->
                ingestion.locality(
                    club,
                    new LocalityObservation(
                        context(geocoding, 2), revision, GeocodingOutcomeEnum.LOCATED, null, 2.34)))
        .isInstanceOf(SportingValidationException.class);
    assertThatThrownBy(
            () ->
                ingestion.locality(
                    club,
                    new LocalityObservation(
                        context(geocoding, 3), revision, GeocodingOutcomeEnum.LOCATED, 91.0, 2.34)))
        .isInstanceOf(SportingValidationException.class);
    assertThat(reads.publicLocality(club).orElseThrow().latitude()).isEqualTo(48.86);
    contactRestrictions.restrict(club, Set.of(ContactField.CITY));
    assertThat(reads.publicLocality(club).orElseThrow().latitude()).isNull();
    assertThat(reads.publicLocality(club).orElseThrow().revision()).isNotEqualTo(revision);
  }

  @Test
  @DisplayName("Reuses the original object for an identical manual logo")
  void keepsUnchangedManualLogo() throws Exception {
    // Given
    Image image = new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    Edit edit = new Edit("First", null, LogoActionEnum.REPLACE, image);
    SportingPresentation.View saved =
        presentation.set(account, SportingProjectionChanges.Kind.CLUB, club, edit);
    String originalKey =
        sql.queryForObject("SELECT logo_key FROM sporting_club WHERE id=?", String.class, club);

    // When
    SportingPresentation.View noOp =
        presentation.set(account, SportingProjectionChanges.Kind.CLUB, club, edit);

    // Then
    verify(images).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    assertThat(noOp).isEqualTo(saved);
    assertThat(originalKey).startsWith("images/clubs/");
    assertThat(resources.clubLogo(club, null).bytes()).isEqualTo(image.bytes());
    assertThat(
            sql.queryForMap(
                "SELECT logo_key, logo_media_type, logo_sha256 FROM sporting_club WHERE id=?",
                club))
        .containsEntry("logo_key", originalKey)
        .containsEntry("logo_media_type", "image/png")
        .containsEntry("logo_sha256", image.sha256());
  }

  @Test
  @DisplayName("Retires an unpublished logo when PostgreSQL rejects the club name")
  void discardsUnpublishedClubLogoOnFlushFailure() throws Exception {
    // Given
    Image replacement =
        new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    Edit edit = new Edit("Bad\0name", null, LogoActionEnum.REPLACE, replacement);

    // When / Then
    assertThatThrownBy(
            () -> presentation.set(account, SportingProjectionChanges.Kind.CLUB, club, edit))
        .hasRootCauseInstanceOf(PSQLException.class);
    ArgumentCaptor<PutObjectRequest> upload = ArgumentCaptor.forClass(PutObjectRequest.class);
    verify(images).putObject(upload.capture(), any(RequestBody.class));
    images.assertDiscarded(upload.getValue());
    assertThat(sportingStore.manualLogo(SportingProjectionChanges.Kind.CLUB, club)).isEmpty();
  }

  @ParameterizedTest(name = "Same uploaded content = {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("A second save can commit during PUT and only the superseded copy is retired")
  void resolvesManualReplacementAtCommit(boolean sameContent) throws Exception {
    // Given
    Image pending =
        new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    Image concurrent =
        sameContent
            ? pending
            : new ValidateSportingImage().validate(SportingImageFixture.image("JPEG", 0x445566));
    CompletableFuture<Void> waiting = new CompletableFuture<>();
    CompletableFuture<Void> release = new CompletableFuture<>();
    ArgumentCaptor<PutObjectRequest> uploads = ArgumentCaptor.forClass(PutObjectRequest.class);
    doAnswer(
            invocation -> {
              Object response = invocation.callRealMethod();
              waiting.complete(null);
              release.get(10, TimeUnit.SECONDS);
              return response;
            })
        .doCallRealMethod()
        .when(images)
        .putObject(uploads.capture(), any(RequestBody.class));

    // When
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      Future<SportingPresentation.View> original =
          worker.submit(
              () ->
                  presentation.set(
                      account,
                      SportingProjectionChanges.Kind.CLUB,
                      club,
                      new Edit("Final", null, LogoActionEnum.REPLACE, pending)));
      try {
        waiting.get(10, TimeUnit.SECONDS);
        presentation.set(
            account,
            SportingProjectionChanges.Kind.CLUB,
            club,
            new Edit("Concurrent", null, LogoActionEnum.REPLACE, concurrent));
        assertThat(resources.clubLogo(club, null).bytes()).isEqualTo(concurrent.bytes());
      } finally {
        release.complete(null);
      }

      // Then
      assertThat(original.get(10, TimeUnit.SECONDS).names().manualName()).isEqualTo("Final");
      PutObjectRequest first = uploads.getAllValues().getFirst();
      PutObjectRequest second = uploads.getAllValues().getLast();
      assertThat(
              sql.queryForObject(
                  "SELECT logo_key FROM sporting_club WHERE id=?", String.class, club))
          .isEqualTo(sameContent ? second.key() : first.key());
      assertThat(resources.teamLogo(team, TeamLogoSelectionEnum.EFFECTIVE, null).bytes())
          .isEqualTo(pending.bytes());
      images.assertDiscarded(sameContent ? first : second);
    }
  }

  @Test
  @DisplayName("A grant withdrawn during upload refuses the entire edit and discards its object")
  void refusesRevocationDuringUpload() throws Exception {
    // Given
    Image inherited =
        new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    presentation.set(
        account,
        SportingProjectionChanges.Kind.CLUB,
        club,
        new Edit(null, null, LogoActionEnum.REPLACE, inherited));
    Image replacement =
        new ValidateSportingImage().validate(SportingImageFixture.image("JPEG", 0x445566));
    SportingPresentation.View before =
        configurationReads.presentation(account, SportingProjectionChanges.Kind.TEAM, team);
    ArgumentCaptor<PutObjectRequest> upload = ArgumentCaptor.forClass(PutObjectRequest.class);
    doAnswer(
            invocation -> {
              Object response = invocation.callRealMethod();
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
              new TransactionTemplate(transactions)
                  .executeWithoutResult(
                      status -> {
                        accounts.lockById(account).orElseThrow();
                        sql.update("DELETE FROM account_permission WHERE account_id=?", account);
                      });
              return response;
            })
        .when(images)
        .putObject(upload.capture(), any(RequestBody.class));

    // When / Then
    assertThatThrownBy(
            () ->
                presentation.set(
                    account,
                    SportingProjectionChanges.Kind.TEAM,
                    team,
                    new Edit("Refused", null, LogoActionEnum.REPLACE, replacement)))
        .isInstanceOf(AccessDeniedException.class);
    SportingPresentation.View after =
        new TransactionTemplate(transactions)
            .execute(
                status ->
                    sportingStore
                        .presentation(SportingProjectionChanges.Kind.TEAM, team)
                        .orElseThrow());
    assertThat(after).isEqualTo(before);
    assertThat(resources.teamLogo(team, TeamLogoSelectionEnum.EFFECTIVE, null).bytes())
        .isEqualTo(inherited.bytes());
    images.assertDiscarded(upload.getValue());
  }

  @Test
  @DisplayName("A grant revoked while a prepared save waits cannot authorize a write")
  void serializesGrantRevocation() throws Exception {
    // Given
    permissions.requireForRead(account, Permission.MANAGE_SPORTING_PRESENTATION);
    SportingPresentation.View before =
        configurationReads.presentation(account, SportingProjectionChanges.Kind.CLUB, club);
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      // When
      Future<?> pending =
          transaction.execute(
              status -> {
                accounts.lockById(account).orElseThrow();
                sql.update("DELETE FROM account_permission WHERE account_id=?", account);
                int blocker = sql.queryForObject("SELECT pg_backend_pid()", Integer.class);
                Future<?> save =
                    worker.submit(
                        () ->
                            presentation.set(
                                account,
                                SportingProjectionChanges.Kind.CLUB,
                                club,
                                new Edit("Denied", null, LogoActionEnum.KEEP, null)));
                PostgresTestDatabase.awaitContender(sql, blocker);
                return save;
              });

      // Then
      assertThatThrownBy(() -> pending.get(15, TimeUnit.SECONDS))
          .hasCauseInstanceOf(AccessDeniedException.class);
      assertThat(sportingStore.presentation(SportingProjectionChanges.Kind.CLUB, club))
          .contains(before);
    }
  }

  @Test
  @DisplayName("Collection waiting on a restriction cannot persist any of the six contact fields")
  void serializesRestrictionAndCollection() throws Exception {
    // Given
    CollectionState.Cycle sheets = admitFamily("CLUB_SHEETS");
    Map<ContactField, JsonNullable<String>> proposals =
        Map.of(
            ContactField.ADDRESS, JsonNullable.of("326 Synthetic street"),
            ContactField.CITY, JsonNullable.of("Synthetic municipality"),
            ContactField.POSTAL_CODE, JsonNullable.of("75001"),
            ContactField.EMAIL, JsonNullable.of("collection326@example.invalid"),
            ContactField.PHONE, JsonNullable.of("0100000326"),
            ContactField.WEBSITE, JsonNullable.of("https://collection326.example.invalid/"));
    CompletableFuture<Integer> pid = new CompletableFuture<>();
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      // When: observe the competing PostgreSQL lock before committing the restriction.
      Future<?> pending =
          transaction.execute(
              status -> {
                contactRestrictions.restrict(club, Set.of(ContactField.values()));
                Future<?> collection =
                    worker.submit(
                        () ->
                            transaction.executeWithoutResult(
                                other -> {
                                  pid.complete(
                                      sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                                  ingestion.club(
                                      club,
                                      new ClubObservation(
                                          context(sheets, 1), "Retained club", proposals));
                                }));
                PostgresTestDatabase.awaitBlocked(sql, pid);
                return collection;
              });
      pending.get(15, TimeUnit.SECONDS);

      // Then
      assertThat(configurationReads.clubContacts(account, club).fields().values())
          .containsOnly(new ContactValue(null, null, ContactModeEnum.SOURCE, true));
      assertThat(
              sql.queryForMap(
                      "SELECT address,address_manual,municipality,municipality_manual,postal_code,postal_code_manual,email,email_manual,phone,phone_manual,website,website_manual FROM sporting_club WHERE id=?",
                      club)
                  .values())
          .containsOnlyNulls();
      assertThat(reads.publicClubContacts(club).values()).containsOnlyNulls();
      assertThat(acquisitionReads.team(team).orElseThrow().clubId()).isEqualTo(club);
      assertThat(reads.indexInputs(Kind.CLUB, Set.of(club)))
          .singleElement()
          .satisfies(value -> assertThat(value.effectiveName()).isEqualTo("Retained club"));
    }
  }

  @Test
  @DisplayName("Resolves current club artwork across seasons without copying it into teams")
  void inheritsCurrentClubArtwork() throws Exception {
    // Given
    Image first = new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    Image second =
        new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x445566));
    presentation.set(
        account,
        SportingProjectionChanges.Kind.CLUB,
        club,
        new Edit(null, null, LogoActionEnum.REPLACE, first));
    UUID nextSeason = seasons.getOrCreate(2027).id();
    UUID nextPool =
        identities
            .createPool(
                new PoolKey(
                    CollectionProviderEnum.FFVB,
                    nextSeason,
                    "SYNTHETIC",
                    "COMP",
                    null,
                    null,
                    "NEXT"),
                "PACK",
                "Next season",
                acquisitionReads.pool(scope.pool()).orElseThrow().classification())
            .id();
    UUID nextTeam =
        identities
            .identifyMatch(
                nextPool,
                "NEXT",
                new TeamCandidate(null, "Home", "00193", "Club"),
                new TeamCandidate(null, "Away", "00194", "Other"))
            .homeTeamId();

    // When
    presentation.set(
        account,
        SportingProjectionChanges.Kind.CLUB,
        club,
        new Edit(null, null, LogoActionEnum.REPLACE, second));

    // Then
    assertThat(resources.teamLogo(team, TeamLogoSelectionEnum.EFFECTIVE, null).bytes())
        .isEqualTo(second.bytes());
    assertThat(resources.teamLogo(nextTeam, TeamLogoSelectionEnum.EFFECTIVE, null).bytes())
        .isEqualTo(second.bytes());
    assertThat(
            sql.queryForObject(
                "SELECT COUNT(*) FROM sporting_team WHERE club_id=? AND logo_key IS NOT NULL",
                Integer.class,
                club))
        .isZero();
    presentation.set(
        account,
        SportingProjectionChanges.Kind.TEAM,
        team,
        new Edit(null, null, LogoActionEnum.KEEP, null));
    SportingPresentation.View renamed =
        presentation.set(
            account,
            SportingProjectionChanges.Kind.TEAM,
            team,
            new Edit("Independent team", null, LogoActionEnum.KEEP, null));
    assertThat(renamed.names().effectiveName()).isEqualTo("Independent team");
    assertThat(resources.teamLogo(team, TeamLogoSelectionEnum.EFFECTIVE, null).bytes())
        .isEqualTo(second.bytes());
  }

  @Test
  @DisplayName("Edits team fields without waiting for its inherited club artwork lock")
  void editsTeamIndependentlyOfClub() {
    // Given
    TransactionTemplate parent = new TransactionTemplate(transactions);
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      parent.executeWithoutResult(
          status -> {
            sql.queryForObject(
                "SELECT id FROM sporting_club WHERE id=? FOR UPDATE", UUID.class, club);

            // When: the parent lock stays held while the independent team command must finish.
            Future<SportingPresentation.View> pending =
                worker.submit(
                    () ->
                        presentation.set(
                            account,
                            SportingProjectionChanges.Kind.TEAM,
                            team,
                            new Edit("Independent team", null, LogoActionEnum.KEEP, null)));

            // Then
            assertThatCode(() -> pending.get(5, TimeUnit.SECONDS)).doesNotThrowAnyException();
          });
    }
    assertThat(
            configurationReads
                .presentation(account, SportingProjectionChanges.Kind.TEAM, team)
                .names()
                .effectiveName())
        .isEqualTo("Independent team");
  }

  @Test
  @DisplayName("Professional artwork follows manual team then LNV then optional club then absence")
  void resolvesProfessionalArtwork() throws Exception {
    // Given
    Professional professional = professional();
    Image clubImage =
        new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    Image lnvImage =
        new ValidateSportingImage().validate(SportingImageFixture.image("JPEG", 0x445566));
    Image manualImage =
        new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x778899));
    assertThatThrownBy(
            () -> resources.teamLogo(professional.team(), TeamLogoSelectionEnum.EFFECTIVE, null))
        .isInstanceOf(SportingResourceNotFoundException.class);
    presentation.set(
        account,
        SportingProjectionChanges.Kind.CLUB,
        club,
        new Edit(null, null, LogoActionEnum.REPLACE, clubImage));
    // Synthetic exact technical association; ingestion never writes this optional relation.
    sql.update("UPDATE sporting_team SET club_id=? WHERE id=?", club, professional.team());
    assertThat(
            resources.teamLogo(professional.team(), TeamLogoSelectionEnum.EFFECTIVE, null).bytes())
        .isEqualTo(clubImage.bytes());
    presentation.set(
        account,
        SportingProjectionChanges.Kind.TEAM,
        professional.team(),
        new Edit(null, null, LogoActionEnum.REPLACE, manualImage));

    // When
    ingestion.acceptSource(requireSource(professional, 1), lnvImage);
    Image stillManual =
        resources.teamLogo(professional.team(), TeamLogoSelectionEnum.EFFECTIVE, null);
    SportingPresentation.View current =
        configurationReads.presentation(
            account, SportingProjectionChanges.Kind.TEAM, professional.team());
    assertThat(
            resources.teamLogo(professional.team(), TeamLogoSelectionEnum.AUTOMATIC, null).bytes())
        .isEqualTo(lnvImage.bytes());
    assertThat(
            resources.teamLogo(professional.team(), TeamLogoSelectionEnum.EFFECTIVE, null).bytes())
        .isEqualTo(manualImage.bytes());
    Map<String, Object> teamKeys =
        sql.queryForMap(
            "SELECT logo_key, source_logo_key FROM sporting_team WHERE id=?", professional.team());
    SportingPresentation.View automatic =
        presentation.set(
            account,
            SportingProjectionChanges.Kind.TEAM,
            professional.team(),
            new Edit(null, null, LogoActionEnum.AUTOMATIC, null));

    // Then
    assertThat(teamKeys.get("logo_key")).asString().startsWith("images/teams/");
    assertThat(teamKeys.get("source_logo_key")).asString().startsWith("images/teams/");
    assertThat(stillManual.bytes()).isEqualTo(manualImage.bytes());
    assertThat(current.logo().automaticUrl())
        .isEqualTo(
            "/teams/" + professional.team() + "/logo?selection=automatic&v=" + lnvImage.sha256());
    assertThat(automatic.logo().manualUrl()).isNull();
    assertThat(
            resources.teamLogo(professional.team(), TeamLogoSelectionEnum.EFFECTIVE, null).bytes())
        .isEqualTo(lnvImage.bytes());
    assertThat(acquisitionReads.team(professional.team()).orElseThrow().clubId()).isEqualTo(club);
    assertThat(ingestion.acceptSource(requireSource(professional, 1), clubImage).outcome())
        .isEqualTo(ObservationOutcomeEnum.UNCHANGED);
    assertThat(
            resources.teamLogo(professional.team(), TeamLogoSelectionEnum.EFFECTIVE, null).bytes())
        .isEqualTo(lnvImage.bytes());
    assertThatThrownBy(() -> new ValidateSportingImage().validate(new byte[] {1, 2, 3}))
        .isInstanceOf(SportingValidationException.class);
    assertThat(
            resources.teamLogo(professional.team(), TeamLogoSelectionEnum.EFFECTIVE, null).bytes())
        .isEqualTo(lnvImage.bytes());
  }

  @Test
  @DisplayName(
      "A failed or stale source image preserves the independently accepted match and valid logo")
  void isolatesSourceArtworkFailure() throws Exception {
    // Given
    Professional professional = professional();
    Image original =
        new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    Image older = new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x445566));
    ingestion.acceptSource(requireSource(professional, 3), original);
    SportingPresentation.View before =
        configurationReads.presentation(
            account, SportingProjectionChanges.Kind.TEAM, professional.team());

    // When
    ObservationOutcome stale = ingestion.acceptSource(requireSource(professional, 2), older);
    ObservationOutcome refreshed = ingestion.acceptSource(requireSource(professional, 4), original);

    // Then
    verify(images).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    assertThat(stale.outcome()).isEqualTo(ObservationOutcomeEnum.STALE);
    assertThat(refreshed.outcome()).isEqualTo(ObservationOutcomeEnum.UNCHANGED);
    assertThat(
            configurationReads.presentation(
                account, SportingProjectionChanges.Kind.TEAM, professional.team()))
        .isEqualTo(before);
    assertThat(acquisitionReads.match(professional.match())).isPresent();
    assertThat(
            resources.teamLogo(professional.team(), TeamLogoSelectionEnum.EFFECTIVE, null).bytes())
        .isEqualTo(original.bytes());
  }

  @Test
  @DisplayName("A new phase during decoding cannot replace the original disqualified parent")
  void refusesReselectionAfterDecoding() throws Exception {
    // Given
    List<UUID> phases = professionalPhases();
    UUID parent = phases.getLast();
    Professional professional = professional(parent);
    SourceTarget source = requireSource(professional, 1);
    assertThat(professionalMatch(phases.getFirst()).homeTeamId()).isEqualTo(professional.team());
    removePhaseClassification(parent);
    Image image = new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));

    // When
    ObservationOutcome result = ingestion.acceptSource(source, image);

    // Then
    assertThat(result.outcome()).isEqualTo(ObservationOutcomeEnum.REJECTED);
    verify(images, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    assertThat(sportingStore.sourceLogoOrder(professional.team())).isNull();
  }

  @Test
  @DisplayName("A newly joined ineligible phase during PUT cannot invalidate the original parent")
  void keepsEligibleParentDuringUpload() throws Exception {
    // Given
    List<UUID> phases = professionalPhases();
    Professional professional = professional(phases.getLast());
    UUID other = phases.getFirst();
    SourceTarget source = requireSource(professional, 1);
    Image image = new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    doAnswer(
            invocation -> {
              Object response = invocation.callRealMethod();
              assertThat(professionalMatch(other).homeTeamId()).isEqualTo(professional.team());
              removePhaseClassification(other);
              return response;
            })
        .when(images)
        .putObject(any(PutObjectRequest.class), any(RequestBody.class));

    // When
    ObservationOutcome result = ingestion.acceptSource(source, image);

    // Then
    assertThat(result.outcome()).isEqualTo(ObservationOutcomeEnum.ACCEPTED);
    assertThat(
            resources.teamLogo(professional.team(), TeamLogoSelectionEnum.EFFECTIVE, null).bytes())
        .isEqualTo(image.bytes());
  }

  @Test
  @DisplayName("A later source observation supersedes a pending upload without losing its logo")
  void preservesNewerSourceDuringUpload() throws Exception {
    // Given
    Professional professional = professional();
    Image older = new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    Image newer = new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x445566));
    ArgumentCaptor<PutObjectRequest> uploads = ArgumentCaptor.forClass(PutObjectRequest.class);
    doAnswer(
            invocation -> {
              Object response = invocation.callRealMethod();
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
              assertThat(ingestion.acceptSource(requireSource(professional, 3), newer).outcome())
                  .isEqualTo(ObservationOutcomeEnum.ACCEPTED);
              return response;
            })
        .doCallRealMethod()
        .when(images)
        .putObject(uploads.capture(), any(RequestBody.class));

    // When
    ObservationOutcome result = ingestion.acceptSource(requireSource(professional, 2), older);

    // Then
    assertThat(result.outcome()).isEqualTo(ObservationOutcomeEnum.STALE);
    assertThat(
            resources.teamLogo(professional.team(), TeamLogoSelectionEnum.EFFECTIVE, null).bytes())
        .isEqualTo(newer.bytes());
    images.assertDiscarded(uploads.getAllValues().getFirst());
  }

  @Test
  @DisplayName("A collector restart during PUT invalidates the pending source publication")
  void refusesReplacedCollectorDuringUpload() throws Exception {
    // Given
    Professional professional = professional();
    Image image = new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    long revision = collectionWork.current().revision();
    ArgumentCaptor<PutObjectRequest> upload = ArgumentCaptor.forClass(PutObjectRequest.class);
    doAnswer(
            invocation -> {
              Object response = invocation.callRealMethod();
              runtimes.register(revision, UUID.fromString("00000000-0000-4000-8000-000000000998"));
              return response;
            })
        .when(images)
        .putObject(upload.capture(), any(RequestBody.class));

    // When / Then
    assertThatThrownBy(() -> ingestion.acceptSource(requireSource(professional, 1), image))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(sportingStore.sourceLogo(professional.team())).isEmpty();
    assertThat(sportingStore.sourceLogoOrder(professional.team())).isNull();
    images.assertDiscarded(upload.getValue());
  }

  @Test
  @DisplayName("Keeps the current F01 incarnation fenced through the source-image commit")
  void holdsSourceImageFenceThroughCommit() throws Exception {
    // Given
    Professional professional = professional();
    SourceTarget pending = requireSource(professional, 2);
    Image image = new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    CompletableFuture<Void> accepting = new CompletableFuture<>();
    long revision = collectionWork.current().revision();
    doAnswer(
            invocation -> {
              Object result = invocation.callRealMethod();
              int blocker = sql.queryForObject("SELECT pg_backend_pid()", Integer.class);
              accepting.complete(null);
              PostgresTestDatabase.awaitContender(sql, blocker);
              return result;
            })
        .when(AopTestUtils.<SportingProjectionChanges>getUltimateTargetObject(projectionChanges))
        .submit(SportingProjectionChanges.Kind.TEAM, professional.team());
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      Future<?> startup =
          worker.submit(
              () -> {
                accepting.get(10, TimeUnit.SECONDS);
                return runtimes.register(
                    revision, UUID.fromString("00000000-0000-4000-8000-000000000999"));
              });

      // When
      ingestion.acceptSource(requireSource(professional, 1), image);
      startup.get(15, TimeUnit.SECONDS);

      // Then
      assertThat(
              resources
                  .teamLogo(professional.team(), TeamLogoSelectionEnum.EFFECTIVE, null)
                  .bytes())
          .isEqualTo(image.bytes());
      assertThatThrownBy(() -> ingestion.acceptSource(pending, image))
          .isInstanceOf(CollectionConflictException.class);
      verify(images).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }
  }

  @Test
  @DisplayName(
      "Emits changed presentation/privacy scopes only after commit and expands retained dependents")
  void submitsCurrentPresentationScopes() throws Exception {
    // Given
    events.clear();
    Image image = new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    doAnswer(
            invocation -> {
              Object result = invocation.callRealMethod();
              assertThat(events.stream(SportingProjectionChanges.Changed.class)).isEmpty();
              return result;
            })
        .doCallRealMethod()
        .when(AopTestUtils.<SportingProjectionChanges>getUltimateTargetObject(projectionChanges))
        .submit(SportingProjectionChanges.Kind.CLUB, club);

    // When
    presentation.set(
        account,
        SportingProjectionChanges.Kind.CLUB,
        club,
        new Edit("Manual club", null, LogoActionEnum.REPLACE, image));
    assertThat(events.stream(SportingProjectionChanges.Changed.class)).hasSize(1);
    events.clear();
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            status -> {
              details.correct(
                  account,
                  club,
                  Map.of(ContactField.CITY, new ContactEdit(ContactModeEnum.MANUAL, "Paris")));
              assertThat(events.stream(SportingProjectionChanges.Changed.class)).isEmpty();
            });

    Set<SportingProjectionChanges.Scope> changed =
        events.stream(SportingProjectionChanges.Changed.class)
            .flatMap(change -> change.scopes().stream())
            .collect(java.util.stream.Collectors.toSet());
    Set<SportingProjectionChanges.Scope> dependent = reads.projectionDependents(changed);

    // Then
    assertThat(changed)
        .contains(new SportingProjectionChanges.Scope(SportingProjectionChanges.Kind.CLUB, club));
    assertThat(dependent)
        .contains(
            new SportingProjectionChanges.Scope(SportingProjectionChanges.Kind.TEAM, team),
            new SportingProjectionChanges.Scope(SportingProjectionChanges.Kind.POOL, scope.pool()));
    assertThat(reads.indexInputs(Kind.TEAM, Set.of(team)))
        .singleElement()
        .satisfies(
            input -> {
              assertThat(input.clubName()).isEqualTo("Manual club");
              assertThat(input.city()).isEqualTo("Paris");
            });
  }

  /**
   * Creates a clubless professional team in a real admitted LNV calendar cycle using synthetic
   * URLs. No external request occurs; this fixture qualifies current backend admission only.
   *
   * @return exact current professional sporting/cycle identities
   */
  private Professional professional() {
    return professional(professionalPool("193"));
  }

  /** F01 selects the first admitted membership in PostgreSQL UUID order. */
  private List<UUID> professionalPhases() {
    UUID first = professionalPool("193");
    UUID second = professionalPool("194");
    return sql.queryForList(
        "SELECT id FROM sporting_pool WHERE id IN (?, ?) ORDER BY id", UUID.class, first, second);
  }

  private UUID professionalPool(String phase) {
    UUID pool =
        identities
            .createPool(
                new PoolKey(
                    CollectionProviderEnum.LNV,
                    scope.season(),
                    "SYNTHETIC-LNV",
                    "COMP",
                    null,
                    null,
                    phase),
                "LNV-PACK",
                "Professional",
                acquisitionReads.pool(scope.pool()).orElseThrow().classification())
            .id();
    sql.update(
        "UPDATE sporting_pool SET calendar_url=?,setting_division_id=?,setting_format='_6X6',setting_gender='MALE' WHERE id=?",
        "https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=" + phase,
        SportingIngestionFixture.DIVISION,
        pool);
    return pool;
  }

  private Professional professional(UUID pool) {
    UUID source = UUID.randomUUID();
    UUID control = UUID.randomUUID();
    sql.update(
        "INSERT INTO collection_source_binding(id,season_id,provider,organizer_reference,accepted_url,validation_state,locked,launched) VALUES (?,?,'LNV','SYNTHETIC-LNV','https://lnv-web.dataproject.com/CompetitionHome.aspx?ID=193','QUALIFIED',TRUE,TRUE)",
        source,
        scope.season());
    sql.update(
        "INSERT INTO collection_control(id,season_id,family,enabled) VALUES (?,?,'LNV',TRUE)",
        control,
        scope.season());
    CollectionState.Cycle cycle =
        cycles
            .admit(
                new CollectionState.StartCycle(
                    UUID.randomUUID(),
                    collectionWork.current().incarnationId(),
                    control,
                    null,
                    0,
                    null))
            .cycle();
    MatchView match = professionalMatch(pool);
    return new Professional(match.homeTeamId(), match.id(), cycle);
  }

  private MatchView professionalMatch(UUID pool) {
    return identities.identifyMatch(
        pool,
        "LNV-MATCH",
        new TeamCandidate("TEAM-193", "Professional home", null, null),
        new TeamCandidate("TEAM-194", "Professional away", null, null));
  }

  private SourceTarget requireSource(Professional professional, long ordinal) {
    return ingestion.requireSource(professional.team(), context(professional.cycle(), ordinal));
  }

  private void removePhaseClassification(UUID pool) {
    sql.update(
        "INSERT INTO account_permission(account_id, permission) VALUES (?, 'sporting-classification.manage')",
        account);
    classifications.setPool(account, pool, null);
  }

  /** Exact seasonal sporting identities and current F01 calendar capability for artwork cases. */
  private record Professional(UUID team, UUID match, CollectionState.Cycle cycle) {}

  @Test
  @DisplayName("Division presentation preserves explicit inactivity and accepts matching no-ops")
  void preservesInactiveDivisionPresentation() throws Exception {
    // Given
    UUID division = UUID.fromString("00000000-0000-4000-8000-000000000195");
    sql.update(
        "INSERT INTO sporting_division(id,name,active,color) VALUES (?,'Inactive',FALSE,'#112233')",
        division);
    Image image = new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    SportingPresentation.DivisionEdit edit =
        new SportingPresentation.DivisionEdit(
            "Renamed", "#445566", null, LogoActionEnum.REPLACE, image);

    // When
    DivisionDetail changed = presentation.setDivision(account, division, edit);
    DivisionDetail noOp =
        presentation.setDivision(
            account,
            division,
            new SportingPresentation.DivisionEdit(
                "Renamed", "#445566", null, LogoActionEnum.KEEP, null));

    // Then
    assertThat(changed.active()).isFalse();
    assertThat(changed.name()).isEqualTo("Renamed");
    assertThat(noOp).isEqualTo(changed);
    assertThat(
            sql.queryForObject(
                "SELECT logo_key FROM sporting_division WHERE id=?", String.class, division))
        .startsWith("images/divisions/");
  }

  @Test
  @DisplayName("A duplicate division rename rolls back the whole presentation change")
  void rejectsDuplicateDivisionRename() throws Exception {
    // Given
    UUID division = UUID.fromString("00000000-0000-4000-8000-000000000195");
    sql.update(
        "INSERT INTO sporting_division(id,name,active,color) VALUES (?,'Original',TRUE,'#112233')",
        division);
    Image original =
        new ValidateSportingImage().validate(SportingImageFixture.image("JPEG", 0x112233));
    DivisionDetail before =
        presentation.setDivision(
            account,
            division,
            new SportingPresentation.DivisionEdit(
                "Original", "#112233", null, LogoActionEnum.REPLACE, original));
    Image replacement =
        new ValidateSportingImage().validate(SportingImageFixture.image("PNG", 0x112233));
    ArgumentCaptor<PutObjectRequest> upload = ArgumentCaptor.forClass(PutObjectRequest.class);

    // When / Then
    assertThatThrownBy(
            () ->
                presentation.setDivision(
                    account,
                    division,
                    new SportingPresentation.DivisionEdit(
                        "synthetic", "#445566", null, LogoActionEnum.REPLACE, replacement)))
        .isInstanceOf(SportingConflictException.class);
    assertThat(configurationReads.division(account, division)).isEqualTo(before);
    assertThat(resources.divisionLogo(division, null).bytes()).isEqualTo(original.bytes());
    verify(images, times(2)).putObject(upload.capture(), any(RequestBody.class));
    images.assertDiscarded(upload.getValue());
  }

  /**
   * Authenticates the fixture operator while authorization still reads its persisted grants.
   *
   * @return Spring Security's native JWT request postprocessor for the established operator
   */
  private JwtRequestPostProcessor operator() {
    return jwt()
        .jwt(
            token ->
                token
                    .issuer("https://identity.example.invalid/")
                    .subject("auth0|presentation")
                    .claim("azp", "mobile-test"));
  }

  /**
   * Admits one real seasonless family after scenario-owned current clubs/locality are established.
   *
   * @param family canonical F01 family name for the scenario
   * @return running backend-selected current targets
   */
  private CollectionState.Cycle admitFamily(String family) {
    UUID control = UUID.randomUUID();
    sql.update(
        "INSERT INTO collection_control(id,family,enabled) VALUES (?,?,TRUE)", control, family);
    return cycles
        .admit(
            new CollectionState.StartCycle(
                UUID.randomUUID(),
                collectionWork.current().incarnationId(),
                control,
                null,
                0,
                null))
        .cycle();
  }

  /**
   * Supplies independent observation attribution without inventing a provider publication time.
   *
   * @param cycle scenario's real admitted cycle
   * @param ordinal assigned logical read position
   * @return immutable current observation context
   */
  private MatchObservation.Context context(CollectionState.Cycle cycle, long ordinal) {
    return new MatchObservation.Context(
        cycle.id(), ordinal, Instant.parse("2026-10-24T12:00:00Z"), null);
  }
}
