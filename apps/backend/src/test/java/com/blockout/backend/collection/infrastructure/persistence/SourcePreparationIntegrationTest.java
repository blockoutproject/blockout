package com.blockout.backend.collection.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.exception.InvalidSourceException;
import com.blockout.backend.collection.application.model.CollectionState.CatalogRead;
import com.blockout.backend.collection.application.model.CollectionState.CatalogStatus;
import com.blockout.backend.collection.application.model.CollectionState.ControlWork;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.model.CollectionState.SourceCatalogue;
import com.blockout.backend.collection.application.model.CollectionState.SourceValidation;
import com.blockout.backend.collection.application.model.CollectionState.StartCycle;
import com.blockout.backend.collection.application.model.RecordCollectionResult;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.service.AcceptSourceValidation;
import com.blockout.backend.collection.application.service.AdmitCollectionCycle;
import com.blockout.backend.collection.application.service.CollectionFacts;
import com.blockout.backend.collection.application.service.InterruptCollectionCycle;
import com.blockout.backend.collection.application.service.ObserveCollectionSource;
import com.blockout.backend.collection.application.service.PrepareCollectionSources;
import com.blockout.backend.collection.application.service.ReadCollectionConfiguration;
import com.blockout.backend.collection.application.service.ReadCollectionWork;
import com.blockout.backend.collection.application.service.RecordCollectionResults;
import com.blockout.backend.collection.application.service.RegisterCollectorRuntime;
import com.blockout.backend.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.backend.generated.ingestion.model.CollectionInterruptionReasonEnum;
import com.blockout.backend.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.generated.ingestion.model.SourceValidationStateEnum;
import com.blockout.backend.sporting.application.exception.SportingConflictException;
import com.blockout.backend.sporting.application.model.CatalogObservation;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.ObservationOutcome;
import com.blockout.backend.sporting.application.model.SportingViews.CataloguePack;
import com.blockout.backend.sporting.application.model.SportingViews.CataloguePhase;
import com.blockout.backend.sporting.application.model.SportingViews.CataloguePool;
import com.blockout.backend.sporting.application.model.SportingViews.CollectionSeasonView;
import com.blockout.backend.sporting.application.model.SportingViews.SourceCatalogueEntries;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import com.blockout.backend.sporting.application.service.ReadCollectionSeasons;
import com.blockout.backend.sporting.ingestion.SportingIngestion;
import com.blockout.backend.testsupport.CollectionSelectionFixture;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import jakarta.persistence.EntityManagerFactory;
import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Real committed preparation transactions with controlled time, interleaving and direct SQL
 * fixtures.
 */
@SpringBootTest
@DisplayName("Official catalogue preparation and verified historical references")
@Import(PostgresTestConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SourcePreparationIntegrationTest {
  @Autowired private PostgreSQLContainer database;
  private static final UUID ACCOUNT = UUID.fromString("00000000-0000-4000-8000-000000000166");
  private static final UUID SOURCE = UUID.fromString("00000000-0000-4000-8000-000000000167");
  private static final UUID OTHER = UUID.fromString("00000000-0000-4000-8000-000000000168");
  private static final UUID STARTUP = UUID.fromString("00000000-0000-4000-8000-000000000169");
  private static final UUID CYCLE = UUID.fromString("00000000-0000-4000-8000-000000000170");
  private static final String URL =
      "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_home.php?codent=ABCCS";
  private static final Instant NOW = Instant.parse("2026-10-20T09:00:00Z");
  @Autowired private PrepareCollectionSources preparation;
  @Autowired private AcceptSourceValidation sourceValidation;
  @Autowired private InterruptCollectionCycle interruption;
  @Autowired private ReadCollectionConfiguration configurationReads;

  @Autowired private ObserveCollectionSource discovery;

  @Autowired private ChangeCollectionSeasons seasons;
  @Autowired private ReadCollectionSeasons seasonReads;
  @Autowired private RegisterCollectorRuntime runtimes;
  @Autowired private ReadCollectionWork collectionWork;
  @Autowired private AdmitCollectionCycle cycles;
  @Autowired private SportingIngestion ingestion;
  @Autowired private RecordCollectionResults results;

  @Autowired private CollectionFacts facts;
  @Autowired private JdbcTemplate sql;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private EntityManagerFactory entityManagerFactory;
  @MockitoSpyBean private CollectionStore store;
  @MockitoBean private Clock clock;
  private UUID season;

  @Test
  @DisplayName("A qualified current root reuses the canonical season and binding before activation")
  void qualifiesOfficialSourceBeforeActivation() {
    // Given
    ObserveCollectionSource.Proposal proposal =
        new ObserveCollectionSource.Proposal(
            STARTUP,
            2026,
            CollectionProviderEnum.FFVB,
            "ABCCS",
            URI.create(URL + "&saison=2026/2027"),
            URI.create("https://www.ffvb.org/119-37-1-Championnats-Nationaux"),
            NOW,
            "Championnats nationaux",
            CollectionSourceScopeEnum.NATIONAL);

    // When
    ObserveCollectionSource.Resolved resolved = discovery.observe(proposal);

    // Then
    assertThat(resolved.seasonId()).isEqualTo(season);
    assertThat(resolved.sourceBindingId()).isEqualTo(SOURCE);
    Source source = store.source(SOURCE).orElseThrow();
    assertThat(source.acceptedUrl()).isEqualTo(URL + "&saison=2026/2027");
    assertThat(configurationReads.sourceCatalog(ACCOUNT, SOURCE).binding().source())
        .satisfies(
            binding -> {
              assertThat(binding.label()).isEqualTo("Championnats nationaux");
              assertThat(binding.scope()).isEqualTo(CollectionSourceScopeEnum.NATIONAL);
            });
    assertThat(store.ordinarySources(season, CollectionProviderEnum.FFVB))
        .extracting(Source::id)
        .containsExactly(SOURCE);
    assertThat(seasonReads.collectionState(season).collectionState())
        .isEqualTo(CollectionSeasonStateEnum.PREPARING);
    assertThat(collectionWork.work(STARTUP).validations()).isEmpty();
  }

  @Test
  @DisplayName("Unchanged FFVB and LNV sources can be confirmed during FFVB admission")
  void repeatsSettledDiscoveryDuringAdmission() {
    URI url = URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=135");
    ObserveCollectionSource.Proposal professional =
        new ObserveCollectionSource.Proposal(
            STARTUP, 2026, CollectionProviderEnum.LNV, "135", url, url, NOW, "Championship", null);
    ObserveCollectionSource.Proposal amateur =
        officialFfvb(2026, URL, null, CollectionSourceScopeEnum.REGIONAL);
    ObserveCollectionSource.Proposal conflictingScope =
        officialFfvb(2026, URL, "National", CollectionSourceScopeEnum.NATIONAL);
    ObserveCollectionSource.Proposal changedUrl =
        officialFfvb(
            2026, URL + "&saison=2026/2027", "Regional", CollectionSourceScopeEnum.REGIONAL);
    ObserveCollectionSource.Resolved ffvb = discovery.observe(amateur);
    ObserveCollectionSource.Resolved lnv = discovery.observe(professional);
    List<Source> before = store.sources(season);

    TransactionTemplate observation = new TransactionTemplate(transactions);
    observation.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            status -> {
              admitOrdinary(CollectionFamilyEnum.FFVB, CYCLE);
              observation.executeWithoutResult(
                  ignored -> {
                    sql.execute("SET LOCAL lock_timeout = '500ms'");
                    assertThat(discovery.observe(professional)).isEqualTo(lnv);
                    assertThat(discovery.observe(amateur)).isEqualTo(ffvb);
                    assertThat(discovery.observe(conflictingScope)).isEqualTo(ffvb);
                    assertThat(discovery.observe(changedUrl)).isEqualTo(ffvb);
                  });
            });

    assertThat(store.sources(season)).isEqualTo(before);

    sql.update("UPDATE sporting_season SET collection_state = 'CLOSED' WHERE id = ?", season);
    assertThatThrownBy(() -> discovery.observe(professional))
        .isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(() -> discovery.observe(amateur))
        .isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName(
      "Discovery enriches a retained official binding without changing its collector revision")
  void enrichesRetainedBinding() {
    // Given
    discovery.observe(officialFfvb(2026, URL));
    Source retained = store.source(SOURCE).orElseThrow();
    assertThat(retained.label()).isEqualTo("FFVB / ABCCS");
    ObserveCollectionSource.Proposal published =
        officialFfvb(2026, URL, "Championnats nationaux", CollectionSourceScopeEnum.NATIONAL);

    // When
    discovery.observe(published);
    discovery.observe(officialFfvb(2026, URL));

    // Then
    Source source = store.source(SOURCE).orElseThrow();
    assertThat(source.label()).isEqualTo("Championnats nationaux");
    assertThat(source.scope()).isEqualTo(CollectionSourceScopeEnum.NATIONAL);
    assertThat(source.revision()).isEqualTo(retained.revision());
  }

  @Test
  @DisplayName("A repeated proposal loads only its exact source root")
  void looksUpOnlyProposedSource() {
    // Given
    sql.update(
        "INSERT INTO collection_source_binding(id, season_id, provider, organizer_reference, candidate_url, locked, launched, validation_state) VALUES (?, ?, 'FFVB', 'LIRA', ?, FALSE, FALSE, 'UNVALIDATED')",
        OTHER,
        season,
        URL);
    ObserveCollectionSource.Proposal proposal =
        new ObserveCollectionSource.Proposal(
            STARTUP,
            2026,
            CollectionProviderEnum.FFVB,
            "ABCCS",
            URI.create(URL),
            URI.create(URL),
            NOW,
            null,
            null);
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean enabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long before =
          statistics.getEntityStatistics(SourceBindingEntity.class.getName()).getLoadCount();

      // When
      ObserveCollectionSource.Resolved resolved = discovery.observe(proposal);
      long loaded =
          statistics.getEntityStatistics(SourceBindingEntity.class.getName()).getLoadCount()
              - before;

      // Then
      assertThat(resolved.sourceBindingId()).isEqualTo(SOURCE);
      assertThat(loaded).isLessThanOrEqualTo(1);
    } finally {
      statistics.setStatisticsEnabled(enabled);
    }
  }

  @Test
  @DisplayName(
      "Lists pending validation states together while retaining interrupted or missing cycles")
  void readsValidationCyclesTogether() {
    // Given
    UUID missingSource = UUID.fromString("00000000-0000-4000-8000-000000000171");
    UUID interruptedCycle = UUID.fromString("00000000-0000-4000-8000-000000000172");
    UUID missingCycle = UUID.fromString("00000000-0000-4000-8000-000000000173");
    sql.update(
        "UPDATE collection_source_binding SET validation_state = 'PENDING', current_cycle_id = ? WHERE id = ?",
        CYCLE,
        SOURCE);
    sql.update(
        "INSERT INTO collection_cycle(cycle_order, id, incarnation_id, source_binding_id, started_at) VALUES (nextval('collection_cycle_order'), ?, ?, ?, ?)",
        CYCLE,
        STARTUP,
        SOURCE,
        Timestamp.from(NOW));
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean enabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long before = statistics.getPrepareStatementCount();
      configurationReads.sources(ACCOUNT, season);
      long singleCycleReads = statistics.getPrepareStatementCount() - before;
      sql.update(
          "INSERT INTO collection_source_binding(id, season_id, provider, organizer_reference, candidate_url, locked, launched, validation_state, current_cycle_id) VALUES (?, ?, 'FFVB', 'LIRA', ?, FALSE, FALSE, 'PENDING', ?), (?, ?, 'FFVB', 'LIRB', ?, FALSE, FALSE, 'PENDING', ?)",
          OTHER,
          season,
          URL,
          interruptedCycle,
          missingSource,
          season,
          URL,
          missingCycle);
      sql.update(
          "INSERT INTO collection_cycle(cycle_order, id, incarnation_id, source_binding_id, started_at) VALUES (nextval('collection_cycle_order'), ?, '00000000-0000-4000-8000-000000000999', ?, ?)",
          interruptedCycle,
          OTHER,
          Timestamp.from(NOW));
      before = statistics.getPrepareStatementCount();

      // When
      List<Source> sources = configurationReads.sources(ACCOUNT, season);
      long listReads = statistics.getPrepareStatementCount() - before;

      // Then
      assertThat(sources).extracting(Source::id).containsExactly(SOURCE, OTHER, missingSource);
      assertThat(sources)
          .extracting(Source::validationState)
          .containsExactly(
              SourceValidationStateEnum.PENDING,
              SourceValidationStateEnum.UNVALIDATED,
              SourceValidationStateEnum.UNVALIDATED);
      assertThat(listReads).isEqualTo(singleCycleReads);
    } finally {
      statistics.setStatisticsEnabled(enabled);
    }
  }

  @Test
  @DisplayName("A superseded incarnation cannot create even a missing season through discovery")
  void fencesNewSeasonProposal() {
    // Given
    UUID obsolete = UUID.fromString("00000000-0000-4000-8000-000000000999");
    ObserveCollectionSource.Proposal proposal =
        new ObserveCollectionSource.Proposal(
            obsolete,
            2027,
            CollectionProviderEnum.FFVB,
            "ABCCS",
            URI.create(URL),
            URI.create(URL),
            NOW,
            null,
            null);

    // When / Then
    assertThatThrownBy(() -> discovery.observe(proposal))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(
            sql.queryForObject(
                "SELECT count(*) FROM sporting_season WHERE start_year=2027", Integer.class))
        .isZero();
  }

  /**
   * Establishes one unvalidated candidate and one currently authorized operator.
   *
   * @throws Exception if isolated fixture cleanup fails
   */
  @BeforeEach
  void prepareScope() throws Exception {
    when(clock.instant()).thenReturn(NOW);
    try (Connection connection =
            DriverManager.getConnection(
                database.getJdbcUrl().replace("/postgres", "/blockout"),
                "blockout_migration",
                "harmless-migration");
        Statement cleanup = connection.createStatement()) {
      cleanup.execute("TRUNCATE collection_cycle, sporting_season, account CASCADE");
    }
    sql.update("UPDATE collector_runtime SET incarnation_id = NULL, revision = 0 WHERE id = 1");
    sql.update(
        "INSERT INTO account(id, issuer, subject, username, email) VALUES (?, 'https://identity.example.invalid/', 'auth0|preparation', 'Operator_166', 'operator@example.invalid')",
        ACCOUNT);
    sql.update(
        "INSERT INTO account_permission(account_id, permission) VALUES (?, 'collection.manage')",
        ACCOUNT);
    season = seasons.getOrCreate(2026).id();
    sql.update(
        "INSERT INTO collection_source_binding(id, season_id, provider, organizer_reference, candidate_url, locked, launched, validation_state) VALUES (?, ?, 'FFVB', 'ABCCS', ?, FALSE, FALSE, 'UNVALIDATED')",
        SOURCE,
        season,
        URL);
    runtimes.register(0, STARTUP);
  }

  @Test
  @DisplayName("Changing a candidate clears its accepted validation evidence")
  void clearsPreviousEvidence() {
    // Given
    validate(SourceValidationStateEnum.QUALIFIED, "2026/2027", null);

    // When
    Source edited =
        preparation.setCandidate(ACCOUNT, SOURCE, URI.create(URL + "&saison=2026/2027"));

    // Then
    assertThat(edited.validationState()).isEqualTo(SourceValidationStateEnum.UNVALIDATED);
    assertThat(edited.validatedAt()).isNull();
    assertThat(edited.seasonEvidence()).isNull();
    assertThat(edited.seasonConfirmed()).isFalse();
    assertThat(edited.acceptedUrl()).isNull();
  }

  @Test
  @DisplayName("A late validation cannot qualify an edited candidate")
  void rejectsEditedValidation() {
    // Given
    Source pending = preparation.requestValidation(ACCOUNT, SOURCE);
    cycles.admit(new StartCycle(CYCLE, STARTUP, null, SOURCE, pending.revision(), null));
    assertThat(collectionWork.work(STARTUP).runningValidationCycleIds()).containsExactly(CYCLE);
    preparation.setCandidate(ACCOUNT, SOURCE, URI.create(URL + "&saison=2026/2027"));

    // When / Then
    assertThat(collectionWork.work(STARTUP).runningValidationCycleIds()).isEmpty();
    assertThatThrownBy(
            () ->
                sourceValidation.submitValidation(
                    SOURCE, result(SourceValidationStateEnum.QUALIFIED, "2026/2027", null)))
        .isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(
            () ->
                interruption.interrupt(
                    CYCLE,
                    STARTUP,
                    NOW.plusSeconds(1),
                    CollectionInterruptionReasonEnum.EXECUTION_FAILED))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(configurationReads.source(ACCOUNT, SOURCE).validationState())
        .isEqualTo(SourceValidationStateEnum.UNVALIDATED);
  }

  @Test
  @DisplayName("Closing a season refuses an admitted candidate's late result")
  void rejectsClosedValidation() {
    // Given
    Source pending = preparation.requestValidation(ACCOUNT, SOURCE);
    cycles.admit(new StartCycle(CYCLE, STARTUP, null, SOURCE, pending.revision(), null));
    sql.update("UPDATE sporting_season SET collection_state = 'CLOSED' WHERE id = ?", season);

    // When / Then
    assertThat(collectionWork.work(STARTUP).runningValidationCycleIds()).containsExactly(CYCLE);
    assertThatThrownBy(
            () ->
                sourceValidation.submitValidation(
                    SOURCE, result(SourceValidationStateEnum.QUALIFIED, "2026/2027", null)))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(collectionWork.get(CYCLE).completedAt()).isNull();
  }

  @Test
  @DisplayName("Qualification and terminal completion commit together and repeat identically")
  void completesValidationAtomically() {
    // Given
    Source qualified = validate(SourceValidationStateEnum.QUALIFIED, "2026/2027", null);

    // When
    Source repeated =
        sourceValidation.submitValidation(
            SOURCE, result(SourceValidationStateEnum.QUALIFIED, "2026/2027", null));

    // Then
    assertThat(repeated).isEqualTo(qualified);
    assertThat(collectionWork.get(CYCLE).state()).isEqualTo(CollectionCycleStateEnum.COMPLETED);
    assertThat(collectionWork.get(CYCLE).completedAt()).isEqualTo(qualified.validatedAt());
    assertThatThrownBy(
            () ->
                sourceValidation.submitValidation(
                    SOURCE, result(SourceValidationStateEnum.INVALID, null, "Wrong organizer")))
        .isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName("Human confirmation cannot override the collector's invalid scope result")
  void refusesInvalidConfirmation() {
    // Given
    validate(SourceValidationStateEnum.INVALID, null, "Wrong organizer or championship");

    // When / Then
    assertThatThrownBy(() -> preparation.confirmSeason(ACCOUNT, SOURCE, "2026/2027"))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(configurationReads.source(ACCOUNT, SOURCE).validationState())
        .isEqualTo(SourceValidationStateEnum.INVALID);
  }

  @Test
  @DisplayName("Exact confirmation supplies only missing season attribution")
  void confirmsMissingAttribution() {
    // Given
    validate(SourceValidationStateEnum.CONFIRMATION_REQUIRED, null, "Season is not published");
    assertThatThrownBy(() -> preparation.confirmSeason(ACCOUNT, SOURCE, " 2026/2027"))
        .isInstanceOf(CollectionConflictException.class);

    // When
    Source confirmed = preparation.confirmSeason(ACCOUNT, SOURCE, "2026/2027");

    // Then
    assertThat(confirmed.validationState()).isEqualTo(SourceValidationStateEnum.QUALIFIED);
    assertThat(confirmed.seasonConfirmed()).isTrue();
    assertThat(confirmed.acceptedUrl()).isNull();
  }

  @Test
  @DisplayName("An obsolete unfinished validation reads as unvalidated without requeuing")
  void projectsInterruptedValidation() {
    // Given
    Source pending = preparation.requestValidation(ACCOUNT, SOURCE);
    cycles.admit(new StartCycle(CYCLE, STARTUP, null, SOURCE, pending.revision(), null));
    UUID replacement = UUID.fromString("00000000-0000-4000-8000-000000000171");
    runtimes.register(collectionWork.current().revision(), replacement);

    // When
    Source projected = configurationReads.source(ACCOUNT, SOURCE);

    // Then
    assertThat(projected.validationState()).isEqualTo(SourceValidationStateEnum.UNVALIDATED);
    assertThat(projected.revision()).isEqualTo(pending.revision());
    assertThat(
            sql.queryForObject(
                "SELECT validation_state FROM collection_source_binding WHERE id = ?",
                String.class,
                SOURCE))
        .isEqualTo("PENDING");
    assertThat(collectionWork.work(replacement).validations()).isEmpty();
    assertThat(collectionWork.work(replacement).runningValidationCycleIds()).isEmpty();
    Source renewed = preparation.requestValidation(ACCOUNT, SOURCE);
    assertThat(renewed.revision()).isGreaterThan(pending.revision());
    assertThat(collectionWork.work(replacement).validations()).hasSize(1);
  }

  @Test
  @DisplayName(
      "Explicitly interrupted validation requires fresh intent and cannot qualify the candidate")
  void explicitlyInterruptsValidation() {
    // Given
    Source pending = preparation.requestValidation(ACCOUNT, SOURCE);
    cycles.admit(new StartCycle(CYCLE, STARTUP, null, SOURCE, pending.revision(), null));
    SourceValidation qualified = result(SourceValidationStateEnum.QUALIFIED, "2026/2027", null);

    // When
    Cycle terminal =
        interruption.interrupt(
            CYCLE,
            STARTUP,
            qualified.observedAt(),
            CollectionInterruptionReasonEnum.EXECUTION_FAILED);

    // Then
    assertThat(terminal.state()).isEqualTo(CollectionCycleStateEnum.INTERRUPTED);
    assertThat(collectionWork.get(CYCLE)).isEqualTo(terminal);
    assertThat(
            interruption.interrupt(
                CYCLE,
                STARTUP,
                qualified.observedAt(),
                CollectionInterruptionReasonEnum.EXECUTION_FAILED))
        .isEqualTo(terminal);
    Source retained = store.source(SOURCE).orElseThrow();
    assertThat(retained.validationState()).isEqualTo(SourceValidationStateEnum.UNVALIDATED);
    assertThat(retained.currentCycleId()).isEqualTo(CYCLE);
    assertThatThrownBy(() -> sourceValidation.submitValidation(SOURCE, qualified))
        .isInstanceOf(CollectionConflictException.class);
    Source source = configurationReads.source(ACCOUNT, SOURCE);
    assertThat(source.validationState()).isEqualTo(SourceValidationStateEnum.UNVALIDATED);
    assertThat(source.validatedAt()).isNull();
    assertThat(source.acceptedUrl()).isNull();
    assertThat(collectionWork.work(STARTUP).validations()).isEmpty();
    Source renewed = preparation.requestValidation(ACCOUNT, SOURCE);
    assertThat(renewed.currentCycleId()).isNull();
    assertThat(renewed.revision()).isGreaterThan(pending.revision());
    assertThat(collectionWork.work(STARTUP).validations()).hasSize(1);
  }

  @Test
  @DisplayName("A validation at the revision ceiling can still record its interruption")
  void interruptsValidationAtRevisionCeiling() {
    // Given
    long revision = 9_007_199_254_740_991L;
    preparation.requestValidation(ACCOUNT, SOURCE);
    sql.update("UPDATE collection_source_binding SET revision=? WHERE id=?", revision, SOURCE);
    cycles.admit(new StartCycle(CYCLE, STARTUP, null, SOURCE, revision, null));

    // When
    Cycle terminal =
        interruption.interrupt(
            CYCLE, STARTUP, NOW.plusSeconds(1), CollectionInterruptionReasonEnum.EXECUTION_FAILED);

    // Then
    assertThat(collectionWork.get(CYCLE)).isEqualTo(terminal);
    assertThat(terminal.state()).isEqualTo(CollectionCycleStateEnum.INTERRUPTED);
    assertThat(store.source(SOURCE).orElseThrow().revision()).isEqualTo(revision);
    assertThat(configurationReads.source(ACCOUNT, SOURCE).validationState())
        .isEqualTo(SourceValidationStateEnum.UNVALIDATED);
    assertThat(collectionWork.work(STARTUP).validations()).isEmpty();
  }

  @Test
  @DisplayName("A source read remains available when renewal removes its loaded cycle")
  void readsSourceAfterCycleReplacement() {
    // Given
    Source pending = preparation.requestValidation(ACCOUNT, SOURCE);
    cycles.admit(new StartCycle(CYCLE, STARTUP, null, SOURCE, pending.revision(), null));
    UUID replacement = UUID.fromString("00000000-0000-4000-8000-000000000171");
    runtimes.register(collectionWork.current().revision(), replacement);
    TransactionTemplate renewal = new TransactionTemplate(transactions);
    renewal.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    // Configure Mockito without entering transaction advice; application actions retain their
    // proxy.
    CollectionStore persistence = AopTestUtils.getUltimateTargetObject(store);
    doAnswer(
            invocation -> {
              Object loaded = invocation.callRealMethod();
              // Commit renewal between the two reads, without timing-dependent threads.
              renewal.executeWithoutResult(
                  status -> preparation.requestValidation(ACCOUNT, SOURCE));
              return loaded;
            })
        .when(persistence)
        .source(SOURCE);

    // When
    Source projected = configurationReads.source(ACCOUNT, SOURCE);

    // Then
    assertThat(projected.id()).isEqualTo(SOURCE);
    assertThat(projected.validationState()).isEqualTo(SourceValidationStateEnum.UNVALIDATED);
    assertThat(projected.revision()).isEqualTo(pending.revision());
    assertThat(store.cycle(CYCLE)).isEmpty();
    assertThat(collectionWork.work(replacement).validations())
        .singleElement()
        .satisfies(
            candidate -> assertThat(candidate.revision()).isGreaterThan(projected.revision()));
  }

  @ParameterizedTest
  @ValueSource(longs = {1, 9_007_199_254_740_991L})
  @DisplayName(
      "A repeated pending request retains one intent even at the collector revision ceiling")
  void retainsPendingRequest(long revision) {
    // Given
    preparation.requestValidation(ACCOUNT, SOURCE);
    sql.update("UPDATE collection_source_binding SET revision=? WHERE id=?", revision, SOURCE);
    Source pending = store.source(SOURCE).orElseThrow();

    // When
    Source repeated = preparation.requestValidation(ACCOUNT, SOURCE);

    // Then
    assertThat(repeated).isEqualTo(pending);
    assertThat(collectionWork.work(STARTUP).validations()).hasSize(1);
  }

  @Test
  @DisplayName("Activation has no source or mapping prerequisite and is repeatable")
  void activatesSeasonWithoutCatalogue() {
    // Given
    assertThat(configurationReads.sourceCatalog(ACCOUNT, SOURCE).binding().catalog().status())
        .isEqualTo(CatalogStatus.NOT_READ);

    // When
    CollectionSeasonView activated = preparation.activate(ACCOUNT, season);

    // Then
    assertThat(activated.collectionState()).isEqualTo(CollectionSeasonStateEnum.ACTIVE);
    assertThat(preparation.activate(ACCOUNT, season)).isEqualTo(activated);
    assertThat(configurationReads.source(ACCOUNT, SOURCE).locked()).isFalse();
    assertThat(collectionWork.work(STARTUP).controls())
        .noneMatch(control -> season.equals(control.seasonId()));
  }

  @Test
  @DisplayName("A classified FFVB pool enters collection only after season activation")
  void gatesSportingWorkAtSeasonActivation() {
    // Given
    discovery.observe(officialFfvb(2026, URL));
    Cycle preparing = admitOrdinary(CollectionFamilyEnum.FFVB, CYCLE);
    CatalogObservation.Pool candidate =
        new CatalogObservation.Pool(
            "National", "N2", "A", null, null, URI.create(URL), null, "Pool A");
    UUID pool =
        submitCatalog(preparing, 1, true, List.of(candidate)).outcomes().getFirst().resourceId();
    UUID division = UUID.fromString("00000000-0000-4000-8000-000000000181");
    sql.update(
        "INSERT INTO sporting_division(id, name, active, color) VALUES (?, 'Nationale 2', TRUE, '#ffffff')",
        division);
    sql.update(
        "UPDATE sporting_pool SET setting_division_id=?, setting_format='_6X6', setting_gender='MALE' WHERE id=?",
        division,
        pool);
    results.complete(preparing.id(), NOW.plusSeconds(15));
    UUID nextCycle = UUID.fromString("00000000-0000-4000-8000-000000000182");
    Cycle beforeActivation = admitOrdinary(CollectionFamilyEnum.FFVB, nextCycle);
    assertThat(collectionWork.targets(beforeActivation.id(), 0, 50).items())
        .extracting(target -> target.target().kind())
        .containsExactly(CollectionTargetKindEnum.DISCOVERY);
    results.complete(beforeActivation.id(), NOW.plusSeconds(16));

    // When
    preparation.activate(ACCOUNT, season);
    Cycle active =
        admitOrdinary(
            CollectionFamilyEnum.FFVB, UUID.fromString("00000000-0000-4000-8000-000000000183"));

    // Then
    assertThat(collectionWork.targets(active.id(), 0, 50).items())
        .anySatisfy(
            target -> {
              assertThat(target.target().kind()).isEqualTo(CollectionTargetKindEnum.CALENDAR);
              assertThat(target.target().poolId()).isEqualTo(pool);
            });
  }

  @Test
  @DisplayName(
      "Catalogue health retains the last accepted full read after partial or unavailable reads")
  void retainsLastCompleteCatalogue() {
    // Given
    discovery.observe(officialFfvb(2026, URL));
    Cycle cycle = admitOrdinary(CollectionFamilyEnum.FFVB, CYCLE);
    CatalogObservation.Pool prior =
        new CatalogObservation.Pool(
            "National", "N2", "A", null, null, URI.create(URL), null, "Pool A");
    submitCatalog(cycle, 1, true, List.of(prior));
    CatalogRead complete = configurationReads.sourceCatalog(ACCOUNT, SOURCE).binding().catalog();
    assertThat(complete.status()).isEqualTo(CatalogStatus.COMPLETE);
    assertThat(complete.lastCompleteReadAt()).isEqualTo(NOW.plusSeconds(1));

    // When
    submitCatalog(cycle, 2, false, List.of());
    CatalogRead partial = configurationReads.sourceCatalog(ACCOUNT, SOURCE).binding().catalog();
    URI reason = URI.create("urn:blockout:acquisition:technical");
    CollectionSelectionFixture.startRead(
        sql, cycle.id(), SOURCE, CollectionTargetKindEnum.DISCOVERY, 3, NOW);
    results.record(
        cycle.id(),
        new RecordCollectionResult(
            SOURCE,
            CollectionStageEnum.DISCOVERY,
            CollectionPhaseEnum.ACQUISITION,
            3,
            NOW.plusSeconds(3),
            CollectionOutcomeEnum.FAILED,
            reason,
            null,
            null,
            null));

    // Then
    assertThat(partial.status()).isEqualTo(CatalogStatus.PARTIAL);
    assertThat(partial.lastReadAt()).isEqualTo(NOW.plusSeconds(2));
    assertThat(partial.lastCompleteReadAt()).isEqualTo(complete.lastCompleteReadAt());
    SourceCatalogue source = configurationReads.sourceCatalog(ACCOUNT, SOURCE);
    CatalogRead unavailable = source.binding().catalog();
    assertThat(unavailable.status()).isEqualTo(CatalogStatus.UNAVAILABLE);
    assertThat(unavailable.lastReadAt()).isEqualTo(NOW.plusSeconds(3));
    assertThat(unavailable.evidence().reasonType()).isEqualTo(reason);
    assertThat(unavailable.lastCompleteReadAt()).isEqualTo(complete.lastCompleteReadAt());
    assertThat(source.entries().packs())
        .singleElement()
        .satisfies(
            pack -> {
              assertThat(pack.label()).isEqualTo("National");
              assertThat(pack.pools()).extracting(CataloguePool::label).containsExactly("Pool A");
            });
  }

  @Test
  @DisplayName("An LNV catalogue returns each attested phase once, preserving accepted labels")
  void scopesLnvCatalogueToChampionship() {
    // Given
    URI url = URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=135");
    UUID lnv =
        discovery
            .observe(
                new ObserveCollectionSource.Proposal(
                    STARTUP,
                    2026,
                    CollectionProviderEnum.LNV,
                    "135",
                    url,
                    url,
                    NOW,
                    null,
                    CollectionSourceScopeEnum.REGIONAL))
            .sourceBindingId();
    assertThat(store.source(lnv).orElseThrow().scope()).isNull();
    Cycle cycle = admitOrdinary(CollectionFamilyEnum.LNV, CYCLE);
    CatalogObservation.Pool regular =
        new CatalogObservation.Pool("135", "135", "193", null, "310", url, null, "Groupe A");
    CatalogObservation.Pool regularSecondGroup =
        new CatalogObservation.Pool("135", "135", "193", null, "311", url, null, "Groupe B");
    CatalogObservation.Pool unnamed =
        new CatalogObservation.Pool("135", "135", "192", null, "312", url, null, "Groupe C");
    ingestion.catalog(
        lnv,
        new CatalogObservation(
            new MatchObservation.Context(cycle.id(), 1, NOW, null),
            true,
            List.of(unnamed, regularSecondGroup, regular),
            Map.of("193", "Saison régulière")));

    // When / Then
    CatalogObservation.Pool foreignStage =
        new CatalogObservation.Pool("139", "139", "196", null, "313", url, null, "Foreign");
    assertThatThrownBy(
            () ->
                ingestion.catalog(
                    lnv,
                    new CatalogObservation(
                        new MatchObservation.Context(cycle.id(), 2, NOW, null),
                        true,
                        List.of(foreignStage))))
        .isInstanceOf(SportingConflictException.class);

    // When
    CatalogObservation.Pool newlyQualified =
        new CatalogObservation.Pool("135", "135", "194", null, "314", url, null, "Groupe D");
    ingestion.catalog(
        lnv,
        new CatalogObservation(
            new MatchObservation.Context(cycle.id(), 3, NOW, null),
            false,
            List.of(regular, newlyQualified),
            Map.of("193", "Partial observation name", "194", "New phase name")));

    // Then
    SourceCatalogueEntries entries = configurationReads.sourceCatalog(ACCOUNT, lnv).entries();
    assertThat(entries.packs()).isEmpty();
    assertThat(entries.phases())
        .containsExactly(
            new CataloguePhase("193", "Saison régulière"),
            new CataloguePhase("192", null),
            new CataloguePhase("194", null));
  }

  @Test
  @DisplayName("Pause never unlocks an accepted source while new roots remain preparable")
  void preservesLocksInActiveSeason() {
    // Given
    discovery.observe(officialFfvb(2026, URL));
    preparation.activate(ACCOUNT, season);
    sql.update("UPDATE collection_control SET enabled = FALSE WHERE season_id = ?", season);
    sql.update(
        "INSERT INTO collection_source_binding(id, season_id, provider, organizer_reference, candidate_url, locked, launched, validation_state) VALUES (?, ?, 'FFVB', 'LIRA', ?, FALSE, FALSE, 'UNVALIDATED')",
        OTHER,
        season,
        URL);

    // When / Then
    assertThatThrownBy(
            () -> preparation.setCandidate(ACCOUNT, SOURCE, URI.create(URL + "&saison=2027/2028")))
        .isInstanceOf(CollectionConflictException.class);

    // When
    Source pending = preparation.requestValidation(ACCOUNT, OTHER);

    // Then
    assertThat(pending.validationState()).isEqualTo(SourceValidationStateEnum.PENDING);
    assertThat(configurationReads.source(ACCOUNT, SOURCE).acceptedUrl()).isEqualTo(URL);
  }

  @ParameterizedTest
  @ValueSource(strings = {"sporting-classification.manage", "stream-links.moderate"})
  @DisplayName("Other management grants do not authorize source changes")
  void requiresCurrentCollectionGrant(String permission) {
    // Given
    sql.update("DELETE FROM account_permission WHERE account_id = ?", ACCOUNT);
    sql.update(
        "INSERT INTO account_permission(account_id, permission) VALUES (?, ?)",
        ACCOUNT,
        permission);

    // When / Then
    assertThatThrownBy(() -> preparation.requestValidation(ACCOUNT, SOURCE))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> preparation.activate(ACCOUNT, season))
        .isInstanceOf(AccessDeniedException.class);
    assertThat(seasonReads.collectionState(season).collectionState())
        .isEqualTo(CollectionSeasonStateEnum.PREPARING);
    assertThat(
            sql.queryForObject(
                "SELECT validation_state FROM collection_source_binding WHERE id = ?",
                String.class,
                SOURCE))
        .isEqualTo("UNVALIDATED");
  }

  @Test
  @DisplayName(
      "Manual creation stores an unqualified candidate instead of a second organizer registry")
  void createsUnqualifiedCandidate() {
    // Given
    URI candidate = URI.create(URL);

    // When
    Source created =
        preparation.create(ACCOUNT, season, CollectionProviderEnum.FFVB, "LIRA", candidate);

    // Then
    assertThat(created.validationState()).isEqualTo(SourceValidationStateEnum.UNVALIDATED);
    assertThat(created.acceptedUrl()).isNull();
    assertThat(created.locked()).isFalse();
  }

  @Test
  @DisplayName("An existing source root cannot be replaced by creation")
  void refusesDuplicateBinding() {
    // Given
    URI replacement = URI.create(URL + "&saison=2027/2028");

    // When / Then
    assertThatThrownBy(
            () ->
                preparation.create(
                    ACCOUNT, season, CollectionProviderEnum.FFVB, "ABCCS", replacement))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(configurationReads.sources(ACCOUNT, season)).hasSize(1);
    assertThat(configurationReads.source(ACCOUNT, SOURCE).candidateUrl()).isEqualTo(URL);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://user:secret@www.ffvb.org/source",
        "file:///etc/passwd",
        "https://source.example.invalid:65536/calendar",
        "/relative/source"
      })
  @DisplayName("Candidate creation refuses credentials, invalid ports and non-HTTP addresses")
  void refusesUnusableCandidate(String url) {
    // Given
    URI candidate = URI.create(url);

    // When / Then
    assertThatThrownBy(
            () ->
                preparation.create(ACCOUNT, season, CollectionProviderEnum.FFVB, "LIRA", candidate))
        .isInstanceOf(InvalidSourceException.class);
    assertThat(configurationReads.sources(ACCOUNT, season)).hasSize(1);
  }

  @Test
  @DisplayName(
      "Preparing a later season cannot replace accepted references or reopen closed history")
  void preservesOlderSeason() {
    // Given
    discovery.observe(officialFfvb(2026, URL));
    preparation.activate(ACCOUNT, season);
    sql.update("UPDATE sporting_season SET collection_state = 'CLOSED' WHERE id = ?", season);
    UUID nextSeason = seasons.getOrCreate(2027).id();

    // When
    preparation.create(
        ACCOUNT,
        nextSeason,
        CollectionProviderEnum.FFVB,
        "ABCCS",
        URI.create(URL + "&saison=2027/2028"));

    // Then
    assertThat(configurationReads.source(ACCOUNT, SOURCE).acceptedUrl()).isEqualTo(URL);
    assertThat(seasons.getOrCreate(2026).id()).isEqualTo(season);
    assertThat(seasonReads.collectionState(season).collectionState())
        .isEqualTo(CollectionSeasonStateEnum.CLOSED);
    assertThat(seasonReads.collectionState(nextSeason).collectionState())
        .isEqualTo(CollectionSeasonStateEnum.PREPARING);
    assertThatThrownBy(
            () ->
                preparation.create(
                    ACCOUNT, season, CollectionProviderEnum.FFVB, "LIRA", URI.create(URL)))
        .isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName("Activating a later season leaves the preceding active season and reference intact")
  void keepsSimultaneousActiveSeasons() {
    // Given
    discovery.observe(officialFfvb(2026, URL));
    preparation.activate(ACCOUNT, season);
    String nextUrl = URL + "&saison=2027/2028";
    ObserveCollectionSource.Resolved next = discovery.observe(officialFfvb(2027, nextUrl));

    // When
    preparation.activate(ACCOUNT, next.seasonId());

    // Then
    assertThat(seasonReads.collectionState(season).collectionState())
        .isEqualTo(CollectionSeasonStateEnum.ACTIVE);
    assertThat(seasonReads.collectionState(next.seasonId()).collectionState())
        .isEqualTo(CollectionSeasonStateEnum.ACTIVE);
    assertThat(configurationReads.source(ACCOUNT, SOURCE).acceptedUrl()).isEqualTo(URL);
    assertThat(configurationReads.source(ACCOUNT, next.sourceBindingId()).acceptedUrl())
        .isEqualTo(nextUrl);
  }

  @Test
  @DisplayName(
      "Season activation does not promote a verified historical reference to ordinary work")
  void preservesInitialImportReference() {
    // Given
    validate(SourceValidationStateEnum.QUALIFIED, "2026/2027", null);
    UUID control = UUID.fromString("00000000-0000-4000-8000-000000000172");
    UUID request = UUID.fromString("00000000-0000-4000-8000-000000000173");
    UUID initialCycle = UUID.fromString("00000000-0000-4000-8000-000000000174");
    sql.update(
        "INSERT INTO collection_control(id, season_id, family, enabled, request_id, requested_mode) VALUES (?, ?, 'FFVB', FALSE, ?, 'INITIAL_IMPORT')",
        control,
        season,
        request);
    sql.update(
        "INSERT INTO collection_request_source(control_id, source_binding_id) VALUES (?, ?)",
        control,
        SOURCE);
    cycles.admit(new StartCycle(initialCycle, STARTUP, control, null, 0, request));
    Source imported = configurationReads.source(ACCOUNT, SOURCE);
    assertThat(imported.locked()).isTrue();
    assertThat(imported.launched()).isFalse();
    assertThat(imported.acceptedUrl()).isEqualTo(URL);
    assertThat(seasonReads.collectionState(season).collectionState())
        .isEqualTo(CollectionSeasonStateEnum.PREPARING);

    // When
    preparation.activate(ACCOUNT, season);

    // Then
    assertThat(configurationReads.source(ACCOUNT, SOURCE).acceptedUrl())
        .isEqualTo(imported.acceptedUrl());
    assertThat(store.ordinarySources(season, CollectionProviderEnum.FFVB)).isEmpty();
    assertThat(
            sql.queryForObject(
                "SELECT enabled FROM collection_control WHERE id = ?", Boolean.class, control))
        .isFalse();
    assertThat(collectionWork.targets(initialCycle, 0, 50).items())
        .singleElement()
        .satisfies(target -> assertThat(target.target().url()).isEqualTo(URL));
  }

  @Test
  @DisplayName("An FFVB catalogue groups every current pool of the selected source by pack")
  void scopesFfvbCatalogueToSource() {
    // Given
    UUID pack = UUID.fromString("00000000-0000-4000-8000-000000000175");
    UUID pool = UUID.fromString("00000000-0000-4000-8000-000000000176");
    UUID foreignPack = UUID.fromString("00000000-0000-4000-8000-000000000177");
    UUID secondPack = UUID.fromString("00000000-0000-4000-8000-000000000178");
    UUID withdrawnPool = UUID.fromString("00000000-0000-4000-8000-000000000179");
    UUID foreignPool = UUID.fromString("00000000-0000-4000-8000-000000000180");
    UUID secondPackPool = UUID.fromString("00000000-0000-4000-8000-000000000181");
    sql.update(
        """
        INSERT INTO sporting_pack(id, season_id, provider, organizer_reference, reference) VALUES
          (?, ?, 'FFVB', 'ABCCS', 'National'),
          (?, ?, 'FFVB', 'ABCCS', 'Youth'),
          (?, ?, 'FFVB', 'LIRA', 'Regional')
        """,
        pack,
        season,
        secondPack,
        season,
        foreignPack,
        season);
    sql.update(
        """
        INSERT INTO sporting_pool(id, season_id, pack_id, provider, organizer_reference,
          competition_reference, reference, source_name, catalog_eligible) VALUES
          (?, ?, ?, 'FFVB', 'ABCCS', 'National', 'B', 'Beta', TRUE),
          (?, ?, ?, 'FFVB', 'ABCCS', 'National', 'A', 'Alpha', TRUE),
          (?, ?, ?, 'FFVB', 'ABCCS', 'National', 'C', 'Withdrawn', FALSE),
          (?, ?, ?, 'FFVB', 'LIRA', 'Regional', 'A', 'Foreign', TRUE),
          (?, ?, ?, 'FFVB', 'ABCCS', 'Youth', 'A', 'Youth A', TRUE)
        """,
        OTHER,
        season,
        pack,
        pool,
        season,
        pack,
        withdrawnPool,
        season,
        pack,
        foreignPool,
        season,
        foreignPack,
        secondPackPool,
        season,
        secondPack);

    // When
    SourceCatalogueEntries entries = configurationReads.sourceCatalog(ACCOUNT, SOURCE).entries();

    // Then
    assertThat(entries.phases()).isEmpty();
    assertThat(entries.packs())
        .containsExactly(
            new CataloguePack(
                pack,
                "National",
                List.of(new CataloguePool(pool, "Alpha"), new CataloguePool(OTHER, "Beta"))),
            new CataloguePack(
                secondPack, "Youth", List.of(new CataloguePool(secondPackPool, "Youth A"))));
  }

  private ObserveCollectionSource.Proposal officialFfvb(long year, String url) {
    return officialFfvb(year, url, null, null);
  }

  private ObserveCollectionSource.Proposal officialFfvb(
      long year, String url, String name, CollectionSourceScopeEnum scope) {
    return new ObserveCollectionSource.Proposal(
        STARTUP,
        year,
        CollectionProviderEnum.FFVB,
        "ABCCS",
        URI.create(url),
        URI.create("https://www.ffvb.org/119-37-1-Championnats-Nationaux"),
        NOW,
        name,
        scope);
  }

  private Cycle admitOrdinary(CollectionFamilyEnum family, UUID cycleId) {
    ControlWork control =
        collectionWork.work(STARTUP).controls().stream()
            .filter(
                candidate -> season.equals(candidate.seasonId()) && candidate.family() == family)
            .findFirst()
            .orElseThrow();
    return cycles
        .admit(
            family == CollectionFamilyEnum.FFVB
                ? CollectionSelectionFixture.select(
                    facts, cycleId, STARTUP, control.id(), control.revision())
                : new StartCycle(cycleId, STARTUP, control.id(), null, control.revision(), null))
        .cycle();
  }

  private ObservationOutcome.Catalog submitCatalog(
      Cycle cycle, long ordinal, boolean complete, List<CatalogObservation.Pool> pools) {
    CollectionSelectionFixture.startRead(
        sql, cycle.id(), SOURCE, CollectionTargetKindEnum.DISCOVERY, ordinal, NOW);
    return ingestion.catalog(
        SOURCE,
        new CatalogObservation(
            new MatchObservation.Context(cycle.id(), ordinal, NOW.plusSeconds(ordinal), null),
            complete,
            pools));
  }

  /**
   * Runs the real explicit validation request, admission and completion for this fixture.
   *
   * @param state collector's terminal qualification
   * @param evidence attributable season evidence, when available
   * @param reason safe explanatory reason, when needed
   * @return accepted current source
   */
  private Source validate(SourceValidationStateEnum state, String evidence, String reason) {
    Source pending = preparation.requestValidation(ACCOUNT, SOURCE);
    cycles.admit(new StartCycle(CYCLE, STARTUP, null, SOURCE, pending.revision(), null));
    return sourceValidation.submitValidation(SOURCE, result(state, evidence, reason));
  }

  /**
   * Creates terminal evidence for the explicitly admitted fixture cycle.
   *
   * @param state terminal qualification
   * @param evidence optional season evidence
   * @param reason optional safe explanation
   * @return immutable evidence with a deterministic completion instant
   */
  private SourceValidation result(SourceValidationStateEnum state, String evidence, String reason) {
    return new SourceValidation(CYCLE, state, NOW.plusSeconds(1), evidence, reason, null);
  }
}
