package com.blockout.backend.collection.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.exception.CollectionNotFoundException;
import com.blockout.backend.collection.application.model.CollectionResult;
import com.blockout.backend.collection.application.model.CollectionState;
import com.blockout.backend.collection.application.model.CollectionState.Admission;
import com.blockout.backend.collection.application.model.CollectionState.StartCycle;
import com.blockout.backend.collection.application.model.RecordCollectionResult;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.service.AdmitCollectionCycle;
import com.blockout.backend.collection.application.service.ChangeCollectionControls;
import com.blockout.backend.collection.application.service.CloseCollectionSeason;
import com.blockout.backend.collection.application.service.CollectionCycleAccess;
import com.blockout.backend.collection.application.service.CollectionCycleAccess.AdmittedScope;
import com.blockout.backend.collection.application.service.CollectorRuntimeAccess;
import com.blockout.backend.collection.application.service.FfvbCollectionPolicy;
import com.blockout.backend.collection.application.service.FfvbDispatch;
import com.blockout.backend.collection.application.service.FfvbRoleGrants;
import com.blockout.backend.collection.application.service.FfvbRoleGrants.Grant;
import com.blockout.backend.collection.application.service.FfvbSelection;
import com.blockout.backend.collection.application.service.InterruptCollectionCycle;
import com.blockout.backend.collection.application.service.ReadCollectionConfiguration;
import com.blockout.backend.collection.application.service.ReadCollectionWork;
import com.blockout.backend.collection.application.service.ReadFfvbDemand;
import com.blockout.backend.collection.application.service.RecordCollectionResults;
import com.blockout.backend.collection.application.service.RegisterCollectorRuntime;
import com.blockout.backend.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.backend.generated.ingestion.model.CollectionInterruptionReasonEnum;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.generated.ingestion.model.FfvbHoldEnum;
import com.blockout.backend.generated.ingestion.model.FfvbOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.FfvbPurposeEnum;
import com.blockout.backend.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.ResultStateEnum;
import com.blockout.backend.generated.ingestion.model.SportFormatEnum;
import com.blockout.backend.generated.ingestion.model.SportGenderEnum;
import com.blockout.backend.generated.ingestion.model.StandingsPublicationStateEnum;
import com.blockout.backend.sporting.application.model.CalendarObservation;
import com.blockout.backend.sporting.application.model.CatalogObservation;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.ObservationOrder;
import com.blockout.backend.sporting.application.model.ObservationOutcome;
import com.blockout.backend.sporting.application.model.PoolKey;
import com.blockout.backend.sporting.application.model.SportingClassification;
import com.blockout.backend.sporting.application.model.StandingsObservation;
import com.blockout.backend.sporting.application.model.TeamCandidate;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import com.blockout.backend.sporting.application.service.ChangeSportingClassification;
import com.blockout.backend.sporting.application.service.ReadSportingAcquisition;
import com.blockout.backend.sporting.domain.MatchFacts.SetScore;
import com.blockout.backend.sporting.ingestion.AcceptCalendar;
import com.blockout.backend.sporting.ingestion.SportingIngestion;
import com.blockout.backend.sporting.support.SportingIdentityFixture;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import com.blockout.backend.testsupport.PostgresTestDatabase;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.persistence.EntityManagerFactory;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.openapitools.jackson.nullable.JsonNullable;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Exercises the real admission and sporting services against migrated PostgreSQL. The clock
 * controls cadence. Spies observe or interleave work without replacing the persistence path.
 */
@Import({PostgresTestConfiguration.class, SportingIdentityFixture.class})
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Collector admission and transaction-held incarnation fence")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CollectionAdmissionIntegrationTest {
  private static final String GUARD_ACQUISITION = "guard_acquisition";
  private static final String TARGET_PREPARATION = "target_preparation";
  private static final String TARGET_SELECTION = "target_selection";
  private static final String TRANSACTION_COMPLETION = "transaction_completion";

  private static final UUID STARTUP = UUID.fromString("00000000-0000-4000-8000-000000000149");
  private static final UUID REPLACEMENT = UUID.fromString("00000000-0000-4000-8000-000000000150");
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000151");
  private static final UUID SOURCE = UUID.fromString("00000000-0000-4000-8000-000000000152");
  private static final UUID CYCLE = UUID.fromString("00000000-0000-4000-8000-000000000153");
  private static final Instant NOW = Instant.parse("2026-10-19T10:00:00Z");
  private static final UUID DIVISION = UUID.fromString("00000000-0000-4000-8000-000000000154");
  private static final UUID FOLLOW_UP = UUID.fromString("00000000-0000-4000-8000-000000000155");
  private static final UUID COMPETITOR = UUID.fromString("00000000-0000-4000-8000-000000000157");
  private static final UUID LNV_CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000160");
  private static final UUID LNV_CYCLE = UUID.fromString("00000000-0000-4000-8000-000000000161");
  private static final UUID LNV_SOURCE = UUID.fromString("00000000-0000-4000-8000-000000000163");
  private static final UUID LNV_MATCH_AT_FIVE =
      UUID.fromString("00000000-0000-4000-8000-000000000005");

  @Autowired private PostgreSQLContainer database;
  @MockitoBean private Clock clock;
  @Autowired private SportingIdentityFixture identities;
  @Autowired private RegisterCollectorRuntime runtimes;
  @Autowired private CollectorRuntimeAccess runtimeAccess;
  @Autowired private ReadCollectionWork collectionWork;
  @Autowired private AdmitCollectionCycle cycles;
  @Autowired private CollectionCycleAccess cycleAccess;
  @Autowired private FfvbRoleGrants grants;
  @Autowired private ReadFfvbDemand ffvbDemand;
  @Autowired private FfvbDispatch dispatch;
  @Autowired private RecordCollectionResults results;
  @Autowired private CloseCollectionSeason closure;
  @Autowired private ChangeCollectionControls controlChanges;
  @Autowired private ReadCollectionConfiguration configuration;
  @Autowired private InterruptCollectionCycle interruption;

  @Autowired private ChangeCollectionSeasons seasons;
  @Autowired private AcceptCalendar calendars;
  @Autowired private SportingIngestion ingestion;
  @Autowired private ChangeSportingClassification classifications;
  @Autowired private JdbcTemplate sql;
  @Autowired private MeterRegistry meters;
  @Autowired private MockMvc mvc;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private EntityManagerFactory entityManagerFactory;
  @MockitoSpyBean private CollectionStore store;
  @MockitoSpyBean private ReadSportingAcquisition acquisitionReads;
  private UUID season;

  /** Recreates a qualified active source; no provider data or operator endpoint is involved. */
  @BeforeEach
  void prepareScope() {
    Mockito.when(clock.instant()).thenReturn(NOW);
    try (Connection connection =
            DriverManager.getConnection(
                database.getJdbcUrl().replace("/postgres", "/blockout"),
                "blockout_migration",
                "harmless-migration");
        Statement cleanup = connection.createStatement()) {
      cleanup.execute(
          "TRUNCATE collection_control, collection_source_binding, collection_cycle, collection_ffvb_retry, sporting_season, sporting_club, sporting_division, account CASCADE");
    } catch (SQLException exception) {
      throw new IllegalStateException(exception);
    }
    sql.update("UPDATE collector_runtime SET incarnation_id = NULL, revision = 0 WHERE id = 1");
    season = seasons.getOrCreate(2026).id();
    sql.update("UPDATE sporting_season SET collection_state = 'ACTIVE' WHERE id = ?", season);
    sql.update(
        "INSERT INTO collection_control(id, season_id, family, enabled, revision) VALUES (?, ?, 'FFVB', TRUE, 0)",
        CONTROL,
        season);
    sql.update(
        "INSERT INTO collection_source_binding(id,season_id,provider,organizer_reference,candidate_url,accepted_url,revision,validation_state,locked,launched) VALUES (?,?,'FFVB','ABCCS','https://www.ffvb.org/source','https://www.ffvb.org/source',0,'QUALIFIED',TRUE,TRUE)",
        SOURCE,
        season);
    runtimes.register(0, STARTUP);
  }

  @Test
  @DisplayName("PostgreSQL refuses duplicate seasonal controls")
  void refusesDuplicateSeasonalControl() {
    // Given
    UUID duplicate = UUID.fromString("00000000-0000-4000-8000-000000000199");

    // When / Then
    assertThatThrownBy(
            () ->
                sql.update(
                    "INSERT INTO collection_control(id,season_id,family,enabled) VALUES (?,?,'FFVB',TRUE)",
                    duplicate,
                    season))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  @DisplayName("PostgreSQL refuses duplicate source roots")
  void refusesDuplicateSourceRoot() {
    // Given
    UUID duplicate = UUID.fromString("00000000-0000-4000-8000-000000000199");

    // When / Then
    assertThatThrownBy(
            () ->
                sql.update(
                    "INSERT INTO collection_source_binding(id,season_id,provider,organizer_reference,validation_state,locked,launched) VALUES (?,?,'FFVB','ABCCS','UNVALIDATED',FALSE,FALSE)",
                    duplicate,
                    season))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  @DisplayName("Rejects revision exhaustion without replacing the current incarnation")
  void rejectsRevisionExhaustion() {
    // Given
    sql.update("UPDATE collector_runtime SET revision = 9007199254740991 WHERE id = 1");

    // When / Then
    assertThatThrownBy(() -> runtimes.register(9_007_199_254_740_991L, REPLACEMENT))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(collectionWork.current().incarnationId()).isEqualTo(STARTUP);
  }

  @Test
  @DisplayName("Reading current work does not admit cycles or advance configuration")
  void keepsWorkReadOnly() {
    // Given
    long revision =
        sql.queryForObject(
            "SELECT revision FROM collection_control WHERE id = ?", Long.class, CONTROL);

    // When
    collectionWork.work(STARTUP);
    collectionWork.work(STARTUP);

    // Then
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM collection_cycle", Long.class)).isZero();
    assertThat(
            sql.queryForObject(
                "SELECT revision FROM collection_control WHERE id = ?", Long.class, CONTROL))
        .isEqualTo(revision);
  }

  @Test
  @DisplayName("Admits the exact pending candidate without granting sporting-write permission")
  void isolatesCandidatePurpose() throws Exception {
    // Given
    sql.update(
        "UPDATE collection_source_binding SET locked = FALSE, launched = FALSE, validation_state = 'PENDING' WHERE id = ?",
        SOURCE);

    long acquired = ffvbAdmissionCount(GUARD_ACQUISITION, "success");
    long preparations = admissionCount("phase", TARGET_PREPARATION);

    // When
    Admission admitted = cycles.admit(new StartCycle(CYCLE, STARTUP, null, SOURCE, 0, null));

    // Then
    assertThat(ffvbAdmissionCount(GUARD_ACQUISITION, "success")).isEqualTo(acquired + 1);
    assertThat(admissionCount("phase", TARGET_PREPARATION)).isEqualTo(preparations);
    assertThat(admitted.cycle().mode()).isNull();
    getTargets(CYCLE).andExpect(status().isConflict());
    assertThat(admitted.cycle().candidate().candidateUrl())
        .isEqualTo("https://www.ffvb.org/source");
    assertThat(
            sql.queryForObject(
                "SELECT revision FROM collection_source_binding WHERE id = ?", Long.class, SOURCE))
        .isZero();
    assertThatThrownBy(
            () ->
                new TransactionTemplate(transactions)
                    .executeWithoutResult(
                        status ->
                            cycleAccess.requireTarget(
                                CYCLE, SOURCE, CollectionTargetKindEnum.DISCOVERY)))
        .isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName("Rejects simultaneous control and candidate purpose before admission")
  void rejectsAmbiguousPurpose() {
    // Given
    StartCycle command = new StartCycle(CYCLE, STARTUP, CONTROL, SOURCE, 0, null);

    // When / Then
    assertThatThrownBy(() -> cycles.admit(command)).isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName(
      "A replacement admits a later logical cycle without retaining old context as history")
  void replacesObsoleteCycle() throws Exception {
    // Given
    Admission first = cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    runtimes.register(1, REPLACEMENT);
    UUID next = UUID.fromString("00000000-0000-4000-8000-000000000155");

    // When
    Admission second = cycles.admit(new StartCycle(next, REPLACEMENT, CONTROL, null, 1, null));

    // Then
    assertThat(second.cycle().cycleOrder()).isGreaterThan(first.cycle().cycleOrder());
    getTargets(CYCLE).andExpect(status().isNotFound());
    assertThatThrownBy(() -> collectionWork.get(CYCLE))
        .isInstanceOf(CollectionNotFoundException.class);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM collection_cycle", Long.class))
        .isEqualTo(1);
  }

  @Test
  @DisplayName(
      "Freezes only current effective classification and pages the snapshot deterministically")
  void freezesEligibleClassification() {
    // Given
    UUID pool = classifiedPool();

    // When
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    sql.update(
        "UPDATE sporting_pool SET setting_division_id = NULL, setting_format = NULL, setting_gender = NULL WHERE id = ?",
        pool);

    // Then
    CollectionState.TargetPage first = collectionWork.targets(CYCLE, 0, 1);
    CollectionState.TargetPage second = collectionWork.targets(CYCLE, 1, 1);
    assertThat(first.hasNext()).isTrue();
    assertThat(first.items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.target().poolId()).isEqualTo(pool);
              assertThat(item.target().divisionId()).isEqualTo(DIVISION);
            });
    assertThat(second.items())
        .singleElement()
        .satisfies(item -> assertThat(item.target().scopeId()).isEqualTo(SOURCE));
    assertThat(second.hasNext()).isFalse();
  }

  /** Admits a primary with two scopes on one fast publication and a separate routine read. */
  private MixedFfvb admitMixedFfvbPrimary() {
    String fastUrl = "https://www.ffvb.org/synthetic/fast?calend=COMPLET";
    String routineUrl = "https://www.ffvb.org/synthetic/routine?calend=COMPLET";
    createSyntheticDivision();
    UUID fast = classifiedPool("FAST", fastUrl);
    UUID fastSibling = classifiedPool("SIBLING", fastUrl);
    UUID routine = classifiedPool("ROUTINE", routineUrl);
    UUID blockedCandidate = classifiedPool("BLOCKED", routineUrl.replace("COMPLET", "RECENT"));
    reliableStart(fast, NOW.minusSeconds(3600));
    reliableStart(fastSibling, NOW.minusSeconds(2400));
    reliableStart(blockedCandidate, NOW.minusSeconds(2400));
    previousVerifiedFfvbRead(blockedCandidate, CollectionStageEnum.CALENDAR);

    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    return new MixedFfvb(fast, fastSibling, routine, blockedCandidate, fastUrl);
  }

  private void recordDiscoveryAndFastPublication(MixedFfvb mixed, Instant observedAt) {
    recordObserved(CYCLE, SOURCE, CollectionStageEnum.DISCOVERY, 1, observedAt);
    recordObserved(CYCLE, mixed.fast(), CollectionStageEnum.CALENDAR, 2, observedAt);
    recordObserved(CYCLE, mixed.fastSibling(), CollectionStageEnum.CALENDAR, 2, observedAt);
  }

  private void reliableStart(UUID pool, Instant start) {
    UUID match =
        identities
            .identifyMatch(
                pool,
                "M1",
                new TeamCandidate(null, "Synthetic home", "99990", null),
                new TeamCandidate(null, "Synthetic away", "99991", null))
            .id();
    sql.update(
        "UPDATE sporting_match SET reliable_start = ? WHERE id = ?", Timestamp.from(start), match);
  }

  private List<CollectionState.Target> targets(UUID cycleId) {
    return collectionWork.targets(cycleId, 0, 50).items().stream()
        .map(CollectionState.ServedTarget::target)
        .toList();
  }

  private void recordObserved(
      UUID cycleId, UUID scope, CollectionStageEnum stage, long ordinal, Instant observedAt) {
    for (CollectionPhaseEnum phase : CollectionPhaseEnum.values()) {
      recordPhase(cycleId, scope, stage, phase, ordinal, observedAt);
    }
  }

  private void recordPhase(
      UUID cycleId,
      UUID scope,
      CollectionStageEnum stage,
      CollectionPhaseEnum phase,
      long ordinal,
      Instant observedAt) {
    recordPhase(cycleId, scope, stage, phase, ordinal, observedAt, CollectionOutcomeEnum.SUCCESS);
  }

  private void recordPhase(
      UUID cycleId,
      UUID scope,
      CollectionStageEnum stage,
      CollectionPhaseEnum phase,
      long ordinal,
      Instant observedAt,
      CollectionOutcomeEnum outcome) {
    results.record(
        cycleId,
        new RecordCollectionResult(
            scope, stage, phase, ordinal, observedAt, outcome, null, null, null, null));
  }

  private record MixedFfvb(
      UUID fast, UUID fastSibling, UUID routine, UUID blockedCandidate, String fastUrl) {}

  @Test
  @DisplayName("One FFVB read can serve both owners without changing the original page selection")
  void grantsWinningRolesOnly() {
    // Given
    MixedFfvb mixed = admitMixedFfvbPrimary();
    recordDiscoveryAndFastPublication(mixed, NOW.plusSeconds(1));
    List<CollectionState.Target> initial = targets(CYCLE);
    CollectionState.Target routine =
        initial.stream().filter(t -> t.scopeId().equals(mixed.routine())).findFirst().orElseThrow();
    CollectionState.Target additional =
        routine.toBuilder()
            .scopeId(mixed.blockedCandidate())
            .poolId(mixed.blockedCandidate())
            .build();
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));

    // When
    UUID read = UUID.randomUUID();
    List<Grant> group = grant(read, List.of(routine, additional));

    // Then
    assertThat(group).extracting(Grant::cycleId).containsExactly(CYCLE, FOLLOW_UP);
    assertThat(targets(CYCLE)).containsExactlyElementsOf(initial);
    assertThat(targets(FOLLOW_UP)).isEmpty();
    assertThat(activeFfvbCycles(STARTUP)).containsExactlyInAnyOrder(CYCLE, FOLLOW_UP);
    assertThatThrownBy(() -> grant(UUID.randomUUID(), List.of(routine)))
        .isInstanceOf(CollectionConflictException.class);
    new TransactionTemplate(transactions)
        .executeWithoutResult(status -> grants.started(read, clock.instant()));
    recordObserved(
        CYCLE,
        routine.scopeId(),
        CollectionStageEnum.CALENDAR,
        group.getFirst().readOrdinal(),
        NOW.plusSeconds(302));
    results.complete(CYCLE, NOW.plusSeconds(303));
    assertThat(lastWholePassSuccess()).isEqualTo(Timestamp.from(NOW.plusSeconds(303)));

    CollectionState.Target fast =
        initial.stream().filter(t -> t.scopeId().equals(mixed.fast())).findFirst().orElseThrow();
    UUID next = UUID.randomUUID();
    Grant winner = grant(next, List.of(fast)).getFirst();
    assertThat(winner.cycleId()).isEqualTo(FOLLOW_UP);
    assertThat(winner.readOrdinal()).isGreaterThan(group.getLast().readOrdinal());
    new TransactionTemplate(transactions).executeWithoutResult(status -> grants.release(next));
    Grant retry = grant(UUID.randomUUID(), List.of(fast)).getFirst();
    assertThat(retry.readOrdinal()).isGreaterThan(winner.readOrdinal());
    assertThat(activeFfvbCycles(STARTUP)).containsExactly(FOLLOW_UP);
    assertThat(targets(FOLLOW_UP)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("A newly due pool joins a primary read and each owner can finish first")
  void completesSharedDispatch(boolean primaryFirst) {
    // Given
    enableTestDispatch();
    MixedFfvb mixed = admitMixedFfvbPrimary();
    recordDiscoveryAndFastPublication(mixed, NOW.plusSeconds(1));
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    ReadFfvbDemand.Group group = ffvbDemand.evaluate(STARTUP).controls().getFirst();
    FfvbSelection primary = selectCalendar(STARTUP, group, calendarNeed(group, mixed.routine()));
    FfvbSelection.Role additional =
        new FfvbSelection.Role(mixed.blockedCandidate(), CollectionTargetKindEnum.CALENDAR, SOURCE);

    // When
    FfvbDispatch.Reservation page =
        dispatch.reserve(
            new FfvbSelection(
                STARTUP,
                FfvbPurposeEnum.PUBLICATION,
                CONTROL,
                primary.revision(),
                FOLLOW_UP,
                null,
                null,
                primary.url(),
                List.of(primary.roles().getFirst(), additional)));
    dispatch.report(
        new FfvbDispatch.Report(
            STARTUP, page.reservationId(), FfvbOutcomeEnum.VALID, clock.instant(), null, null));

    // Then
    assertThat(page.grants())
        .extracting(Grant::cycleId)
        .containsExactlyInAnyOrder(CYCLE, FOLLOW_UP);
    List<UUID> order = primaryFirst ? List.of(CYCLE, FOLLOW_UP) : List.of(FOLLOW_UP, CYCLE);
    for (UUID owner : order) {
      Grant grant =
          page.grants().stream().filter(g -> g.cycleId().equals(owner)).findFirst().orElseThrow();
      recordObserved(
          owner,
          grant.target().scopeId(),
          CollectionStageEnum.CALENDAR,
          grant.readOrdinal(),
          NOW.plusSeconds(301));
      results.complete(owner, NOW.plusSeconds(owner.equals(order.getFirst()) ? 302 : 303));
    }
    assertThat(activeFfvbCycles(STARTUP)).isEmpty();
    assertThat(lastWholePassSuccess())
        .isEqualTo(Timestamp.from(NOW.plusSeconds(primaryFirst ? 302 : 303)));
  }

  private enum DispatchChange {
    PAUSE,
    CLOSE,
    REPLACE
  }

  @ParameterizedTest
  @EnumSource(DispatchChange.class)
  @DisplayName("A control or runtime change after selection rolls back the provider reservation")
  void invalidatesDispatchProposal(DispatchChange change) {
    // Given
    enableTestDispatch();
    UUID pool = classifiedPool();
    UUID cycle = admitFfvbAt(0);
    recordObserved(cycle, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW);
    ReadFfvbDemand.Group group = ffvbDemand.evaluate(STARTUP).controls().getFirst();
    FfvbSelection proposal = selectCalendar(STARTUP, group, calendarNeed(group, pool));

    // When
    switch (change) {
      case PAUSE -> controlChanges.setActivity(collectionOperator(), CONTROL, false);
      case CLOSE -> closure.close(collectionOperator(), season, "2026/2027");
      case REPLACE -> runtimes.register(1, REPLACEMENT);
    }

    // Then
    assertThatThrownBy(() -> dispatch.reserve(proposal))
        .isInstanceOf(CollectionConflictException.class);
    UUID current = change == DispatchChange.REPLACE ? REPLACEMENT : STARTUP;
    assertThat(ffvbDemand.evaluate(current).access().reserved()).isFalse();
  }

  @Test
  @DisplayName("An unused optional role cannot become a primary obligation when due later")
  void releasesOptionalRoleOutsideInitialCoverage() {
    // Given
    UUID pool = classifiedPool();
    UUID cycle = admitFfvbAt(0);
    recordObserved(cycle, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW);
    CollectionState.Target calendar =
        targets(cycle).stream().filter(t -> t.scopeId().equals(pool)).findFirst().orElseThrow();
    sql.update("UPDATE sporting_pool SET standings_url = calendar_url WHERE id = ?", pool);
    CollectionState.Target optional =
        calendar.toBuilder().kind(CollectionTargetKindEnum.STANDINGS).build();
    UUID page = UUID.randomUUID();
    TransactionTemplate tx = new TransactionTemplate(transactions);
    List<Grant> granted =
        tx.execute(
            status ->
                grants.grant(
                    store.lockControl(CONTROL),
                    STARTUP,
                    FOLLOW_UP,
                    List.of(calendar, optional),
                    Set.of(optional),
                    page));

    // When
    tx.executeWithoutResult(status -> grants.started(page, NOW));
    recordObserved(
        cycle, pool, CollectionStageEnum.CALENDAR, granted.getFirst().readOrdinal(), NOW);

    // Then
    long revision = collectionWork.work(STARTUP).controls().getFirst().revision();
    assertThatThrownBy(
            () ->
                tx.execute(
                    status ->
                        grants.continueRead(page, UUID.randomUUID(), CONTROL, revision, STARTUP)))
        .isInstanceOf(CollectionConflictException.class);
    tx.executeWithoutResult(status -> grants.release(page, Set.of(pool)));
    assertThat(store.ffvbReservation(page)).isEmpty();
    assertThat(grant(UUID.randomUUID(), List.of(optional)).getFirst().cycleId())
        .isEqualTo(FOLLOW_UP);
  }

  @Test
  @DisplayName("An authorized CSV keeps its page order and exact starting time")
  void continuesFfvbReadAtOriginalOrder() {
    // Given
    UUID pool = classifiedPool();
    UUID cycle = admitFfvbAt(0);
    recordObserved(cycle, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW);
    CollectionState.Target calendar =
        targets(cycle).stream().filter(t -> t.scopeId().equals(pool)).findFirst().orElseThrow();
    UUID page = UUID.randomUUID();
    UUID export = UUID.randomUUID();
    Grant granted = grant(page, List.of(calendar)).getFirst();
    Instant sent = NOW.plusSeconds(5);
    TransactionTemplate tx = new TransactionTemplate(transactions);
    tx.executeWithoutResult(status -> grants.started(page, sent));
    long revision = collectionWork.work(STARTUP).controls().getFirst().revision();

    assertThatThrownBy(() -> results.complete(cycle, sent))
        .isInstanceOf(CollectionConflictException.class);
    // When
    List<Grant> continued =
        tx.execute(status -> grants.continueRead(page, export, CONTROL, revision, STARTUP));

    // Then
    assertThat(continued)
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.cycleId()).isEqualTo(cycle);
              assertThat(item.readOrdinal()).isEqualTo(granted.readOrdinal());
              assertThat(item.target().url()).isEqualTo(calendar.url());
            });
    tx.executeWithoutResult(status -> grants.started(export, sent.plusSeconds(42)));
    assertThatThrownBy(
            () ->
                tx.execute(
                    status ->
                        grants.continueRead(page, UUID.randomUUID(), CONTROL, revision, STARTUP)))
        .isInstanceOf(CollectionConflictException.class);
    recordObserved(
        cycle, pool, CollectionStageEnum.CALENDAR, granted.readOrdinal(), sent.plusSeconds(50));
    assertThat(store.attempts(CONTROL, List.of(pool)))
        .singleElement()
        .satisfies(
            attempt -> {
              assertThat(attempt.lastAttemptAt()).isEqualTo(sent.plusSeconds(50));
              assertThat(attempt.lastVerifiedStart()).isEqualTo(sent);
            });
    assertThat(store.ffvbReservation(export)).isEmpty();
  }

  @Test
  @DisplayName("A logo result cannot release the calendar used to identify its team")
  void keepsCalendarGrantForTeamLogo() {
    // Given
    UUID pool = classifiedPool();
    reliableStart(pool, NOW);
    UUID team =
        sql.queryForObject(
            "SELECT home_team_id FROM sporting_match WHERE pool_id = ?", UUID.class, pool);
    UUID cycle = admitFfvbAt(0);
    recordObserved(cycle, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW);
    CollectionState.Target calendar =
        targets(cycle).stream().filter(t -> t.scopeId().equals(pool)).findFirst().orElseThrow();
    UUID page = UUID.randomUUID();
    Grant granted = grant(page, List.of(calendar)).getFirst();
    new TransactionTemplate(transactions).executeWithoutResult(status -> grants.started(page, NOW));

    // When
    recordObserved(
        cycle, team, CollectionStageEnum.LOGO, granted.readOrdinal(), NOW.plusSeconds(1));

    // Then
    assertThat(store.ffvbReservation(page)).hasSize(1);
  }

  @Test
  @DisplayName("A changed calendar can never inherit a pending export")
  void refusesRequalifiedFfvbContinuation() {
    // Given
    UUID pool = classifiedPool();
    UUID cycle = admitFfvbAt(0);
    recordObserved(cycle, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW);
    CollectionState.Target calendar =
        targets(cycle).stream().filter(t -> t.scopeId().equals(pool)).findFirst().orElseThrow();
    UUID page = UUID.randomUUID();
    grant(page, List.of(calendar));
    TransactionTemplate tx = new TransactionTemplate(transactions);
    tx.executeWithoutResult(status -> grants.started(page, NOW));
    long revision = collectionWork.work(STARTUP).controls().getFirst().revision();

    // When
    sql.update(
        "UPDATE sporting_pool SET calendar_url = calendar_url || '&changed=1' WHERE id = ?", pool);

    // Then
    assertThatThrownBy(
            () ->
                tx.execute(
                    status ->
                        grants.continueRead(page, UUID.randomUUID(), CONTROL, revision, STARTUP)))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(store.ffvbReservation(page)).hasSize(1);
  }

  @Test
  @DisplayName("A previously frozen FFVB follow-up cannot claim progressive dispatch rights")
  void refusesFrozenFollowUpForNewGrant() {
    MixedFfvb mixed = admitMixedFfvbPrimary();
    recordDiscoveryAndFastPublication(mixed, NOW.plusSeconds(1));
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    admitFfvb(FOLLOW_UP);
    List<CollectionState.Target> frozen = targets(FOLLOW_UP);

    assertThatThrownBy(() -> grant(UUID.randomUUID(), frozen))
        .isInstanceOf(CollectionConflictException.class);
  }

  private List<Grant> grant(UUID reservationId, List<CollectionState.Target> roles) {
    return new TransactionTemplate(transactions)
        .execute(
            status ->
                grants.grant(
                    store.lockControl(CONTROL),
                    STARTUP,
                    FOLLOW_UP,
                    roles,
                    Set.of(),
                    reservationId));
  }

  @Test
  @DisplayName("Rechecks a finished fast publication while the ordinary publication drains")
  void rechecksFastFfvbDuringRoutineWork() {
    // Given
    MixedFfvb mixed = admitMixedFfvbPrimary();
    recordDiscoveryAndFastPublication(mixed, NOW.plusSeconds(1));
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));

    assertThat(targets(CYCLE))
        .extracting(CollectionState.Target::scopeId)
        .containsExactlyInAnyOrder(SOURCE, mixed.fast(), mixed.fastSibling(), mixed.routine());
    assertThat(activeFfvbCycles(STARTUP)).containsExactly(CYCLE);
    reliableStart(mixed.routine(), NOW.minusSeconds(2400));
    sql.update(
        "UPDATE sporting_pool SET calendar_url = ? WHERE id = ?",
        "https://www.ffvb.org/synthetic/moved?calend=COMPLET",
        mixed.routine());

    // When
    Admission followUp = admitFfvb(FOLLOW_UP);

    // Then
    assertThat(followUp.created()).isTrue();
    assertThat(activeFfvbCycles(STARTUP)).containsExactlyInAnyOrder(CYCLE, FOLLOW_UP);
    assertThat(targets(FOLLOW_UP))
        .extracting(CollectionState.Target::scopeId)
        .containsExactlyInAnyOrder(mixed.fast(), mixed.fastSibling());
    assertThat(targets(FOLLOW_UP))
        .allSatisfy(
            target -> {
              assertThat(target.kind()).isEqualTo(CollectionTargetKindEnum.CALENDAR);
              assertThat(target.url()).isEqualTo(mixed.fastUrl());
              assertThat(target.fastWindowEndsAt()).isNotNull();
            });
    assertThatThrownBy(
            () ->
                recordObserved(
                    FOLLOW_UP,
                    mixed.routine(),
                    CollectionStageEnum.CALENDAR,
                    1,
                    NOW.plusSeconds(301)))
        .isInstanceOf(CollectionConflictException.class);

    Instant thirdTick = NOW.plusSeconds(600);
    Mockito.when(clock.instant()).thenReturn(thirdTick);
    assertThatThrownBy(() -> admitFfvb(COMPETITOR)).isInstanceOf(CollectionConflictException.class);
    recordObserved(FOLLOW_UP, mixed.fast(), CollectionStageEnum.CALENDAR, 1, NOW.plusSeconds(301));
    recordObserved(
        FOLLOW_UP, mixed.fastSibling(), CollectionStageEnum.CALENDAR, 1, NOW.plusSeconds(301));
    results.complete(FOLLOW_UP, thirdTick);
    assertThat(activeFfvbCycles(STARTUP)).containsExactly(CYCLE);
    assertThat(lastWholePassSuccess()).isNull();

    UUID nextFastCycle = new UUID(0, 181);
    assertThat(admitFfvb(nextFastCycle).created()).isTrue();
    assertThat(targets(nextFastCycle))
        .extracting(CollectionState.Target::scopeId)
        .containsExactlyInAnyOrder(mixed.fast(), mixed.fastSibling());
    results.complete(nextFastCycle, thirdTick.plusSeconds(1));
    recordObserved(
        CYCLE, mixed.routine(), CollectionStageEnum.CALENDAR, 3, thirdTick.plusSeconds(2));
    results.complete(CYCLE, thirdTick.plusSeconds(3));
    assertThat(activeFfvbCycles(STARTUP)).isEmpty();
    assertThat(lastWholePassSuccess()).isEqualTo(Timestamp.from(thirdTick.plusSeconds(3)));
  }

  @ParameterizedTest(name = "primary {0}, follow-up {1}, interrupted {2}")
  @CsvSource({"SUCCESS,FAILED,false", "PARTIAL,SUCCESS,false", "SUCCESS,SUCCESS,true"})
  @DisplayName(
      "Current follow-up evidence and the primary's whole-control success stay independent")
  void keepsPrimaryCompletionEvidence(
      CollectionOutcomeEnum primaryOutcome,
      CollectionOutcomeEnum followUpOutcome,
      boolean interrupted)
      throws Exception {
    // Given
    Instant previousSuccess = NOW.minusSeconds(1);
    sql.update(
        "UPDATE collection_control SET last_success_at = ? WHERE id = ?",
        Timestamp.from(previousSuccess),
        CONTROL);
    MixedFfvb mixed = admitMixedFfvbPrimary();
    recordDiscoveryAndFastPublication(mixed, NOW.plusSeconds(1));
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    Instant primaryObserved = NOW.plusSeconds(2);
    recordPhase(
        CYCLE,
        mixed.fast(),
        CollectionStageEnum.CALENDAR,
        CollectionPhaseEnum.INTEGRATION,
        3,
        primaryObserved,
        primaryOutcome);

    // When
    Admission admitted = admitFfvb(FOLLOW_UP);
    Instant followUpObserved = NOW.plusSeconds(301);
    recordPhase(
        FOLLOW_UP,
        mixed.fast(),
        CollectionStageEnum.CALENDAR,
        CollectionPhaseEnum.ACQUISITION,
        1,
        followUpObserved,
        followUpOutcome);
    if (followUpOutcome == CollectionOutcomeEnum.SUCCESS) {
      recordPhase(
          FOLLOW_UP,
          mixed.fast(),
          CollectionStageEnum.CALENDAR,
          CollectionPhaseEnum.INTEGRATION,
          1,
          followUpObserved);
    }
    recordObserved(
        FOLLOW_UP, mixed.fastSibling(), CollectionStageEnum.CALENDAR, 1, followUpObserved);
    results.complete(FOLLOW_UP, followUpObserved.plusSeconds(1));
    UUID operator = collectionOperator();
    RequestPostProcessor mobile =
        jwt()
            .jwt(
                token ->
                    token
                        .issuer("https://identity.example.invalid/")
                        .subject("ffvb-operator")
                        .claim("azp", "mobile-test"));
    mvc.perform(get("/administration/collection-controls/{id}", CONTROL).with(mobile))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.cycle.id").value(CYCLE.toString()))
        .andExpect(jsonPath("$.lastSuccessAt").value(previousSuccess.toString()));
    String acquisition =
        "$.items[?(@.scopeId == '%s' && @.phase == 'acquisition')]".formatted(mixed.fast());
    mvc.perform(get("/administration/collection-controls/{id}/results", CONTROL).with(mobile))
        .andExpect(status().isOk())
        .andExpect(jsonPath(acquisition + ".outcome").value(followUpOutcome.getValue()))
        .andExpect(jsonPath(acquisition + ".observedAt").value(followUpObserved.toString()));

    recordObserved(CYCLE, mixed.routine(), CollectionStageEnum.CALENDAR, 4, followUpObserved);
    Instant primaryEndedAt = followUpObserved.plusSeconds(2);
    if (interrupted) {
      interruption.interrupt(
          CYCLE, STARTUP, primaryEndedAt, CollectionInterruptionReasonEnum.EXECUTION_FAILED);
    } else {
      assertThat(results.complete(CYCLE, primaryEndedAt).completedAt()).isEqualTo(primaryEndedAt);
      // A lost completion response can be acknowledged again for the same cycle.
      assertThat(results.complete(CYCLE, primaryEndedAt).completedAt()).isEqualTo(primaryEndedAt);
    }

    // Then
    assertThat(configuration.control(operator, CONTROL).control().lastSuccessAt())
        .isEqualTo(
            !interrupted && primaryOutcome == CollectionOutcomeEnum.SUCCESS
                ? primaryEndedAt
                : previousSuccess);
    assertThat(
            store.result(
                CONTROL,
                mixed.fast(),
                CollectionStageEnum.CALENDAR,
                CollectionPhaseEnum.ACQUISITION))
        .hasValueSatisfying(
            current -> {
              assertThat(current.outcome()).isEqualTo(followUpOutcome);
              assertThat(current.observedAt()).isEqualTo(followUpObserved);
              assertThat(current.cycleOrder()).isEqualTo(admitted.cycle().cycleOrder());
              assertThat(current.lastSuccessAt())
                  .isEqualTo(
                      followUpOutcome == CollectionOutcomeEnum.SUCCESS
                          ? followUpObserved
                          : NOW.plusSeconds(1));
            });
  }

  @ParameterizedTest(name = "latest primary {0}, other {1}")
  @CsvSource({"SUCCESS,PARTIAL", "PARTIAL,SUCCESS"})
  @DisplayName(
      "An older passage can finish with late evidence without replacing the current result")
  void keepsLatePrimaryCompletionEvidence(
      CollectionOutcomeEnum latestPrimaryOutcome, CollectionOutcomeEnum otherOutcome)
      throws Exception {
    // Given
    MixedFfvb mixed = admitMixedFfvbPrimary();
    Instant primaryObserved = NOW.plusSeconds(1);
    CollectionStageEnum calendar = CollectionStageEnum.CALENDAR;
    CollectionPhaseEnum acquisition = CollectionPhaseEnum.ACQUISITION;
    recordObserved(CYCLE, SOURCE, CollectionStageEnum.DISCOVERY, 1, primaryObserved);
    // An ambiguous acquisition-evidence response does not prevent integration.
    recordPhase(CYCLE, mixed.fast(), calendar, CollectionPhaseEnum.INTEGRATION, 3, primaryObserved);
    recordObserved(CYCLE, mixed.fastSibling(), calendar, 2, primaryObserved);

    // When
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    assertThat(admitFfvb(FOLLOW_UP).created()).isTrue();
    assertThat(targets(FOLLOW_UP))
        .extracting(CollectionState.Target::scopeId)
        .containsExactlyInAnyOrder(mixed.fast(), mixed.fastSibling());
    Instant followUpObserved = NOW.plusSeconds(301);
    recordObserved(FOLLOW_UP, mixed.fast(), calendar, 1, followUpObserved);
    recordObserved(FOLLOW_UP, mixed.fastSibling(), calendar, 1, followUpObserved);
    results.complete(FOLLOW_UP, followUpObserved.plusSeconds(1));
    assertThat(lastWholePassSuccess()).isNull();
    Optional<CollectionResult> current = store.result(CONTROL, mixed.fast(), calendar, acquisition);
    assertThat(current).isPresent();

    postPrimaryAcquisition(mixed.fast(), 2, primaryObserved, otherOutcome)
        .andExpect(status().isOk());
    postPrimaryAcquisition(mixed.fast(), 3, primaryObserved, latestPrimaryOutcome)
        .andExpect(status().isOk());
    postPrimaryAcquisition(mixed.fast(), 2, primaryObserved, otherOutcome)
        .andExpect(status().isOk());
    postPrimaryAcquisition(mixed.fast(), 3, primaryObserved, otherOutcome)
        .andExpect(status().isOk());
    assertThatThrownBy(
            () ->
                results.record(
                    CYCLE,
                    new RecordCollectionResult(
                        mixed.fast(),
                        calendar,
                        acquisition,
                        4,
                        primaryObserved,
                        otherOutcome,
                        null,
                        null,
                        null,
                        null,
                        primaryObserved)))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(store.result(CONTROL, mixed.fast(), calendar, acquisition)).isEqualTo(current);

    recordObserved(CYCLE, mixed.routine(), calendar, 4, followUpObserved);
    Instant primaryEndedAt = followUpObserved.plusSeconds(2);
    results.complete(CYCLE, primaryEndedAt);

    // Then
    postPrimaryAcquisition(mixed.fast(), 4, primaryObserved, otherOutcome)
        .andExpect(status().isConflict());
    assertThat(results.complete(CYCLE, primaryEndedAt).completedAt()).isEqualTo(primaryEndedAt);
    assertThat(lastWholePassSuccess())
        .isEqualTo(
            latestPrimaryOutcome == CollectionOutcomeEnum.SUCCESS
                ? Timestamp.from(primaryEndedAt)
                : null);
    assertThat(store.result(CONTROL, mixed.fast(), calendar, acquisition)).isEqualTo(current);
  }

  @Test
  @DisplayName(
      "A blocked result submission preserves the JDBC failure and can succeed after release")
  void recoversFromBlockedResultSubmission() throws Exception {
    // Given
    MixedFfvb mixed = admitMixedFfvbPrimary();
    recordDiscoveryAndFastPublication(mixed, NOW.plusSeconds(1));
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    UUID pool = mixed.routine();
    Instant observedAt = NOW.plusSeconds(301);
    try (Connection blocker = sql.getDataSource().getConnection();
        PreparedStatement lock =
            blocker.prepareStatement("SELECT id FROM collection_control WHERE id = ? FOR UPDATE")) {
      blocker.setAutoCommit(false);
      lock.setObject(1, CONTROL);
      lock.execute();

      // When / Then
      postPrimaryAcquisition(pool, 3, observedAt, CollectionOutcomeEnum.SUCCESS)
          .andExpect(status().isServiceUnavailable())
          .andExpect(jsonPath("$.type").value("urn:blockout:problem:unavailable"))
          .andExpect(
              result ->
                  assertThat(result.getResolvedException())
                      .isInstanceOf(DataAccessResourceFailureException.class)
                      .hasRootCauseInstanceOf(SocketTimeoutException.class));
      blocker.rollback();
    }

    CollectionStageEnum calendar = CollectionStageEnum.CALENDAR;
    CollectionPhaseEnum acquisition = CollectionPhaseEnum.ACQUISITION;
    assertThat(store.result(CONTROL, pool, calendar, acquisition)).isEmpty();
    postPrimaryAcquisition(pool, 3, observedAt, CollectionOutcomeEnum.SUCCESS)
        .andExpect(status().isOk());
    assertThat(store.result(CONTROL, pool, calendar, acquisition))
        .hasValueSatisfying(saved -> assertThat(saved.readOrdinal()).isEqualTo(3));
  }

  private ResultActions postPrimaryAcquisition(
      UUID scopeId, long ordinal, Instant observedAt, CollectionOutcomeEnum outcome)
      throws Exception {
    return postResult(
        CYCLE,
        """
                {"scopeId":"%s","stage":"calendar","phase":"acquisition","readOrdinal":%d,
                 "observedAt":"%s","outcome":"%s"}
                """
            .formatted(scopeId, ordinal, observedAt, outcome.getValue()));
  }

  private ResultActions postResult(UUID cycle, String body) throws Exception {
    return mvc.perform(
        post("/ingestion/collection-cycles/{id}/results", cycle)
            .with(
                jwt()
                    .jwt(token -> token.claim("azp", "collector-test"))
                    .authorities(new SimpleGrantedAuthority("SCOPE_sporting:ingest")))
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  @Test
  @DisplayName("A fast follow-up waits for discovery and every prior scope of the publication")
  void waitsForIntegratedDiscoveryAndPublication() {
    // Given
    MixedFfvb mixed = admitMixedFfvbPrimary();

    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    recordPriorityPhase(
        mixed.fast(), CollectionStageEnum.CALENDAR, CollectionPhaseEnum.ACQUISITION);
    recordPriorityPhase(
        mixed.fastSibling(), CollectionStageEnum.CALENDAR, CollectionPhaseEnum.ACQUISITION);
    long acquired = ffvbAdmissionCount(GUARD_ACQUISITION, "success");
    long failed = ffvbAdmissionCount(TARGET_PREPARATION, "failed");
    long failedSelections = ffvbAdmissionCount(TARGET_SELECTION, "failed");
    long failedCompletions = ffvbAdmissionCount(TRANSACTION_COMPLETION, "failed");

    // When / Then
    assertThatThrownBy(() -> admitFfvb(FOLLOW_UP)).isInstanceOf(CollectionConflictException.class);
    assertThat(ffvbAdmissionCount(GUARD_ACQUISITION, "success")).isEqualTo(acquired + 1);
    assertThat(ffvbAdmissionCount(TARGET_PREPARATION, "failed")).isEqualTo(failed + 1);
    assertThat(ffvbAdmissionCount(TARGET_SELECTION, "failed")).isEqualTo(failedSelections + 1);
    assertThat(ffvbAdmissionCount(TRANSACTION_COMPLETION, "failed"))
        .isEqualTo(failedCompletions + 1);
    recordPriorityPhase(SOURCE, CollectionStageEnum.DISCOVERY, CollectionPhaseEnum.ACQUISITION);
    assertThatThrownBy(() -> admitFfvb(FOLLOW_UP)).isInstanceOf(CollectionConflictException.class);
    recordPriorityPhase(SOURCE, CollectionStageEnum.DISCOVERY, CollectionPhaseEnum.INTEGRATION);

    assertThatThrownBy(() -> admitFfvb(FOLLOW_UP)).isInstanceOf(CollectionConflictException.class);
    recordPriorityPhase(
        mixed.fast(), CollectionStageEnum.CALENDAR, CollectionPhaseEnum.INTEGRATION);
    assertThatThrownBy(() -> admitFfvb(FOLLOW_UP)).isInstanceOf(CollectionConflictException.class);
    recordPriorityPhase(
        mixed.fastSibling(), CollectionStageEnum.CALENDAR, CollectionPhaseEnum.INTEGRATION);

    acquired = ffvbAdmissionCount(GUARD_ACQUISITION, "success");
    long prepared = ffvbAdmissionCount(TARGET_PREPARATION, "success");
    long selected = ffvbAdmissionCount(TARGET_SELECTION, "success");
    long completed = ffvbAdmissionCount(TRANSACTION_COMPLETION, "success");
    assertThat(admitFfvb(FOLLOW_UP).created()).isTrue();
    assertThat(ffvbAdmissionCount(GUARD_ACQUISITION, "success")).isEqualTo(acquired + 1);
    assertThat(ffvbAdmissionCount(TARGET_PREPARATION, "success")).isEqualTo(prepared + 1);
    assertThat(ffvbAdmissionCount(TARGET_SELECTION, "success")).isEqualTo(selected + 1);
    assertThat(ffvbAdmissionCount(TRANSACTION_COMPLETION, "success")).isEqualTo(completed + 1);
    assertThat(targets(FOLLOW_UP))
        .extracting(CollectionState.Target::scopeId)
        .containsExactlyInAnyOrder(mixed.fast(), mixed.fastSibling());
  }

  @Test
  @DisplayName("Competition admission shares a pool page across organizers and keeps each binding")
  void sharesPoolPageAcrossOrganizers() {
    // Given
    UUID first = classifiedPool();
    UUID other = classifiedPool("OTHER", "P1", "https://www.ffvb.org/other/pool");
    UUID oneSource = new UUID(0, 181);
    UUID bothSources = new UUID(0, 182);
    // Compare two replacements so each admission also discards a previous cycle.
    admitFfvb(CYCLE);
    results.complete(CYCLE, NOW);
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean enabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long before = statistics.getPrepareStatementCount();
      admitFfvb(oneSource);
      long statements = statistics.getPrepareStatementCount() - before;

      UUID otherSource = addOtherFfvbSource();
      assertThat(targets(oneSource))
          .extracting(CollectionState.Target::scopeId)
          .containsExactlyInAnyOrder(SOURCE, first);
      results.complete(oneSource, NOW);
      Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));

      // When
      before = statistics.getPrepareStatementCount();
      admitFfvb(bothSources);

      // Then
      assertThat(statistics.getPrepareStatementCount() - before).isEqualTo(statements);
      assertThat(targets(bothSources))
          .extracting(CollectionState.Target::scopeId, CollectionState.Target::sourceBindingId)
          .containsExactlyInAnyOrder(
              tuple(SOURCE, SOURCE), tuple(otherSource, otherSource),
              tuple(first, SOURCE), tuple(other, otherSource));
    } finally {
      statistics.setStatisticsEnabled(enabled);
    }
  }

  private UUID addOtherFfvbSource() {
    UUID otherSource = UUID.fromString("00000000-0000-4000-8000-000000000159");
    sql.update(
        """
        INSERT INTO collection_source_binding(id,season_id,provider,organizer_reference,candidate_url,accepted_url,revision,validation_state,locked,launched)
        VALUES (?,?,'FFVB','OTHER','https://www.ffvb.org/other','https://www.ffvb.org/other',0,'QUALIFIED',TRUE,TRUE)
        """,
        otherSource,
        season);
    return otherSource;
  }

  @Test
  @DisplayName("The primary can record a waiting result when follow-up admission commits")
  void serializesResultWithFollowUp() throws Exception {
    // Given
    MixedFfvb mixed = admitMixedFfvbPrimary();
    recordDiscoveryAndFastPublication(mixed, NOW.plusSeconds(1));
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    Runnable submitResult =
        () -> {
          assertThat(
                  sql.queryForObject(
                      "SELECT COUNT(*) FROM collection_target WHERE cycle_id = ?",
                      Long.class,
                      FOLLOW_UP))
              .isZero();
          recordObserved(
              CYCLE, mixed.routine(), CollectionStageEnum.CALENDAR, 3, NOW.plusSeconds(301));
        };

    // When
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      Future<?> result =
          new TransactionTemplate(transactions)
              .execute(
                  status -> {
                    assertThat(admitFfvb(FOLLOW_UP).created()).isTrue();
                    return submitBlockedTransaction(worker, submitResult);
                  });
      result.get(10, TimeUnit.SECONDS);
    }

    // Then
    for (CollectionPhaseEnum phase : CollectionPhaseEnum.values()) {
      assertThat(store.result(CONTROL, mixed.routine(), CollectionStageEnum.CALENDAR, phase))
          .hasValueSatisfying(saved -> assertThat(saved.readOrdinal()).isEqualTo(3));
    }
    assertThat(targets(FOLLOW_UP))
        .extracting(CollectionState.Target::scopeId)
        .containsExactlyInAnyOrder(mixed.fast(), mixed.fastSibling());
    assertThat(results.complete(CYCLE, NOW.plusSeconds(302)).state())
        .isEqualTo(CollectionCycleStateEnum.COMPLETED);
  }

  @Test
  @DisplayName("An open catalogue blocks its binding while an independent publication progresses")
  void admitsIndependentFfvbPublicationDuringDiscovery() throws Exception {
    // Given
    UUID otherSource = addOtherFfvbSource();
    createSyntheticDivision();
    String sharedUrl = "https://www.ffvb.org/synthetic/shared?calend=COMPLET";
    String alternateSharedUrl = sharedUrl.replace("COMPLET", "RECENT");
    String independentUrl = "https://www.ffvb.org/synthetic/independent?calend=COMPLET";
    String reclassifiedUrl = "https://www.ffvb.org/synthetic/reclassified?calend=COMPLET";
    UUID ordinary = classifiedPool("ROUTINE", sharedUrl);
    sql.update(
        "UPDATE sporting_pool SET calendar_url = NULL, standings_url = ? WHERE id = ?",
        sharedUrl.replace("?calend=COMPLET", ""),
        ordinary);
    UUID sameBinding = classifiedPool("SAME", "https://www.ffvb.org/synthetic/same");
    UUID independent = classifiedPool("OTHER", "FAST", independentUrl);
    UUID shared = classifiedPool("OTHER", "SHARED", alternateSharedUrl);
    UUID removed = classifiedPool("OTHER", "REMOVED", "https://www.ffvb.org/synthetic/removed");
    UUID reclassified = classifiedPool("OTHER", "RECLASSIFIED", reclassifiedUrl);
    for (UUID pool : List.of(sameBinding, independent, shared, removed, reclassified)) {
      reliableStart(pool, NOW.minusSeconds(2400));
      previousVerifiedFfvbRead(pool, CollectionStageEnum.CALENDAR);
    }

    assertThat(admitFfvb(CYCLE).created()).isTrue();
    assertThat(targets(CYCLE))
        .extracting(CollectionState.Target::scopeId, CollectionState.Target::kind)
        .containsExactlyInAnyOrder(
            tuple(SOURCE, CollectionTargetKindEnum.DISCOVERY),
            tuple(otherSource, CollectionTargetKindEnum.DISCOVERY),
            tuple(ordinary, CollectionTargetKindEnum.STANDINGS));
    getTargets(CYCLE)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.kind == 'standings')].url").value(sharedUrl));
    Instant observedAt = NOW.plusSeconds(1);
    assertThat(
            ingestion
                .catalog(
                    otherSource,
                    new CatalogObservation(
                        new MatchObservation.Context(CYCLE, 1, observedAt, null),
                        true,
                        List.of(
                            catalogPool("FAST", independentUrl),
                            catalogPool("SHARED", alternateSharedUrl),
                            catalogPool("RECLASSIFIED", reclassifiedUrl))))
                .absenceReconciled())
        .isTrue();
    recordObserved(CYCLE, otherSource, CollectionStageEnum.DISCOVERY, 1, observedAt);
    UUID operator = operatorWithPermission(Permission.MANAGE_SPORTING_CLASSIFICATION);
    assertThat(classifications.setPool(operator, reclassified, null).effective()).isNull();

    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    ReadSportingAcquisition reads = AopTestUtils.getUltimateTargetObject(acquisitionReads);
    Mockito.clearInvocations(reads);

    // When
    assertThat(admitFfvb(FOLLOW_UP).created()).isTrue();

    // Then
    Mockito.verify(reads, Mockito.never())
        .acquisitionPools(
            Mockito.any(),
            Mockito.any(),
            Mockito.argThat(organizers -> organizers.contains("ABCCS")),
            Mockito.anyBoolean(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.anySet());
    assertThat(activeFfvbCycles(STARTUP)).containsExactlyInAnyOrder(CYCLE, FOLLOW_UP);
    assertThat(targets(FOLLOW_UP))
        .extracting(CollectionState.Target::scopeId, CollectionState.Target::kind)
        .containsExactly(tuple(independent, CollectionTargetKindEnum.CALENDAR));

    recordObserved(CYCLE, SOURCE, CollectionStageEnum.DISCOVERY, 2, NOW.plusSeconds(301));
    recordObserved(CYCLE, ordinary, CollectionStageEnum.STANDINGS, 3, NOW.plusSeconds(302));
    assertThat(results.complete(CYCLE, NOW.plusSeconds(303)).state())
        .isEqualTo(CollectionCycleStateEnum.COMPLETED);
    assertThat(activeFfvbCycles(STARTUP)).containsExactly(FOLLOW_UP);
  }

  @Test
  @DisplayName("An ordinary FFVB publication becomes due while another publication remains owned")
  void admitsNewlyDueOrdinaryFfvbPublication() throws Exception {
    // Given
    createSyntheticDivision();
    // Prior start evidence alone does not establish that the current calendar is verified empty.
    String heldUrl = "https://www.ffvb.org/synthetic/held-a?calend=COMPLET";
    String laterUrl = "https://www.ffvb.org/synthetic/late-pool?calend=COMPLET";
    UUID held = classifiedPool("HELD", heldUrl.replace("COMPLET", "RECENT"));
    UUID blocked = classifiedPool("BLOCKED", heldUrl);
    UUID firstGroup = classifiedPool("LATE_A", laterUrl);
    UUID secondGroup = classifiedPool("LATE_B", laterUrl);
    sql.update(
        """
        UPDATE sporting_pool SET tour_reference='02', group_reference=reference WHERE id IN (?, ?)
        """,
        firstGroup,
        secondGroup);
    for (UUID pool : List.of(blocked, firstGroup, secondGroup)) {
      previousVerifiedFfvbRead(
          pool, CollectionStageEnum.CALENDAR, NOW.minus(Duration.ofMinutes(55)));
    }

    assertThat(cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null)).created())
        .isTrue();
    recordObserved(CYCLE, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW.plusSeconds(1));
    List<CollectionState.Target> primary = targets(CYCLE);
    assertThat(primary)
        .extracting(CollectionState.Target::scopeId, CollectionState.Target::kind)
        .containsExactlyInAnyOrder(
            tuple(SOURCE, CollectionTargetKindEnum.DISCOVERY),
            tuple(held, CollectionTargetKindEnum.CALENDAR));
    getTargets(CYCLE)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.kind == 'calendar')].url").value(heldUrl));

    // When
    Instant nextTick = NOW.plus(Duration.ofMinutes(5));
    Mockito.when(clock.instant()).thenReturn(nextTick);
    StartCycle request = followUpRequest();
    Admission admitted = cycles.admit(request);

    // Then
    assertThat(admitted.created()).isTrue();
    assertExclusiveFollowUp(request.revision());
    assertThat(targets(CYCLE)).containsExactlyElementsOf(primary);
    assertThat(targets(FOLLOW_UP))
        .allSatisfy(
            target -> {
              assertThat(target.kind()).isEqualTo(CollectionTargetKindEnum.CALENDAR);
              assertThat(target.url()).isEqualTo(laterUrl);
              assertThat(target.fastWindowEndsAt()).isNull();
              assertThat(target.lastAttemptAt()).isEqualTo(NOW.minus(Duration.ofMinutes(55)));
            })
        .extracting(CollectionState.Target::scopeId, CollectionState.Target::groupReference)
        .containsExactlyInAnyOrder(tuple(firstGroup, "LATE_A"), tuple(secondGroup, "LATE_B"));
    completeBothPassagesAndCheckPrimarySuccess(held, nextTick, firstGroup, secondGroup);
  }

  @Test
  @DisplayName("An LNV phase that becomes due can run beside the still-owned independent phase")
  void admitsNewlyDueLnvPhase() {
    // Given
    prepareLnvSource();
    UUID held = qualifiedLnvPool("A");
    UUID later = qualifiedLnvPool("B");
    UUID blocked = qualifiedLnvPool("C");
    String sharedTable = "https://lnv.example.invalid/CompetitionStandings.aspx?ID=901";
    String laterUrl = "https://lnv.example.invalid/CompetitionMatches.aspx?ID=901&PID=8";
    String laterTable = "https://lnv.example.invalid/CompetitionStandings.aspx?ID=901&PID=8";
    sql.update(
        "UPDATE sporting_pool SET calendar_url=?, standings_url=? WHERE id=?",
        "https://lnv.example.invalid/CompetitionMatches.aspx?ID=901&PID=7",
        sharedTable,
        held);
    sql.update(
        "UPDATE sporting_pool SET reference='8', calendar_url=?, standings_url=? WHERE id=?",
        laterUrl,
        laterTable,
        later);
    sql.update(
        "UPDATE sporting_pool SET reference='9', calendar_url=?, standings_url=? WHERE id=?",
        "https://lnv.example.invalid/CompetitionMatches.aspx?ID=901&PID=9",
        sharedTable,
        blocked);
    sql.update(
        "UPDATE sporting_match SET reliable_start=? WHERE id IN (?, ?)",
        Timestamp.from(NOW.plus(Duration.ofHours(1))),
        lnvMatch(later),
        lnvMatch(blocked));
    previousAttempt(held, CollectionStageEnum.STANDINGS);
    for (UUID pool : List.of(later, blocked)) {
      previousAttempt(pool, CollectionStageEnum.CALENDAR);
      previousAttempt(pool, CollectionStageEnum.STANDINGS);
    }

    assertThat(cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null)).created())
        .isTrue();
    recordObserved(CYCLE, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW.plusSeconds(1));
    List<CollectionState.Target> primary = targets(CYCLE);
    assertThat(primary)
        .extracting(CollectionState.Target::scopeId, CollectionState.Target::kind)
        .containsExactlyInAnyOrder(
            tuple(SOURCE, CollectionTargetKindEnum.DISCOVERY),
            tuple(held, CollectionTargetKindEnum.CALENDAR));
    assertThat(collectionWork.targets(CYCLE, 0, 50).afterFinalScoreStandings())
        .extracting(CollectionState.ServedTarget::target)
        .extracting(CollectionState.Target::poolId, CollectionState.Target::url)
        .containsExactly(tuple(held, sharedTable));

    // When
    Instant nextTick = NOW.plus(Duration.ofMinutes(5));
    Mockito.when(clock.instant()).thenReturn(nextTick);
    StartCycle request = followUpRequest();
    Admission admitted = cycles.admit(request);

    // Then
    assertThat(admitted.created()).isTrue();
    assertExclusiveFollowUp(request.revision());
    assertThat(targets(CYCLE)).containsExactlyElementsOf(primary);
    assertThat(targets(FOLLOW_UP))
        .allSatisfy(target -> assertThat(target.lastAttemptAt()).isEqualTo(NOW))
        .extracting(
            CollectionState.Target::scopeId,
            CollectionState.Target::kind,
            CollectionState.Target::url)
        .containsExactlyInAnyOrder(
            tuple(later, CollectionTargetKindEnum.CALENDAR, laterUrl),
            tuple(later, CollectionTargetKindEnum.STANDINGS, laterTable));
    recordObserved(FOLLOW_UP, later, CollectionStageEnum.STANDINGS, 2, nextTick.plusSeconds(1));
    completeBothPassagesAndCheckPrimarySuccess(held, nextTick, later);
  }

  private enum LnvPointsCase {
    FREE,
    DETAIL_RESERVED,
    STANDINGS_RESERVED,
    SHARED_CALENDAR,
    ORDINARY_DETAIL
  }

  @ParameterizedTest
  @EnumSource(LnvPointsCase.class)
  @DisplayName("An LNV points revisit takes its first free tick without claiming a reserved role")
  void admitsLnvPointsWhileIndependentPassageRuns(LnvPointsCase fixture) {
    // Given
    prepareLnvSource();
    UUID later = qualifiedLnvPool("B");
    String heldCalendar = "https://lnv.example.invalid/calendar";
    String laterCalendar = "https://lnv.example.invalid/CompetitionMatches.aspx?ID=901&PID=8";
    String sharedTable = "https://lnv.example.invalid/CompetitionStandings.aspx?ID=901&PID=7";
    String laterTable = "https://lnv.example.invalid/CompetitionStandings.aspx?ID=901&PID=8";
    sql.update(
        "UPDATE sporting_pool SET reference='8', calendar_url=?, standings_url=? WHERE id=?",
        fixture == LnvPointsCase.SHARED_CALENDAR ? heldCalendar : laterCalendar,
        fixture == LnvPointsCase.STANDINGS_RESERVED ? sharedTable : laterTable,
        later);
    UUID laterMatch = new UUID(0, fixture == LnvPointsCase.ORDINARY_DETAIL ? 1 : 9);
    lnvMatch(later, fixture == LnvPointsCase.DETAIL_RESERVED ? "M1" : "M2", laterMatch);
    UUID seed = admitLnvAt(STARTUP, NOW);
    assertThat(
            observeLnvDetail(
                    seed,
                    laterMatch,
                    1,
                    NOW,
                    new MatchObservation.Result(ResultStateEnum.FINAL, 3, 1, null),
                    null)
                .finalResultChanged())
        .isTrue();
    results.complete(seed, NOW);
    previousAttempt(later, CollectionStageEnum.CALENDAR);
    previousAttempt(later, CollectionStageEnum.STANDINGS);

    UUID held = qualifiedLnvPool("A");
    UUID heldMatch = new UUID(0, 100);
    lnvMatch(held, "M1", heldMatch);
    sql.update("UPDATE sporting_pool SET standings_url=? WHERE id=?", sharedTable, held);
    previousAttempt(held, CollectionStageEnum.STANDINGS);
    long revision = collectionWork.work(STARTUP).controls().getFirst().revision();
    assertThat(
            cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, revision, null)).created())
        .isTrue();
    recordObserved(CYCLE, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW.plusSeconds(1));
    List<CollectionState.Target> primary = targets(CYCLE);
    assertThat(primary)
        .extracting(CollectionState.Target::scopeId)
        .contains(heldMatch)
        .doesNotContain(later, laterMatch);
    assertThat(primary)
        .extracting(
            CollectionState.Target::scopeId,
            CollectionState.Target::kind,
            CollectionState.Target::url)
        .contains(tuple(held, CollectionTargetKindEnum.CALENDAR, heldCalendar));
    assertThat(collectionWork.targets(CYCLE, 0, 50).afterFinalScoreStandings())
        .extracting(CollectionState.ServedTarget::target)
        .extracting(CollectionState.Target::poolId, CollectionState.Target::url)
        .containsExactly(tuple(held, sharedTable));

    // When / Then
    Instant firstEligibleTick = NOW.plus(Duration.ofMinutes(5));
    Mockito.when(clock.instant()).thenReturn(firstEligibleTick.minusSeconds(1));
    assertNoLnvFollowUp();
    Mockito.when(clock.instant()).thenReturn(firstEligibleTick);
    if (fixture == LnvPointsCase.DETAIL_RESERVED || fixture == LnvPointsCase.STANDINGS_RESERVED) {
      assertNoLnvFollowUp();
    } else {
      StartCycle request = followUpRequest();
      assertThat(cycles.admit(request).created()).isTrue();
      assertExclusiveFollowUp(request.revision());
      assertThat(targets(FOLLOW_UP))
          .singleElement()
          .satisfies(
              detail -> {
                assertThat(detail.scopeId()).isEqualTo(laterMatch);
                assertThat(detail.kind()).isEqualTo(CollectionTargetKindEnum.DETAILS);
                assertThat(detail.pointsFollowUp())
                    .isEqualTo(fixture != LnvPointsCase.ORDINARY_DETAIL);
              });
      assertThat(collectionWork.targets(FOLLOW_UP, 0, 50).afterFinalScoreStandings())
          .extracting(CollectionState.ServedTarget::target)
          .extracting(CollectionState.Target::poolId, CollectionState.Target::url)
          .containsExactly(tuple(later, laterTable));
      observeLnvDetail(
          FOLLOW_UP,
          laterMatch,
          1,
          firstEligibleTick,
          new MatchObservation.Result(ResultStateEnum.FINAL, 3, 1, null),
          null);
      results.complete(FOLLOW_UP, firstEligibleTick);
      Mockito.when(clock.instant()).thenReturn(firstEligibleTick.plus(Duration.ofMinutes(5)));
      assertNoLnvFollowUp();
    }
  }

  private void assertNoLnvFollowUp() {
    long revision = collectionWork.work(STARTUP).controls().getFirst().revision();
    assertThatThrownBy(
            () -> cycles.admit(new StartCycle(COMPETITOR, STARTUP, CONTROL, null, revision, null)))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(collectionWork.work(STARTUP).controls().getFirst().runningFastCycleId()).isNull();
  }

  private StartCycle followUpRequest() {
    CollectionState.ControlWork before = collectionWork.work(STARTUP).controls().getFirst();
    assertThat(before.runningCycleId()).isEqualTo(CYCLE);
    assertThat(before.runningFastCycleId()).isNull();
    return new StartCycle(FOLLOW_UP, STARTUP, CONTROL, null, before.revision(), null);
  }

  private void assertExclusiveFollowUp(long previousRevision) {
    CollectionState.ControlWork running = collectionWork.work(STARTUP).controls().getFirst();
    assertThat(running.runningCycleId()).isEqualTo(CYCLE);
    assertThat(running.runningFastCycleId()).isEqualTo(FOLLOW_UP);
    assertThat(running.revision()).isGreaterThan(previousRevision);

    StartCycle stale = new StartCycle(COMPETITOR, STARTUP, CONTROL, null, previousRevision, null);
    StartCycle occupied =
        new StartCycle(COMPETITOR, STARTUP, CONTROL, null, running.revision(), null);
    assertThatThrownBy(() -> cycles.admit(stale))
        .isInstanceOfSatisfying(
            CollectionConflictException.class,
            conflict -> assertThat(conflict.getType()).isEqualTo("stale-revision"));
    assertThatThrownBy(() -> cycles.admit(occupied))
        .isInstanceOfSatisfying(
            CollectionConflictException.class,
            conflict -> assertThat(conflict.getType()).isEqualTo("invalid-cycle-context"));
  }

  private void completeBothPassagesAndCheckPrimarySuccess(
      UUID held, Instant nextTick, UUID... laterPools) {
    for (UUID pool : laterPools) {
      recordObserved(FOLLOW_UP, pool, CollectionStageEnum.CALENDAR, 1, nextTick.plusSeconds(1));
    }
    assertThat(results.complete(FOLLOW_UP, nextTick.plusSeconds(2)).state())
        .isEqualTo(CollectionCycleStateEnum.COMPLETED);
    assertThat(collectionWork.get(CYCLE).state()).isEqualTo(CollectionCycleStateEnum.RUNNING);
    assertThat(lastWholePassSuccess()).isNull();

    recordObserved(CYCLE, held, CollectionStageEnum.CALENDAR, 2, nextTick.plusSeconds(3));
    Instant completedAt = nextTick.plusSeconds(4);
    assertThat(results.complete(CYCLE, completedAt).state())
        .isEqualTo(CollectionCycleStateEnum.COMPLETED);
    assertThat(lastWholePassSuccess()).isEqualTo(Timestamp.from(completedAt));
  }

  private static CatalogObservation.Pool catalogPool(String reference, String calendarUrl) {
    return new CatalogObservation.Pool(
        "PACK", "N2", reference, null, null, URI.create(calendarUrl), null, "Synthetic pool");
  }

  @ParameterizedTest(name = "primary interrupted {0}, follow-up interrupted {1}")
  @CsvSource({"false,false", "true,false", "false,true"})
  @DisplayName("A follow-up owns the control while running and its interruption remains visible")
  void preservesFastFfvbAfterPrimaryEnds(boolean interrupted, boolean fastInterrupted) {
    // Given
    MixedFfvb mixed = admitMixedFfvbPrimary();
    recordDiscoveryAndFastPublication(mixed, NOW.plusSeconds(1));
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    admitFfvb(FOLLOW_UP);
    Instant observedAt = NOW.plusSeconds(301);
    recordObserved(CYCLE, mixed.routine(), CollectionStageEnum.CALENDAR, 3, observedAt);
    Instant primaryEndedAt = observedAt.plusSeconds(1);

    // When
    if (interrupted) {
      interruption.interrupt(
          CYCLE, STARTUP, primaryEndedAt, CollectionInterruptionReasonEnum.EXECUTION_FAILED);
    } else {
      results.complete(CYCLE, primaryEndedAt);
    }

    // Then
    assertThat(activeFfvbCycles(STARTUP)).containsExactly(FOLLOW_UP);
    assertThatThrownBy(() -> admitFfvb(COMPETITOR)).isInstanceOf(CollectionConflictException.class);
    UUID operator = collectionOperator();
    ChangeCollectionControls.RequestOutcome request = controlChanges.request(operator, CONTROL);
    assertThat(request.running()).isTrue();
    assertThat(request.view().cycle().id()).isEqualTo(FOLLOW_UP);
    assertThat(request.view().control().requestId()).isNull();

    recordObserved(FOLLOW_UP, mixed.fast(), CollectionStageEnum.CALENDAR, 1, observedAt);
    recordObserved(FOLLOW_UP, mixed.fastSibling(), CollectionStageEnum.CALENDAR, 1, observedAt);
    if (fastInterrupted) {
      interruption.interrupt(
          FOLLOW_UP,
          STARTUP,
          observedAt.plusSeconds(2),
          CollectionInterruptionReasonEnum.EXECUTION_FAILED);
    } else {
      results.complete(FOLLOW_UP, observedAt.plusSeconds(2));
    }
    assertThat(activeFfvbCycles(STARTUP)).isEmpty();
    CollectionState.Cycle shown = configuration.control(operator, CONTROL).cycle();
    assertThat(shown.id()).isEqualTo(fastInterrupted ? FOLLOW_UP : CYCLE);
    assertThat(shown.state())
        .isEqualTo(
            interrupted || fastInterrupted
                ? CollectionCycleStateEnum.INTERRUPTED
                : CollectionCycleStateEnum.COMPLETED);
    assertThat(lastWholePassSuccess())
        .isEqualTo(interrupted ? null : Timestamp.from(primaryEndedAt));
  }

  @ParameterizedTest(name = "season closed {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("Pause or closure prevents new FFVB work while both admitted cycles finish")
  void fencesNewFfvbWorkWhenPausedOrClosed(boolean closeSeason) {
    // Given
    MixedFfvb mixed = admitMixedFfvbPrimary();
    recordDiscoveryAndFastPublication(mixed, NOW.plusSeconds(1));
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    admitFfvb(FOLLOW_UP);
    assertThat(activeFfvbCycles(STARTUP)).containsExactlyInAnyOrder(CYCLE, FOLLOW_UP);

    UUID operator = collectionOperator();

    // When
    if (closeSeason) {
      assertThat(closure.close(operator, season, "2026/2027").collectionState())
          .isEqualTo(CollectionSeasonStateEnum.CLOSED);
    } else {
      assertThat(controlChanges.setActivity(operator, CONTROL, false).control().enabled())
          .isFalse();
    }

    // Then
    assertThatThrownBy(() -> admitFfvb(COMPETITOR)).isInstanceOf(CollectionConflictException.class);
    Instant observedAt = NOW.plusSeconds(301);
    recordObserved(CYCLE, mixed.routine(), CollectionStageEnum.CALENDAR, 3, observedAt);
    Instant completedAt = observedAt.plusSeconds(1);
    results.complete(CYCLE, completedAt);
    recordObserved(FOLLOW_UP, mixed.fast(), CollectionStageEnum.CALENDAR, 1, observedAt);
    recordObserved(FOLLOW_UP, mixed.fastSibling(), CollectionStageEnum.CALENDAR, 1, observedAt);
    results.complete(FOLLOW_UP, completedAt.plusSeconds(1));

    assertThat(activeFfvbCycles(STARTUP)).isEmpty();
    assertThat(lastWholePassSuccess()).isEqualTo(Timestamp.from(completedAt));
    assertThatThrownBy(() -> admitFfvb(COMPETITOR)).isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName("Replacement fences both active FFVB cycles and releases their publications")
  void fencesBothFfvbCyclesOnReplacement() {
    // Given
    MixedFfvb mixed = admitMixedFfvbPrimary();
    recordDiscoveryAndFastPublication(mixed, NOW.plusSeconds(1));
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    admitFfvb(FOLLOW_UP);
    assertThat(activeFfvbCycles(STARTUP)).containsExactlyInAnyOrder(CYCLE, FOLLOW_UP);

    // When
    runtimes.register(1, REPLACEMENT);

    // Then
    assertThat(activeFfvbCycles(REPLACEMENT)).isEmpty();
    assertThat(collectionWork.get(CYCLE).state()).isEqualTo(CollectionCycleStateEnum.INTERRUPTED);
    assertThat(collectionWork.get(FOLLOW_UP).state())
        .isEqualTo(CollectionCycleStateEnum.INTERRUPTED);
    Instant observedAt = NOW.plusSeconds(301);
    assertThatThrownBy(
            () ->
                recordObserved(CYCLE, mixed.routine(), CollectionStageEnum.CALENDAR, 3, observedAt))
        .isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(
            () ->
                recordObserved(
                    FOLLOW_UP, mixed.fast(), CollectionStageEnum.CALENDAR, 1, observedAt))
        .isInstanceOf(CollectionConflictException.class);

    UUID nextCycle = new UUID(0, 181);
    long revision = collectionWork.work(REPLACEMENT).controls().getFirst().revision();
    cycles.admit(new StartCycle(nextCycle, REPLACEMENT, CONTROL, null, revision, null));
    assertThat(activeFfvbCycles(REPLACEMENT)).containsExactly(nextCycle);
    assertThat(targets(nextCycle))
        .extracting(CollectionState.Target::scopeId)
        .contains(mixed.routine(), mixed.fast(), mixed.fastSibling(), mixed.blockedCandidate());
  }

  private void recordPriorityPhase(
      UUID scope, CollectionStageEnum stage, CollectionPhaseEnum phase) {
    long ordinal = stage == CollectionStageEnum.DISCOVERY ? 1 : 2;
    recordPhase(CYCLE, scope, stage, phase, ordinal, NOW.plusSeconds(1));
  }

  private Admission admitFfvb(UUID id) {
    long revision = collectionWork.work(STARTUP).controls().getFirst().revision();
    return cycles.admit(new StartCycle(id, STARTUP, CONTROL, null, revision, null));
  }

  private List<UUID> activeFfvbCycles(UUID incarnation) {
    CollectionState.ControlWork work = collectionWork.work(incarnation).controls().getFirst();
    return Stream.of(work.runningCycleId(), work.runningFastCycleId())
        .filter(Objects::nonNull)
        .toList();
  }

  private UUID collectionOperator() {
    return operatorWithPermission(Permission.MANAGE_COLLECTION);
  }

  private UUID operatorWithPermission(Permission permission) {
    UUID accountId = UUID.fromString("00000000-0000-4000-8000-000000000162");
    sql.update(
        "INSERT INTO account(id, issuer, subject, username, email) VALUES (?, 'https://identity.example.invalid/', 'ffvb-operator', 'FfvbOperator', 'ffvb-operator@example.invalid')",
        accountId);
    sql.update(
        "INSERT INTO account_permission(account_id, permission) VALUES (?, ?)",
        accountId,
        permission.getValue());
    return accountId;
  }

  private Timestamp lastWholePassSuccess() {
    return sql.queryForObject(
        "SELECT last_success_at FROM collection_control WHERE id = ?", Timestamp.class, CONTROL);
  }

  @Test
  @DisplayName("Reads the frozen FFVB targets during an LNV admission in the same season")
  void readsTargetsDuringOtherFamilyAdmission() {
    // Given
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    StartCycle lnv = prepareLnvCycle();

    // When / Then
    assertFrozenDiscoveryDuring(() -> assertThat(cycles.admit(lnv).created()).isTrue());
  }

  @ParameterizedTest(name = "{0} admitted first")
  @EnumSource(
      value = CollectionFamilyEnum.class,
      names = {"FFVB", "LNV"})
  @DisplayName("Both providers can admit while the other transaction remains open")
  void admitsDifferentFamiliesConcurrently(CollectionFamilyEnum firstFamily) {
    // Given
    StartCycle ffvb = new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null);
    StartCycle lnv = prepareLnvCycle();
    StartCycle first = firstFamily == CollectionFamilyEnum.FFVB ? ffvb : lnv;
    StartCycle second = firstFamily == CollectionFamilyEnum.FFVB ? lnv : ffvb;

    // When
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            status -> {
              assertThat(cycles.admit(first).created()).isTrue();
              independently(() -> assertThat(cycles.admit(second).created()).isTrue());
            });

    // Then
    assertThat(sql.queryForList("SELECT id FROM collection_cycle", UUID.class))
        .containsExactlyInAnyOrder(CYCLE, LNV_CYCLE);
  }

  @Test
  @DisplayName("LNV admits, writes and completes while FFVB finishes in an open transaction")
  void lnvCommitsWhileFfvbWrites() {
    // Given
    StartCycle lnv = prepareLnvCycle();
    assertThat(cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null)).created())
        .isTrue();
    Instant observedAt = NOW.plusSeconds(1);
    Instant completedAt = NOW.plusSeconds(2);
    CatalogObservation observation =
        new CatalogObservation(
            new MatchObservation.Context(LNV_CYCLE, 1, observedAt, null),
            true,
            List.of(
                new CatalogObservation.Pool(
                    "LM",
                    "LM",
                    "1",
                    null,
                    "2",
                    URI.create("https://lnv.example.invalid/calendar"),
                    null,
                    "Synthetic LNV pool")));

    // When
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            status -> {
              recordObserved(CYCLE, SOURCE, CollectionStageEnum.DISCOVERY, 1, observedAt);
              results.complete(CYCLE, completedAt);

              independently(() -> assertThat(cycles.admit(lnv).created()).isTrue());
              independently(
                  () ->
                      assertThat(ingestion.catalog(LNV_SOURCE, observation).outcomes())
                          .extracting(ObservationOutcome::outcome)
                          .containsExactly(ObservationOutcomeEnum.ACCEPTED));
              independently(
                  () ->
                      recordObserved(
                          LNV_CYCLE, LNV_SOURCE, CollectionStageEnum.DISCOVERY, 1, observedAt));
              independently(() -> results.complete(LNV_CYCLE, completedAt));
            });

    // Then
    assertThat(
            sql.queryForList(
                "SELECT source_name FROM sporting_pool WHERE provider = 'LNV'", String.class))
        .containsExactly("Synthetic LNV pool");
    assertThat(
            sql.queryForList(
                "SELECT outcome FROM collection_result WHERE control_id = ? AND scope_id = ? AND"
                    + " stage = 'DISCOVERY'",
                String.class,
                LNV_CONTROL,
                LNV_SOURCE))
        .containsExactly("SUCCESS", "SUCCESS");
    assertThat(collectionWork.get(CYCLE).state()).isEqualTo(CollectionCycleStateEnum.COMPLETED);
    assertThat(collectionWork.get(LNV_CYCLE).state()).isEqualTo(CollectionCycleStateEnum.COMPLETED);
  }

  private StartCycle prepareLnvCycle() {
    sql.update(
        "INSERT INTO collection_control(id, season_id, family, enabled) VALUES (?, ?, 'LNV', TRUE)",
        LNV_CONTROL,
        season);
    sql.update(
        "INSERT INTO collection_source_binding(id, season_id, provider, organizer_reference, candidate_url, accepted_url, validation_state, locked, launched) VALUES (?, ?, 'LNV', 'LM', 'https://lnv.example.invalid/source', 'https://lnv.example.invalid/source', 'QUALIFIED', TRUE, TRUE)",
        LNV_SOURCE,
        season);
    return new StartCycle(LNV_CYCLE, STARTUP, LNV_CONTROL, null, 0, null);
  }

  /**
   * Returns only after PostgreSQL reports the contender waiting. The caller must commit its
   * transaction before awaiting the worker's result.
   */
  private Future<?> submitBlockedTransaction(ExecutorService worker, Runnable contender) {
    CompletableFuture<Integer> backendPid = new CompletableFuture<>();
    Future<?> pending =
        worker.submit(
            () ->
                new TransactionTemplate(transactions)
                    .executeWithoutResult(
                        status -> {
                          backendPid.complete(
                              sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                          contender.run();
                        }));
    PostgresTestDatabase.awaitBlocked(sql, backendPid);
    assertThat(pending.isDone()).isFalse();
    return pending;
  }

  /** Requires the action to commit on another connection before the caller's transaction ends. */
  private void independently(Runnable action) {
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    transaction.executeWithoutResult(
        status -> {
          sql.execute("SET LOCAL lock_timeout = '2s'");
          action.run();
        });
  }

  @Test
  @DisplayName("Reads the admitted frozen snapshot during and after season closure")
  void readsAdmittedTargetsAcrossClosure() throws Exception {
    // Given
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    UUID operator = collectionOperator();

    // When
    assertFrozenDiscoveryDuring(
        () ->
            assertThat(closure.close(operator, season, "2026/2027").collectionState())
                .isEqualTo(CollectionSeasonStateEnum.CLOSED));

    // Then
    assertFrozenDiscovery();
  }

  @ParameterizedTest(name = "replaces runtime: {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("Exact-cycle completion and runtime replacement wait for the frozen target read")
  void holdsTargetReadFences(boolean replaceRuntime) throws Exception {
    // Given
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    Runnable mutation =
        () -> {
          if (replaceRuntime) {
            runtimes.register(1, REPLACEMENT);
          } else {
            results.complete(CYCLE, NOW.plusSeconds(1));
          }
        };

    // When
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      Future<?> writer =
          new TransactionTemplate(transactions)
              .execute(
                  read -> {
                    assertDoesNotThrow(this::assertFrozenDiscovery);
                    return submitBlockedTransaction(worker, mutation);
                  });
      writer.get(10, TimeUnit.SECONDS);
    }

    // Then
    assertInvalidTargetRead(getTargets(CYCLE));
  }

  @Test
  @DisplayName("A target read waiting on exact-cycle completion observes the terminal state")
  void rejectsTargetReadQueuedBehindCompletion() throws Exception {
    // Given
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    CompletableFuture<Integer> readerPid = new CompletableFuture<>();

    // When
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      Future<ResultActions> targets =
          transaction.execute(
              completion -> {
                results.complete(CYCLE, NOW.plusSeconds(1));
                Future<ResultActions> read =
                    worker.submit(
                        () ->
                            transaction.execute(
                                request -> {
                                  readerPid.complete(
                                      sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                                  ResultActions response =
                                      assertDoesNotThrow(() -> getTargets(CYCLE));
                                  request.setRollbackOnly();
                                  return response;
                                }));
                PostgresTestDatabase.awaitBlocked(sql, readerPid);
                return read;
              });

      // Then
      assertInvalidTargetRead(targets.get(10, TimeUnit.SECONDS));
    }
  }

  private void assertInvalidTargetRead(ResultActions response) throws Exception {
    response
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:invalid-cycle-context"));
  }

  /** Requires the authenticated GET to finish on another connection before the write commits. */
  private void assertFrozenDiscoveryDuring(Runnable mutation) {
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      transaction.executeWithoutResult(
          write -> {
            mutation.run();
            Future<?> page =
                worker.submit(
                    () ->
                        transaction.executeWithoutResult(
                            read -> {
                              sql.execute("SET LOCAL lock_timeout = '2s'");
                              assertDoesNotThrow(() -> assertFrozenDiscovery());
                            }));
            assertDoesNotThrow(() -> page.get(10, TimeUnit.SECONDS));
          });
    }
  }

  private void assertFrozenDiscovery() throws Exception {
    getTargets(CYCLE)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].scopeId").value(SOURCE.toString()))
        .andExpect(jsonPath("$.items[0].kind").value("discovery"))
        .andExpect(jsonPath("$.items[0].url").value("https://www.ffvb.org/source"));
  }

  private ResultActions getTargets(UUID cycle) throws Exception {
    return mvc.perform(
        get("/ingestion/collection-cycles/{id}/targets", cycle)
            .with(
                jwt()
                    .jwt(token -> token.claim("azp", "collector-test"))
                    .authorities(new SimpleGrantedAuthority("SCOPE_sporting:ingest"))));
  }

  @Test
  @DisplayName("An empty FFVB calendar is checked daily and its independent standings hourly")
  void separatesEmptyCalendarFromTable() {
    // Given
    UUID pool = classifiedPoolWithStandings();
    UUID seed = admitFfvbAt(0);
    recordObserved(seed, pool, CollectionStageEnum.CALENDAR, 1, NOW);
    recordObserved(seed, pool, CollectionStageEnum.STANDINGS, 1, NOW);
    results.complete(seed, NOW);

    // When
    UUID hourly = admitFfvbAt(60);
    List<CollectionState.Target> selected = targets(hourly);
    results.complete(hourly, clock.instant());
    UUID daily = admitFfvbAt(1440);

    // Then
    assertThat(selected)
        .filteredOn(target -> pool.equals(target.poolId()))
        .extracting(CollectionState.Target::kind)
        .containsExactly(CollectionTargetKindEnum.STANDINGS);
    assertThat(calendarWindows(daily, pool)).containsExactly((Instant) null);
  }

  @Test
  @DisplayName(
      "The first fast check is at kickoff plus 45 minutes and the next preserves the observed second")
  void selectsMinuteDeadlines() throws Exception {
    // Given
    UUID pool = classifiedPool();
    reliableStart(pool, NOW.minusSeconds(44 * 60));
    previousVerifiedFfvbRead(pool, CollectionStageEnum.CALENDAR, NOW.minusSeconds(60));
    UUID before = admitFfvbAt(0);
    assertThat(calendarWindows(before, pool)).isEmpty();
    results.complete(before, NOW);

    // When
    UUID first = admitFfvbAt(1);
    assertThat(calendarWindows(first, pool)).containsExactly(NOW.plusSeconds(136 * 60));
    String calendar = "$.items[?(@.kind == 'calendar')]";
    getTargets(first)
        .andExpect(status().isOk())
        .andExpect(jsonPath(calendar + ".dueAt").value(NOW.plusSeconds(60).toString()))
        .andExpect(jsonPath(calendar + ".intervalMinutes").value(4))
        .andExpect(jsonPath(calendar + ".active").value(true));
    CollectionState.Target selected =
        targets(first).stream().filter(t -> t.scopeId().equals(pool)).findFirst().orElseThrow();
    UUID page = UUID.randomUUID();
    Grant granted = grant(page, List.of(selected)).getFirst();
    new TransactionTemplate(transactions)
        .executeWithoutResult(status -> grants.started(page, NOW.plusSeconds(62)));
    recordObserved(
        first, pool, CollectionStageEnum.CALENDAR, granted.readOrdinal(), NOW.plusSeconds(63));
    results.complete(first, NOW.plusSeconds(63));
    UUID early = admitFfvbAt(4);
    assertThat(calendarWindows(early, pool)).isEmpty();
    results.complete(early, clock.instant());
    UUID minute = admitFfvbAt(5);
    assertThat(calendarWindows(minute, pool)).isEmpty();
    results.complete(minute, clock.instant());
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(302));
    UUID due = admitFfvb(COMPETITOR).cycle().id();

    // Then
    assertThat(calendarWindows(due, pool)).containsExactly(NOW.plusSeconds(136 * 60));
  }

  @Test
  @DisplayName("A first and a corrected FFVB final each trigger one four-minute calendar check")
  void checksChangedFinalOnce() {
    // Given
    UUID pool = classifiedPool();
    reliableStart(pool, NOW.minusSeconds(3600));
    UUID first = admitFfvbAt(0);
    CalendarObservation.Match original = finalMatch("M1", 0);
    CalendarObservation.Match corrected = finalMatch("M1", 1);
    assertThat(
            acceptCalendar(first, pool, 1, true, original)
                .outcomes()
                .getFirst()
                .finalResultChanged())
        .isTrue();
    recordObserved(first, pool, CollectionStageEnum.CALENDAR, 1, NOW);
    results.complete(first, NOW);

    // When / Then
    UUID early = admitFfvbAt(3);
    assertThat(calendarWindows(early, pool)).isEmpty();
    results.complete(early, clock.instant());
    UUID check = admitFfvbAt(4);
    assertThat(dueRoles(check, pool)).containsExactly(CollectionTargetKindEnum.CALENDAR);
    assertThat(
            acceptCalendar(check, pool, 1, true, corrected)
                .outcomes()
                .getFirst()
                .finalResultChanged())
        .isTrue();
    recordObserved(check, pool, CollectionStageEnum.CALENDAR, 1, clock.instant());
    results.complete(check, clock.instant());

    UUID correction = admitFfvbAt(8);
    assertThat(dueRoles(correction, pool)).containsExactly(CollectionTargetKindEnum.CALENDAR);
    assertThat(acceptCalendar(correction, pool, 1, true, corrected).unchangedCount()).isOne();
    recordObserved(correction, pool, CollectionStageEnum.CALENDAR, 1, clock.instant());
    results.complete(correction, clock.instant());
    UUID unchanged = admitFfvbAt(12);
    assertThat(calendarWindows(unchanged, pool)).isEmpty();
    results.complete(unchanged, clock.instant());
    assertThat(dueRoles(admitFfvbAt(68), pool)).containsExactly(CollectionTargetKindEnum.CALENDAR);
  }

  @ParameterizedTest(name = "consistent change at +12 = {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("A second final cannot postpone the first unresolved table's checks")
  void keepsFirstTableDeadlines(boolean resolved) {
    // Given
    UUID pool = classifiedPoolWithStandings();
    UUID primary = admitFfvbAt(-1);
    StandingsObservation baseline = table(primary, clock.instant(), "3");
    assertThat(ingestion.standings(pool, baseline).outcome())
        .isEqualTo(ObservationOutcomeEnum.ACCEPTED);
    recordObserved(primary, pool, CollectionStageEnum.STANDINGS, 1, clock.instant());
    Mockito.when(clock.instant()).thenReturn(NOW);
    CalendarObservation.Match first = finalMatch("M1", 0);
    CalendarObservation.Match second = finalMatch("M2", 1);
    assertThat(acceptCalendar(primary, pool, 2, true, first).acceptedCount()).isOne();
    recordObserved(primary, pool, CollectionStageEnum.CALENDAR, 2, NOW);
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(180));
    assertThat(acceptCalendar(primary, pool, 3, true, first, second).acceptedCount()).isOne();
    recordObserved(primary, pool, CollectionStageEnum.CALENDAR, 3, clock.instant());
    results.complete(primary, clock.instant());

    // When / Then
    UUID four = admitFfvbAt(4);
    assertThat(targets(four))
        .filteredOn(target -> pool.equals(target.poolId()))
        .extracting(
            CollectionState.Target::kind,
            CollectionState.Target::dueAt,
            CollectionState.Target::intervalMinutes,
            CollectionState.Target::active)
        .containsExactlyInAnyOrder(
            tuple(CollectionTargetKindEnum.CALENDAR, NOW.plusSeconds(4 * 60), 4, true),
            tuple(CollectionTargetKindEnum.STANDINGS, NOW.plusSeconds(4 * 60), 4, true));
    // F02 can now associate the row with the team. The official values have not changed.
    assertThat(ingestion.standings(pool, table(four, clock.instant(), "3")).outcome())
        .isEqualTo(ObservationOutcomeEnum.ACCEPTED);
    recordObserved(four, pool, CollectionStageEnum.STANDINGS, 1, clock.instant());
    recordObserved(four, pool, CollectionStageEnum.CALENDAR, 1, clock.instant());
    results.complete(four, clock.instant());

    UUID seven = admitFfvbAt(7);
    assertThat(dueRoles(seven, pool)).containsExactly(CollectionTargetKindEnum.CALENDAR);
    recordObserved(seven, pool, CollectionStageEnum.CALENDAR, 1, clock.instant());
    results.complete(seven, clock.instant());
    UUID early = admitFfvbAt(11);
    assertThat(dueRoles(early, pool)).isEmpty();
    results.complete(early, clock.instant());

    UUID twelve = admitFfvbAt(12);
    assertTableCheck(twelve, pool, 12, 8);
    assertThat(
            ingestion
                .standings(pool, table(twelve, clock.instant(), resolved ? "6" : "3"))
                .outcome())
        .isEqualTo(resolved ? ObservationOutcomeEnum.ACCEPTED : ObservationOutcomeEnum.UNCHANGED);
    recordObserved(twelve, pool, CollectionStageEnum.STANDINGS, 1, clock.instant());
    results.complete(twelve, clock.instant());

    UUID thirty = admitFfvbAt(30);
    if (resolved) {
      assertThat(dueRoles(thirty, pool)).isEmpty();
    } else {
      assertTableCheck(thirty, pool, 30, 18);
      assertThat(ingestion.standings(pool, table(thirty, clock.instant(), "3")).outcome())
          .isEqualTo(ObservationOutcomeEnum.UNCHANGED);
      recordObserved(thirty, pool, CollectionStageEnum.STANDINGS, 1, clock.instant());
    }
    results.complete(thirty, clock.instant());
    UUID exhausted = admitFfvbAt(31);
    assertThat(dueRoles(exhausted, pool)).isEmpty();
    results.complete(exhausted, clock.instant());
    UUID ordinary = admitFfvbAt(resolved ? 72 : 90);
    assertThat(dueRoles(ordinary, pool)).containsOnlyOnce(CollectionTargetKindEnum.STANDINGS);
  }

  @Test
  @DisplayName("A missed check merges with hourly standings and survives a lost acknowledgement")
  void mergesMissedTableChecks() {
    // Given
    UUID pool = classifiedPoolWithStandings();
    UUID primary = admitFfvbAt(-48);
    StandingsObservation earlier = table(primary, clock.instant(), "3");
    Mockito.when(clock.instant()).thenReturn(NOW);
    assertThat(acceptCalendar(primary, pool, 2, true, finalMatch("M1", 0)).acceptedCount()).isOne();
    recordObserved(primary, pool, CollectionStageEnum.CALENDAR, 2, NOW);
    // A table acquired before the score arrives at F02 afterwards.
    assertThat(ingestion.standings(pool, earlier).outcome())
        .isEqualTo(ObservationOutcomeEnum.ACCEPTED);
    recordObserved(primary, pool, CollectionStageEnum.STANDINGS, 1, earlier.context().observedAt());
    results.complete(primary, NOW);

    // When
    UUID twelve = admitFfvbAt(12);
    assertThat(dueRoles(twelve, pool))
        .containsExactlyInAnyOrder(
            CollectionTargetKindEnum.CALENDAR, CollectionTargetKindEnum.STANDINGS);
    recordObserved(twelve, pool, CollectionStageEnum.CALENDAR, 1, clock.instant());
    recordPhase(
        twelve,
        pool,
        CollectionStageEnum.STANDINGS,
        CollectionPhaseEnum.ACQUISITION,
        1,
        clock.instant());
    StandingsObservation unchanged = table(twelve, clock.instant(), "3");
    assertThat(ingestion.standings(pool, unchanged).outcome())
        .isEqualTo(ObservationOutcomeEnum.UNCHANGED);
    // The collector loses the integration response after commit and interrupts its passage.
    interruption.interrupt(
        twelve, STARTUP, clock.instant(), CollectionInterruptionReasonEnum.EXECUTION_FAILED);

    // Then
    UUID resumed = admitFfvbAt(13);
    // F02 kept the table. Without a confirmed integration outcome F01 still owes a verification.
    assertThat(dueRoles(resumed, pool)).containsExactly(CollectionTargetKindEnum.STANDINGS);
    recordObserved(resumed, pool, CollectionStageEnum.STANDINGS, 1, clock.instant());
    results.complete(resumed, clock.instant());
    UUID last = admitFfvbAt(30);
    assertTableCheck(last, pool, 30, 18);
  }

  @ParameterizedTest(name = "complete catalogue = {0}")
  @ValueSource(booleans = {true, false})
  @DisplayName("Only confirmed catalogue absence ends a returning pool's old post-final checks")
  void endsChecksOnConfirmedPoolWithdrawal(boolean complete) {
    // Given
    UUID pool = classifiedPoolWithStandings();
    UUID cycle = admitFfvbAt(0);
    assertThat(acceptCalendar(cycle, pool, 1, true, finalMatch("M1", 0)).acceptedCount()).isOne();
    recordObserved(cycle, pool, CollectionStageEnum.CALENDAR, 1, NOW);
    recordObserved(cycle, pool, CollectionStageEnum.STANDINGS, 1, NOW);
    CatalogObservation omitted =
        new CatalogObservation(
            new MatchObservation.Context(cycle, 2, NOW.plusSeconds(60), null), complete, List.of());
    assertThat(ingestion.catalog(SOURCE, omitted).absenceReconciled()).isEqualTo(complete);
    assertThat(
            sql.queryForObject(
                "SELECT catalog_eligible FROM sporting_pool WHERE id=?", Boolean.class, pool))
        .isEqualTo(!complete);

    // When
    CatalogObservation restored =
        new CatalogObservation(
            new MatchObservation.Context(cycle, 3, NOW.plusSeconds(120), null),
            true,
            List.of(catalogPool("P1", "https://www.ffvb.org/calendar")));
    assertThat(ingestion.catalog(SOURCE, restored).outcomes().getFirst().resourceId())
        .isEqualTo(pool);
    results.complete(cycle, NOW.plusSeconds(120));

    // Then
    List<CollectionTargetKindEnum> due = dueRoles(admitFfvbAt(4), pool);
    if (complete) {
      assertThat(due).isEmpty();
    } else {
      assertThat(due)
          .containsExactlyInAnyOrder(
              CollectionTargetKindEnum.CALENDAR, CollectionTargetKindEnum.STANDINGS);
    }
  }

  @Test
  @DisplayName("Closing a season blocks outstanding post-final checks")
  void stopsChecksOnClosure() {
    // Given
    UUID pool = classifiedPoolWithStandings();
    UUID first = admitFfvbAt(0);
    assertThat(acceptCalendar(first, pool, 1, true, finalMatch("M1", 0)).acceptedCount()).isOne();
    recordObserved(first, pool, CollectionStageEnum.CALENDAR, 1, NOW);
    results.complete(first, NOW);

    // When
    assertThat(closure.close(collectionOperator(), season, "2026/2027").collectionState())
        .isEqualTo(CollectionSeasonStateEnum.CLOSED);
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(240));

    // Then
    assertThatThrownBy(() -> admitFfvb(COMPETITOR)).isInstanceOf(CollectionConflictException.class);
  }

  private UUID classifiedPoolWithStandings() {
    UUID pool = classifiedPool();
    sql.update("UPDATE sporting_pool SET standings_url=calendar_url WHERE id=?", pool);
    return pool;
  }

  private List<CollectionTargetKindEnum> dueRoles(UUID cycle, UUID pool) {
    return targets(cycle).stream()
        .filter(target -> pool.equals(target.poolId()))
        .map(CollectionState.Target::kind)
        .toList();
  }

  private void assertNoDeadline(CollectionState.Target target) {
    assertThat(target.dueAt()).isNull();
    assertThat(target.intervalMinutes()).isNull();
    assertThat(target.active()).isNull();
  }

  private void assertTableCheck(UUID cycle, UUID pool, int minute, int interval) {
    assertThat(targets(cycle))
        .filteredOn(target -> pool.equals(target.poolId()))
        .extracting(
            CollectionState.Target::kind,
            CollectionState.Target::dueAt,
            CollectionState.Target::intervalMinutes,
            CollectionState.Target::active)
        .containsExactly(
            tuple(
                CollectionTargetKindEnum.STANDINGS, NOW.plusSeconds(minute * 60L), interval, true));
  }

  private CalendarObservation.Match finalMatch(String reference, int awaySets) {
    return new CalendarObservation.Match(
        reference,
        new TeamCandidate(null, "Synthetic home", "99990", null),
        new TeamCandidate(null, "Synthetic away", "99991", null),
        resultFacts(new MatchObservation.Result(ResultStateEnum.FINAL, 3, awaySets, null), null),
        null);
  }

  private StandingsObservation table(UUID cycle, Instant observedAt, String points) {
    return new StandingsObservation(
        new MatchObservation.Context(cycle, 1, observedAt, null),
        StandingsPublicationStateEnum.PUBLISHED,
        List.of("Points"),
        List.of(new StandingsObservation.Row("Synthetic home", null, 1, Map.of("Points", points))));
  }

  @Test
  @DisplayName("A successful acquisition alone cannot suppress the pre-match control")
  void checksUnconfirmedCalendarBeforeKickoff() {
    // Given
    UUID pool = classifiedPool();
    reliableStart(pool, NOW.plusSeconds(45 * 60));
    UUID first = admitFfvbAt(0);
    recordPhase(first, pool, CollectionStageEnum.CALENDAR, CollectionPhaseEnum.ACQUISITION, 1, NOW);
    results.complete(first, NOW);

    // When
    UUID preMatch = admitFfvbAt(15);

    // Then
    assertThat(calendarWindows(preMatch, pool)).containsExactly((Instant) null);
  }

  @Test
  @DisplayName("An incomplete menu is checked again after thirty minutes")
  void retriesIncompleteMenu() {
    // Given
    UUID first = admitFfvbAt(0);
    recordPhase(
        first, SOURCE, CollectionStageEnum.DISCOVERY, CollectionPhaseEnum.ACQUISITION, 1, NOW);
    results.complete(first, NOW);

    // When
    UUID early = admitFfvbAt(29);
    assertThat(targets(early)).isEmpty();
    results.complete(early, clock.instant());
    UUID retry = admitFfvbAt(30);

    // Then
    assertThat(targets(retry)).extracting(CollectionState.Target::scopeId).containsExactly(SOURCE);
  }

  @Test
  @DisplayName("An authorized manual request can reread a stable calendar in the same slot")
  void manualRequestBypassesCadence() {
    // Given
    UUID pool = classifiedPool();
    UUID first = admitFfvbAt(0);
    recordObserved(first, pool, CollectionStageEnum.CALENDAR, 1, NOW);
    results.complete(first, NOW);
    CollectionState.Control pending =
        controlChanges.request(collectionOperator(), CONTROL).view().control();

    // When
    Admission manual =
        cycles.admit(
            new StartCycle(CYCLE, STARTUP, CONTROL, null, pending.revision(), pending.requestId()));

    // Then
    assertThat(manual.cycle().mode()).isEqualTo(CollectionModeEnum.MANUAL);
    assertThat(calendarWindows(CYCLE, pool)).containsExactly((Instant) null);
    assertThat(targets(CYCLE)).allSatisfy(this::assertNoDeadline);
  }

  @ParameterizedTest(name = "initial import {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("Explicit FFVB reads wait for discovery and recheck only admitted references")
  void rechecksExplicitFfvbSelection(boolean initial) {
    // Given
    enableTestDispatch();
    UUID pool = classifiedPool();
    if (initial) {
      sql.update("UPDATE sporting_pool SET catalog_eligible = FALSE WHERE id = ?", pool);
      UUID request = UUID.randomUUID();
      prepareInitialRequest(request);
      cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, request));
    } else {
      CollectionState.Control pending =
          controlChanges.request(collectionOperator(), CONTROL).view().control();
      cycles.admit(
          new StartCycle(CYCLE, STARTUP, CONTROL, null, pending.revision(), pending.requestId()));
    }
    assertThat(ffvbDemand.evaluate(STARTUP).controls().getFirst().needs())
        .filteredOn(need -> !need.committed())
        .extracting(need -> need.target().scopeId())
        .containsExactly(SOURCE);

    // When
    classifiedPool("NEW", "https://example.test/new");
    recordObserved(CYCLE, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW);
    ReadFfvbDemand.Group group = ffvbDemand.evaluate(STARTUP).controls().getFirst();
    assertThat(group.needs()).extracting(need -> need.target().scopeId()).containsExactly(pool);
    assertThat(calendarNeed(group, pool).deadlines())
        .singleElement()
        .satisfies(deadline -> assertThat(deadline.intervalMinutes()).isEqualTo(60));
    FfvbSelection proposal = selectCalendar(STARTUP, group, calendarNeed(group, pool));
    sql.update(
        "UPDATE sporting_pool SET calendar_url = calendar_url || '&changed=1' WHERE id = ?", pool);

    // Then
    assertThatThrownBy(() -> dispatch.reserve(proposal))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(ffvbDemand.evaluate(STARTUP).controls().getFirst().needs()).isEmpty();
  }

  @Test
  @DisplayName("Only present matches with reliable starts accelerate a pool calendar")
  void schedulesPoolForPresentMatchStarts() {
    // Given
    UUID pool = classifiedPool();
    CalendarObservation.Match first = calendarMatch("M1", "11:10");
    CalendarObservation.Match second = calendarMatch("M2", "11:00");
    CalendarObservation.Match unknown = calendarMatch("M3", null);
    Instant firstWindowEnd = NOW.plus(Duration.ofMinutes(130));
    Instant secondWindowEnd = NOW.plus(Duration.ofMinutes(120));
    UUID seed = admitFfvbAt(0);
    ObservationOutcome.Calendar accepted = acceptCalendar(seed, pool, 1, true, first);
    assertThat(accepted.absenceReconciled()).isTrue();
    assertThat(accepted.outcomes().getFirst().finalResultChanged()).isFalse();
    UUID firstId = accepted.outcomes().getFirst().resourceId();

    // When / Then
    // A partial omission leaves the existing match eligible for the next fast poll.
    assertThat(acceptCalendar(seed, pool, 2, false, unknown).absenceReconciled()).isFalse();
    recordObserved(seed, pool, CollectionStageEnum.CALENDAR, 1, NOW);
    results.complete(seed, NOW);

    UUID fast = admitFfvbAt(5);
    assertThat(calendarWindows(fast, pool)).containsExactly(firstWindowEnd);
    assertThat(acceptCalendar(fast, pool, 1, true, unknown).absenceReconciled()).isTrue();
    assertThat(
            sql.queryForObject(
                "SELECT reliable_start FROM sporting_match WHERE id=? AND NOT present",
                Timestamp.class,
                firstId))
        .isEqualTo(Timestamp.from(firstWindowEnd.minus(Duration.ofHours(3))));
    recordObserved(fast, pool, CollectionStageEnum.CALENDAR, 1, clock.instant());
    results.complete(fast, clock.instant());

    // The complete nonempty calendar leaves only a present match with an unknown start.
    UUID quiet = admitFfvbAt(10);
    assertThat(calendarWindows(quiet, pool)).isEmpty();
    results.complete(quiet, clock.instant());

    // An unknown start leaves the calendar on hourly monitoring.
    UUID ordinary = admitFfvbAt(65);
    assertThat(calendarWindows(ordinary, pool)).containsExactly((Instant) null);
    ObservationOutcome.Calendar restored =
        acceptCalendar(ordinary, pool, 1, true, first, second, unknown);
    assertThat(restored.absenceReconciled()).isTrue();
    assertThat(restored.outcomes().getFirst().resourceId()).isEqualTo(firstId);
    assertThat(restored.outcomes().get(1).finalResultChanged()).isFalse();
    recordObserved(ordinary, pool, CollectionStageEnum.CALENDAR, 1, clock.instant());
    results.complete(ordinary, clock.instant());

    UUID reopened = admitFfvbAt(69);
    assertThat(calendarWindows(reopened, pool)).containsExactly(firstWindowEnd);
    assertThat(acceptCalendar(reopened, pool, 1, true, second, unknown).absenceReconciled())
        .isTrue();
    recordObserved(reopened, pool, CollectionStageEnum.CALENDAR, 1, clock.instant());
    results.complete(reopened, clock.instant());

    UUID sibling = admitFfvbAt(73);
    assertThat(calendarWindows(sibling, pool)).containsExactly(secondWindowEnd);
  }

  private UUID admitFfvbAt(long minutes) {
    Mockito.when(clock.instant()).thenReturn(NOW.plus(Duration.ofMinutes(minutes)));
    UUID cycle = new UUID(1, minutes);
    assertThat(admitFfvb(cycle).created()).isTrue();
    return cycle;
  }

  private List<Instant> calendarWindows(UUID cycle, UUID pool) {
    return targets(cycle).stream()
        .filter(target -> target.kind() == CollectionTargetKindEnum.CALENDAR)
        .filter(target -> pool.equals(target.poolId()))
        .map(CollectionState.Target::fastWindowEndsAt)
        .toList();
  }

  private ObservationOutcome.Calendar acceptCalendar(
      UUID cycle, UUID pool, long ordinal, boolean complete, CalendarObservation.Match... matches) {
    return calendars.accept(
        pool,
        new CalendarObservation(
            new MatchObservation.Context(cycle, ordinal, clock.instant(), null),
            complete,
            List.of(matches),
            List.of(),
            List.of()));
  }

  private CalendarObservation.Match calendarMatch(String reference, String localTime) {
    return new CalendarObservation.Match(
        reference,
        new TeamCandidate(null, "Synthetic home", "99990", null),
        new TeamCandidate(null, "Synthetic away", "99991", null),
        new MatchObservation.Facts(
            JsonNullable.of(LocalDate.of(2026, 10, 19)),
            localTime == null ? JsonNullable.undefined() : JsonNullable.of(localTime),
            "Europe/Paris",
            JsonNullable.undefined(),
            JsonNullable.undefined(),
            JsonNullable.undefined(),
            JsonNullable.undefined(),
            JsonNullable.undefined(),
            JsonNullable.undefined(),
            JsonNullable.undefined(),
            JsonNullable.undefined(),
            JsonNullable.undefined()),
        null);
  }

  @Test
  @DisplayName("Keeps attempted competition targets out of the same scheduled period")
  void selectsDueTargets() {
    // Given
    UUID pool = classifiedPool();
    Instant observedAt = NOW.plusSeconds(1);
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    previousVerifiedFfvbRead(pool, CollectionStageEnum.CALENDAR, observedAt);
    previousAttempt(SOURCE, CollectionStageEnum.DISCOVERY, observedAt);

    // When
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));

    // Then
    assertThat(collectionWork.targets(CYCLE, 0, 50).items()).isEmpty();
    assertThat(lastWholePassSuccess()).isNull();
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM collection_result", Long.class))
        .isEqualTo(2);
  }

  @Test
  @DisplayName(
      "An unfinished FFVB calendar keeps its conditional table across a catalogue URL change")
  void reservesConditionalStandingsUntilCalendarCompletion() {
    // Given
    UUID pool = classifiedPool();
    sql.update("UPDATE sporting_pool SET standings_url = calendar_url WHERE id = ?", pool);
    reliableStart(pool, NOW.minusSeconds(3600));
    previousVerifiedFfvbRead(pool, CollectionStageEnum.STANDINGS);
    admitFfvb(CYCLE);
    URI replacement = URI.create("https://www.ffvb.org/synthetic/replacement");
    CatalogObservation.Pool changed =
        new CatalogObservation.Pool(
            "PACK", "N2", "P1", null, null, replacement, replacement, "Synthetic pool");
    Instant observedAt = NOW.plusSeconds(1);
    CatalogObservation catalog =
        new CatalogObservation(
            new MatchObservation.Context(CYCLE, 1, observedAt, null), true, List.of(changed));
    assertThat(ingestion.catalog(SOURCE, catalog).absenceReconciled()).isTrue();
    recordObserved(CYCLE, SOURCE, CollectionStageEnum.DISCOVERY, 1, observedAt);
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    CollectionStore persistence = AopTestUtils.getUltimateTargetObject(store);
    Mockito.clearInvocations(persistence);

    // When / Then
    assertThatThrownBy(() -> admitFfvb(FOLLOW_UP)).isInstanceOf(CollectionConflictException.class);
    Mockito.verify(persistence).attempts(CONTROL, List.of(pool));
    recordObserved(CYCLE, pool, CollectionStageEnum.CALENDAR, 2, observedAt);
    assertThat(admitFfvb(FOLLOW_UP).created()).isTrue();
    Mockito.verify(persistence, Mockito.times(2)).attempts(CONTROL, List.of(pool));
    assertThat(targets(FOLLOW_UP))
        .extracting(CollectionState.Target::kind)
        .containsExactly(CollectionTargetKindEnum.CALENDAR);
    assertThat(collectionWork.targets(FOLLOW_UP, 0, 50).afterFinalScoreStandings())
        .extracting(item -> item.target().poolId())
        .containsExactly(pool);
  }

  @Test
  @DisplayName(
      "Only verified sharing grants a common URL and a contradiction restores individual reads")
  void requiresEvidenceForSharedFfvbCalendars() throws Exception {
    // Given
    createSyntheticDivision();
    String base =
        "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?saison=2026%2F2027&codent=ABCCS";
    URI shared = URI.create(base + "&division=N2&calend=COMPLET");
    URI a = URI.create(base + "&coddiv=N2&poule=A&calend=COMPLET");
    URI b = URI.create(base + "&coddiv=N2&poule=B&calend=COMPLET");
    UUID first = classifiedPool("A", a.toString());
    UUID second = classifiedPool("B", b.toString());
    UUID seed = admitFfvbAt(0);
    recordPhase(
        seed, SOURCE, CollectionStageEnum.DISCOVERY, CollectionPhaseEnum.ACQUISITION, 1, NOW);
    String evidence =
        """
        {"scopeId":"%s","stage":"discovery","phase":"integration","readOrdinal":1,
         "observedAt":"%s","outcome":"success","obtainedCount":2,"sharedPublications":[
          {"poolId":"%s","individualUrl":"%s","sharedUrl":"%s","calendar":"confirmed","standings":"confirmed"},
          {"poolId":"%s","individualUrl":"%s","sharedUrl":"%s","calendar":"confirmed","standings":"confirmed"}]}
        """
            .formatted(SOURCE, NOW, first, a, shared, second, b, shared);
    postResult(seed, evidence.replace("division=N2", "division=OTHER"))
        .andExpect(status().isConflict());
    String unchanged = evidence.replace("confirmed", "not-compared");
    postResult(seed, unchanged).andExpect(status().isOk());
    assertThat(store.ffvbPublications(List.of(SOURCE))).isEmpty();
    recordPhase(
        seed, SOURCE, CollectionStageEnum.DISCOVERY, CollectionPhaseEnum.ACQUISITION, 2, NOW);
    postResult(seed, evidence.replace("\"readOrdinal\":1", "\"readOrdinal\":2"))
        .andExpect(status().isOk());
    assertThat(store.ffvbPublications(List.of(SOURCE))).hasSize(2);
    recordPhase(
        seed, SOURCE, CollectionStageEnum.DISCOVERY, CollectionPhaseEnum.ACQUISITION, 3, NOW);
    postResult(seed, unchanged.replace("\"readOrdinal\":1", "\"readOrdinal\":3"))
        .andExpect(status().isOk());
    recordObserved(seed, SOURCE, CollectionStageEnum.DISCOVERY, 4, NOW);
    assertThat(store.ffvbPublications(List.of(SOURCE))).hasSize(2);
    results.complete(seed, NOW);

    // When
    UUID grouped = admitFfvbAt(1);

    // Then
    assertThat(targets(grouped))
        .filteredOn(t -> t.poolId() != null)
        .hasSize(2)
        .extracting(CollectionState.Target::url)
        .containsOnly(shared.toString());
    recordPhase(
        grouped,
        first,
        CollectionStageEnum.CALENDAR,
        CollectionPhaseEnum.ACQUISITION,
        1,
        clock.instant(),
        CollectionOutcomeEnum.FAILED);
    results.complete(grouped, clock.instant());
    assertThat(store.ffvbPublications(List.of(SOURCE))).hasSize(2);
    UUID retry = admitFfvbAt(2);
    assertThat(targets(retry))
        .filteredOn(t -> t.poolId() != null)
        .hasSize(2)
        .extracting(CollectionState.Target::url)
        .containsOnly(shared.toString());
    results.complete(retry, clock.instant());
    UUID review = admitFfvbAt(361);
    recordPhase(
        review,
        SOURCE,
        CollectionStageEnum.DISCOVERY,
        CollectionPhaseEnum.ACQUISITION,
        1,
        clock.instant());
    String contradicted =
        unchanged
            .replace(NOW.toString(), clock.instant().toString())
            .replace("\"calendar\":\"not-compared\"", "\"calendar\":\"contradicted\"");
    postResult(review, contradicted).andExpect(status().isOk());
    assertThat(store.ffvbPublications(List.of(SOURCE)))
        .hasSize(2)
        .allSatisfy(
            proof -> {
              assertThat(proof.calendar()).isFalse();
              assertThat(proof.standings()).isTrue();
            });
    assertThat(
            sql.queryForObject(
                "SELECT calendar_url FROM sporting_pool WHERE id=?", String.class, first))
        .isEqualTo(a.toString());
  }

  @ParameterizedTest(name = "{0} finished pools")
  @ValueSource(ints = {1, 2})
  @DisplayName("Four due pools share one reserved division without changing catalogue identities")
  void freezesVerifiedDivisionAcrossPoolRoles(int finished) {
    // Given
    createSyntheticDivision();
    String base =
        "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?saison=2026%2F2027&codent=ABCCS";
    List<UUID> pools =
        List.of("2MA", "2MB", "2MC", "2MD").stream()
            .map(code -> classifiedPool(code, base + "&division=N2M"))
            .toList();
    sql.update("UPDATE sporting_pool SET standings_url=calendar_url");
    UUID other = classifiedPool("3MA", base + "&poule=3MA");
    UUID unknown = classifiedPool("2MZ", base + "&poule=2MZ");
    UUID round = classifiedPool("3MB", base + "&poule=3MB&tour=01");
    sql.update(
        "UPDATE sporting_pool SET tour_reference='01', group_reference=reference WHERE id=?",
        round);

    // When
    admitFfvb(CYCLE);
    List<CollectionState.Target> selected = targets(CYCLE);

    // Then
    assertThat(selected)
        .filteredOn(target -> target.poolId() != null && pools.contains(target.poolId()))
        .hasSize(8)
        .allSatisfy(
            target -> {
              assertThat(target.url()).isEqualTo(base + "&division=N2M&calend=COMPLET");
              assertThat(target.competitionReference()).isEqualTo("N2");
              assertThat(target.sourceBindingId()).isEqualTo(SOURCE);
            });
    assertThat(selected)
        .filteredOn(
            target ->
                other.equals(target.poolId())
                    || unknown.equals(target.poolId())
                    || round.equals(target.poolId()))
        .extracting(CollectionState.Target::url)
        .containsExactlyInAnyOrder(
            base + "&poule=3MA&calend=COMPLET",
            base + "&poule=2MZ&calend=COMPLET",
            base + "&poule=3MB&tour=01&calend=COMPLET");
    assertThat(
            sql.queryForObject(
                "SELECT count(*) FROM sporting_pool WHERE calendar_url LIKE '%division=N2M' AND standings_url=calendar_url",
                Integer.class))
        .isEqualTo(4);

    recordObserved(CYCLE, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW.plusSeconds(1));
    for (UUID pool : pools.subList(0, finished)) {
      reliableStart(pool, NOW.minusSeconds(3600));
      recordObserved(CYCLE, pool, CollectionStageEnum.CALENDAR, 2, NOW.plusSeconds(2));
      recordObserved(CYCLE, pool, CollectionStageEnum.STANDINGS, 2, NOW.plusSeconds(2));
    }
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(300));
    assertThatThrownBy(() -> admitFfvb(FOLLOW_UP)).isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName(
      "National publications stay separate from other seasons, organizers and filtered URLs")
  void restrictsDivisionMembership() {
    // Given
    createSyntheticDivision();
    addOtherFfvbSource();
    String base =
        "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?saison=2026%2F2027&codent=ABCCS";
    List<UUID> eligible =
        List.of("3MA", "3MB", "3MC", "3MD", "3ME", "3MF", "3MG", "3MH").stream()
            .map(code -> classifiedPool(code, base + "&poule=" + code + "&calend=COMPLET"))
            .toList();
    String otherSeason = base.replace("2026%2F2027", "2025%2F2026") + "&poule=2MB";
    String regional = base.replace("ABCCS", "OTHER") + "&poule=2MC";
    String filtered = base + "&poule=2MD&journee=01";
    classifiedPool("2MA", base + "&poule=2MA");
    classifiedPool("2MB", otherSeason);
    classifiedPool("OTHER", "2MC", regional);
    classifiedPool("2MD", filtered);
    // When
    admitFfvb(CYCLE);
    List<CollectionState.Target> selected = targets(CYCLE);
    // Then
    assertThat(selected)
        .filteredOn(target -> target.poolId() != null && eligible.contains(target.poolId()))
        .hasSize(8)
        .extracting(CollectionState.Target::url)
        .doesNotHaveDuplicates()
        .allMatch(url -> url.contains("&poule="));
    assertThat(selected)
        .filteredOn(target -> target.poolId() != null && !eligible.contains(target.poolId()))
        .extracting(CollectionState.Target::url)
        .containsExactlyInAnyOrder(
            base + "&poule=2MA&calend=COMPLET",
            otherSeason + "&calend=COMPLET",
            regional + "&calend=COMPLET",
            filtered + "&calend=COMPLET");
  }

  @Test
  @DisplayName("A shared ordinal keeps both pools independent through partial reads and correction")
  void acceptsPerPoolDivisionCorrections() {
    // Given
    createSyntheticDivision();
    String base =
        "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?saison=2026%2F2027&codent=ABCCS";
    UUID first = classifiedPool("2MA", base + "&division=N2M");
    UUID second = classifiedPool("2MB", base + "&division=N2M");
    UUID initial = admitFfvbAt(0);
    UUID match =
        acceptCalendar(initial, first, 1, true, calendarMatch("M1", "12:10"))
            .outcomes()
            .getFirst()
            .resourceId();
    UUID sibling =
        acceptCalendar(initial, second, 1, true, calendarMatch("M2", "12:00"))
            .outcomes()
            .getFirst()
            .resourceId();
    results.complete(initial, NOW);
    // When
    UUID next = admitFfvbAt(5);
    ObservationOutcome.Calendar correction =
        acceptCalendar(next, first, 1, true, calendarMatch("M1", "12:20"));
    ObservationOutcome.Calendar partial = acceptCalendar(next, second, 1, false);
    // Then
    assertThat(targets(next))
        .filteredOn(target -> target.poolId() != null)
        .hasSize(2)
        .extracting(CollectionState.Target::url)
        .containsOnly(base + "&division=N2M&calend=COMPLET");
    assertThat(correction.absenceReconciled()).isTrue();
    assertThat(correction.outcomes().getFirst().resourceId()).isEqualTo(match);
    assertThat(partial.absenceReconciled()).isFalse();
    assertThat(
            sql.queryForObject(
                "SELECT reliable_start FROM sporting_match WHERE id=? AND present",
                Timestamp.class,
                match))
        .isEqualTo(Timestamp.from(NOW.plusSeconds(1200)));
    assertThat(
            sql.queryForObject(
                "SELECT reliable_start FROM sporting_match WHERE id=? AND present",
                Timestamp.class,
                sibling))
        .isEqualTo(Timestamp.from(NOW));
  }

  @Test
  @DisplayName("Only the selected FFVB calendar's own publication grants off-cadence standings")
  void confinesConditionalStandingsToTheFfvbPublication() {
    // Given
    createSyntheticDivision();
    String page = "https://www.ffvb.org/synthetic/shared";
    UUID selected = classifiedPool("A", page + "?calend=RECENT");
    UUID sibling = classifiedPool("B", page);
    UUID separate = classifiedPool("C", "https://www.ffvb.org/synthetic/other");
    for (UUID pool : List.of(selected, sibling, separate)) {
      sql.update("UPDATE sporting_pool SET standings_url = ? WHERE id = ?", page, pool);
      previousVerifiedFfvbRead(pool, CollectionStageEnum.STANDINGS);
    }
    previousVerifiedFfvbRead(sibling, CollectionStageEnum.CALENDAR);

    // When
    admitFfvb(CYCLE);
    CollectionState.TargetPage targets = collectionWork.targets(CYCLE, 0, 50);

    // Then
    assertThat(targets.items())
        .extracting(item -> item.target().scopeId())
        .containsExactlyInAnyOrder(SOURCE, selected, separate);
    assertThat(targets.afterFinalScoreStandings())
        .allSatisfy(item -> assertNoDeadline(item.target()))
        .extracting(item -> item.target().poolId(), item -> item.target().url())
        .containsExactly(tuple(selected, page + "?calend=COMPLET"));
  }

  @ParameterizedTest(name = "calendar due {0}, detail due {1}, standings {2}")
  @CsvSource({"true,false,1", "false,true,1", "false,false,0"})
  @DisplayName("Off-cadence LNV standings are available only for pools with an admitted score read")
  void selectsStandingsForAdmittedScoreRead(boolean calendarDue, boolean detailDue, int expected) {
    // Given
    prepareLnvSource();
    UUID pool = qualifiedLnvPool("A");
    Instant poll = NOW.plus(Duration.ofMinutes(5));
    Mockito.when(clock.instant()).thenReturn(poll);
    lnvMatch(pool, "M1", LNV_MATCH_AT_FIVE);
    previousAttempt(pool, CollectionStageEnum.STANDINGS);
    if (!calendarDue) {
      previousAttempt(pool, CollectionStageEnum.CALENDAR);
    }
    previousAttempt(LNV_MATCH_AT_FIVE, CollectionStageEnum.DETAILS, detailDue ? NOW : poll);

    // When
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    CollectionState.TargetPage page = collectionWork.targets(CYCLE, 0, 50);

    // Then
    assertThat(page.items())
        .noneMatch(item -> item.target().kind() == CollectionTargetKindEnum.STANDINGS);
    assertThat(page.afterFinalScoreStandings())
        .hasSize(expected)
        .allSatisfy(
            item -> {
              assertThat(item.target().kind()).isEqualTo(CollectionTargetKindEnum.STANDINGS);
              assertThat(item.target().poolId()).isEqualTo(pool);
              assertThat(item.target().url()).isEqualTo("https://lnv.example.invalid/standings");
            });
  }

  @Test
  @DisplayName(
      "Spreads hourly details per match while keeping first reads and the exact fast window")
  void schedulesLnvDetailsByMatch() {
    // Given
    prepareLnvSource();
    UUID pool = qualifiedLnvPool("A");
    UUID finalMatch = LNV_MATCH_AT_FIVE;
    UUID newMatch = UUID.fromString("00000000-0000-4000-8000-000000000007");
    UUID fastMatch = UUID.fromString("00000000-0000-4000-8000-000000000008");
    Instant kickoff = NOW.plus(Duration.ofMinutes(70));
    Instant fastStartsAt = kickoff.minus(Duration.ofHours(1));
    Instant fastEndsAt = kickoff.plus(Duration.ofHours(4));
    Instant finalMatchOpportunity = NOW.plus(Duration.ofMinutes(5));
    lnvMatch(pool, "M1", finalMatch);
    lnvMatch(pool, "M2", newMatch);
    lnvMatch(pool, "M3", fastMatch);
    sql.update(
        "UPDATE sporting_match SET result_state='FINAL', home_sets=3, away_sets=1 WHERE id=?",
        finalMatch);
    sql.update(
        "UPDATE sporting_match SET reliable_start=? WHERE id=?",
        Timestamp.from(kickoff),
        fastMatch);
    previousAttempt(finalMatch, CollectionStageEnum.DETAILS);
    previousAttempt(fastMatch, CollectionStageEnum.DETAILS);

    // When / Then
    assertThat(runLnvDetailPassageAt(NOW)).containsExactly(newMatch);
    assertThat(runLnvDetailPassageAt(NOW.plusSeconds(1))).isEmpty();
    assertThat(runLnvDetailPassageAt(finalMatchOpportunity)).containsExactly(finalMatch);
    assertThat(runLnvDetailPassageAt(fastStartsAt.minusSeconds(1))).isEmpty();
    assertThat(runLnvDetailPassageAt(fastStartsAt)).as("at H-1").containsExactly(fastMatch);
    assertThat(runLnvDetailPassageAt(fastStartsAt.plus(Duration.ofMinutes(5))))
        .containsExactlyInAnyOrder(newMatch, fastMatch);
    sql.update(
        "UPDATE sporting_match SET detail_url='https://lnv.example.invalid/updated' WHERE id=?",
        finalMatch);
    assertThat(runLnvDetailPassageAt(finalMatchOpportunity.plus(Duration.ofHours(1))))
        .containsExactlyInAnyOrder(finalMatch, fastMatch);
    assertThat(runLnvDetailPassageAt(fastEndsAt)).as("at H+4").containsExactly(fastMatch);
    assertThat(runLnvDetailPassageAt(fastEndsAt.plus(Duration.ofMinutes(5))))
        .containsExactly(newMatch);
    assertThat(runLnvDetailPassageAt(fastEndsAt.plus(Duration.ofMinutes(10))))
        .containsExactly(fastMatch);
  }

  @ParameterizedTest(name = "after {0} seconds, due {1}")
  @CsvSource({"299,false", "300,true", "899,true", "900,false"})
  @DisplayName("An unsatisfied final result has one short LNV detail opportunity")
  void boundsMissingLnvPointsOpportunity(long elapsedSeconds, boolean due) {
    // Given
    prepareLnvSource();
    UUID match = UUID.fromString("00000000-0000-4000-8000-000000000009");
    lnvMatch(qualifiedLnvPool("A"), "M1", match);
    UUID initial = admitLnvAt(STARTUP, NOW);
    assertThat(
            observeLnvDetail(
                    initial,
                    match,
                    1,
                    NOW,
                    new MatchObservation.Result(ResultStateEnum.FINAL, 3, 1, null),
                    null)
                .finalResultChanged())
        .isTrue();
    results.complete(initial, NOW);

    // When
    Instant poll = NOW.plusSeconds(elapsedSeconds);
    UUID later = admitLnvAt(STARTUP, poll);

    // Then
    assertThat(lnvDetailTargets(later))
        .extracting(CollectionState.Target::matchId, CollectionState.Target::pointsFollowUp)
        .containsExactlyElementsOf(due ? List.of(tuple(match, true)) : List.of());
    results.complete(later, poll);
  }

  @ParameterizedTest(name = "release at {0} seconds, poll at {1} seconds, due {2}")
  @CsvSource({
    "900,900,true",
    "960,961,true",
    "960,1200,true",
    "960,1500,false",
    "1790,1799,true",
    "1790,1800,false"
  })
  @DisplayName(
      "An overrun leaves a single LNV opportunity in the release slots within thirty minutes")
  void boundsLnvPointsOpportunityAfterOverrun(long releaseSeconds, long pollSeconds, boolean due) {
    // Given
    prepareLnvSource();
    UUID match = UUID.fromString("00000000-0000-4000-8000-00000000000b");
    lnvMatch(qualifiedLnvPool("A"), "M1", match);
    UUID primary = admitLnvAt(STARTUP, NOW);
    MatchObservation.Result finalScore =
        new MatchObservation.Result(ResultStateEnum.FINAL, 3, 1, null);
    assertThat(observeLnvDetail(primary, match, 1, NOW, finalScore, null).finalResultChanged())
        .isTrue();
    assertThatThrownBy(() -> admitLnvAt(STARTUP, NOW.plus(Duration.ofMinutes(15))))
        .isInstanceOf(CollectionConflictException.class);

    // When
    results.complete(primary, NOW.plusSeconds(releaseSeconds));
    Instant poll = NOW.plusSeconds(pollSeconds);
    UUID replacement = admitLnvAt(STARTUP, poll);

    // Then
    assertThat(lnvDetailTargets(replacement))
        .extracting(CollectionState.Target::matchId, CollectionState.Target::pointsFollowUp)
        .containsExactlyElementsOf(due ? List.of(tuple(match, true)) : List.of());
    // Complete the replacement without an actual detail attempt to isolate the passage limit.
    results.complete(replacement, poll);
    Instant nextPoll = poll.plus(Duration.ofMinutes(5));
    UUID later = admitLnvAt(STARTUP, nextPoll);
    assertThat(lnvDetailTargets(later)).noneMatch(CollectionState.Target::pointsFollowUp);
    results.complete(later, nextPoll);
  }

  @Test
  @DisplayName(
      "An ordinary read consumes the follow-up after replacement and a correction reopens it")
  void reusesOrdinaryLnvReadAcrossReplacementAndCorrection() {
    // Given
    prepareLnvSource();
    UUID pool = qualifiedLnvPool("A");
    UUID match = LNV_MATCH_AT_FIVE;
    UUID special = UUID.fromString("00000000-0000-4000-8000-000000000008");
    lnvMatch(pool, "M1", match);
    lnvMatch(pool, "M2", special);
    MatchObservation.Result initialScore =
        new MatchObservation.Result(ResultStateEnum.FINAL, 3, 1, null);
    UUID initial = admitLnvAt(STARTUP, NOW);
    assertThat(observeLnvDetail(initial, match, 1, NOW, initialScore, null).finalResultChanged())
        .isTrue();
    MatchObservation.Result forfeit =
        new MatchObservation.Result(ResultStateEnum.FINAL, null, null, "F");
    assertThat(observeLnvDetail(initial, special, 2, NOW, forfeit, null).finalResultChanged())
        .isTrue();
    assertThat(missingSetPointsSince(special)).isNull();

    // When / Then
    runtimes.register(1, REPLACEMENT);
    assertThat(collectionWork.get(initial).state()).isEqualTo(CollectionCycleStateEnum.INTERRUPTED);
    Instant ordinaryReadAt = NOW.plusSeconds(300);
    UUID ordinaryRead = admitLnvAt(REPLACEMENT, ordinaryReadAt);
    assertThat(lnvDetailTargets(ordinaryRead))
        .extracting(CollectionState.Target::matchId, CollectionState.Target::pointsFollowUp)
        .containsExactly(tuple(match, false));
    assertThat(
            observeLnvDetail(
                    ordinaryRead,
                    match,
                    1,
                    ordinaryReadAt,
                    initialScore,
                    List.of(new SetScore(25, 20)))
                .outcome())
        .isEqualTo(ObservationOutcomeEnum.UNCHANGED);
    assertThat(missingSetPointsSince(match)).isEqualTo(Timestamp.from(NOW));
    assertThat(
            sql.queryForObject(
                "SELECT home_sets FROM sporting_match WHERE id=?", Integer.class, match))
        .isEqualTo(3);
    results.complete(ordinaryRead, ordinaryReadAt);

    Instant nextPoll = ordinaryReadAt.plusSeconds(300);
    UUID consumed = admitLnvAt(REPLACEMENT, nextPoll);
    assertThat(lnvDetailTargets(consumed)).isEmpty();
    results.complete(consumed, nextPoll);

    Instant correctedAt = ordinaryReadAt.plus(Duration.ofHours(1));
    UUID correctionRead = admitLnvAt(REPLACEMENT, correctedAt);
    MatchObservation.Result correctedScore =
        new MatchObservation.Result(ResultStateEnum.FINAL, 1, 3, null);
    assertThat(
            observeLnvDetail(correctionRead, match, 1, correctedAt, correctedScore, null)
                .finalResultChanged())
        .isTrue();
    assertThat(missingSetPointsSince(match)).isEqualTo(Timestamp.from(correctedAt));
    results.complete(correctionRead, correctedAt);

    Instant followUpAt = correctedAt.plusSeconds(300);
    UUID followUp = admitLnvAt(REPLACEMENT, followUpAt);
    assertThat(lnvDetailTargets(followUp))
        .extracting(CollectionState.Target::matchId, CollectionState.Target::pointsFollowUp)
        .containsExactly(tuple(match, true));
    List<SetScore> points =
        List.of(
            new SetScore(25, 21), new SetScore(20, 25), new SetScore(20, 25), new SetScore(20, 25));
    assertThat(observeLnvDetail(followUp, match, 1, followUpAt, correctedScore, points).outcome())
        .isEqualTo(ObservationOutcomeEnum.ACCEPTED);
    assertThat(missingSetPointsSince(match)).isNull();
    results.complete(followUp, followUpAt);
    Instant afterCompletion = followUpAt.plusSeconds(300);
    UUID completed = admitLnvAt(REPLACEMENT, afterCompletion);
    assertThat(lnvDetailTargets(completed)).isEmpty();
    results.complete(completed, afterCompletion);
  }

  @Test
  @DisplayName(
      "An LNV detail grant keeps its admitted match and URL while a calendar uses the accepted reference")
  void confinesSportingFollowUpToAdmittedScope() {
    // Given
    prepareLnvSource();
    UUID pool = qualifiedLnvPool("A");
    UUID match = LNV_MATCH_AT_FIVE;
    lnvMatch(pool, "M1", match);
    UUID cycle = admitLnvAt(STARTUP, NOW);
    URI acceptedUrl = URI.create("https://lnv.example.invalid/match/accepted");

    new TransactionTemplate(transactions)
        .executeWithoutResult(
            status -> {
              // When
              AdmittedScope<CollectionState.Target> calendar =
                  cycleAccess.requireTarget(cycle, pool, CollectionTargetKindEnum.CALENDAR);
              AdmittedScope<CollectionState.Target> detail =
                  cycleAccess.requireDetail(cycle, match, pool);

              // Then
              assertThat(cycleAccess.admitSportingFollowUp(calendar, match, pool, acceptedUrl))
                  .isEqualTo(acceptedUrl);
              assertThat(cycleAccess.admitSportingFollowUp(detail, match, pool, acceptedUrl))
                  .isEqualTo(URI.create("https://lnv.example.invalid/match/M1"));
              assertThat(
                      cycleAccess.admitSportingFollowUp(
                          calendar, match, new UUID(0, 900), acceptedUrl))
                  .isNull();
              assertThat(
                      cycleAccess.admitSportingFollowUp(
                          detail, new UUID(0, 901), pool, acceptedUrl))
                  .isNull();
            });
  }

  @Test
  @DisplayName(
      "Later document evidence preserves the sporting attempt and its consumed points opportunity")
  void retainsSportingAttemptAcrossDocumentEvidence() {
    // Given
    prepareLnvSource();
    UUID pool = qualifiedLnvPool("A");
    UUID match = LNV_MATCH_AT_FIVE;
    lnvMatch(pool, "M1", match);
    UUID cycle = admitLnvAt(STARTUP, NOW);
    MatchObservation.Result score = new MatchObservation.Result(ResultStateEnum.FINAL, 3, 1, null);
    observeLnvDetail(cycle, match, 1, NOW, score, null);
    Instant attemptedAt = NOW.plusSeconds(300);
    observeLnvDetail(cycle, match, 2, attemptedAt, score, null);

    // When
    recordPhase(
        cycle,
        match,
        CollectionStageEnum.DETAILS,
        CollectionPhaseEnum.ACQUISITION,
        3,
        attemptedAt.plusSeconds(1));
    results.complete(cycle, attemptedAt.plusSeconds(2));
    UUID next = admitLnvAt(STARTUP, NOW.plusSeconds(600));

    // Then
    assertThat(
            store.result(
                CONTROL, match, CollectionStageEnum.DETAILS, CollectionPhaseEnum.ACQUISITION))
        .hasValueSatisfying(
            result -> {
              assertThat(result.readOrdinal()).isEqualTo(3);
              assertThat(result.lastSportingDetailAttemptAt()).isEqualTo(attemptedAt);
            });
    assertThat(lnvDetailTargets(next)).isEmpty();
  }

  @Test
  @DisplayName(
      "A corrected result removes incompatible retained points without another announcement")
  void replacesRetainedLnvPointsAfterScoreCorrection() {
    // Given
    prepareLnvSource();
    UUID pool = qualifiedLnvPool("A");
    UUID match = LNV_MATCH_AT_FIVE;
    lnvMatch(pool, "M1", match);
    sql.update("UPDATE sporting_match SET local_date=DATE '2026-10-19' WHERE id=?", match);
    UUID follower = new UUID(0, 191);
    sql.update(
        "INSERT INTO account(id,issuer,subject,username,email) VALUES (?, 'https://identity.example.invalid/', 'correction-follower', 'CorrectionFollower', 'correction-follower@example.invalid')",
        follower);
    sql.update(
        "INSERT INTO pool_follow(id,account_id,pool_id) VALUES (?,?,?)",
        new UUID(0, 192),
        follower,
        pool);
    String inbox = "SELECT id FROM notification WHERE account_id=? AND match_id=?";
    String playedSets = "SELECT COUNT(*) FROM sporting_match_set WHERE match_id=?";
    MatchObservation.Result initialScore =
        new MatchObservation.Result(ResultStateEnum.FINAL, 3, 1, null);
    List<SetScore> initialPoints =
        List.of(
            new SetScore(25, 21), new SetScore(25, 21), new SetScore(20, 25), new SetScore(25, 21));
    UUID initial = admitLnvAt(STARTUP, NOW);
    assertThat(
            observeLnvDetail(initial, match, 1, NOW, initialScore, initialPoints)
                .finalResultChanged())
        .isTrue();
    assertThat(sql.queryForObject(playedSets, Long.class, match)).isEqualTo(4L);
    UUID notification = sql.queryForObject(inbox, UUID.class, follower, match);
    assertThat(notification).isNotNull();
    results.complete(initial, NOW);

    // When
    Instant correctionAt = NOW.plus(Duration.ofMinutes(5));
    UUID correctionRead = admitLnvAt(STARTUP, correctionAt);
    MatchObservation.Result correctedScore =
        new MatchObservation.Result(ResultStateEnum.FINAL, 3, 2, null);
    assertThat(
            observeLnvDetail(correctionRead, match, 1, correctionAt, correctedScore, null)
                .finalResultChanged())
        .isTrue();

    // Then
    assertThat(
            sql.queryForMap(
                "SELECT home_sets, away_sets, sets_available FROM sporting_match WHERE id=?",
                match))
        .containsEntry("home_sets", 3)
        .containsEntry("away_sets", 2)
        .containsEntry("sets_available", false);
    assertThat(sql.queryForObject(playedSets, Long.class, match)).isZero();
    assertThat(sql.queryForList(inbox, UUID.class, follower, match)).containsExactly(notification);
    results.complete(correctionRead, correctionAt);

    Instant followUpAt = correctionAt.plus(Duration.ofMinutes(5));
    UUID followUp = admitLnvAt(STARTUP, followUpAt);
    assertThat(lnvDetailTargets(followUp))
        .extracting(CollectionState.Target::matchId, CollectionState.Target::pointsFollowUp)
        .containsExactly(tuple(match, true));
    List<SetScore> correctedPoints =
        List.of(
            new SetScore(25, 21),
            new SetScore(25, 21),
            new SetScore(20, 25),
            new SetScore(20, 25),
            new SetScore(15, 11));
    assertThat(
            observeLnvDetail(followUp, match, 1, followUpAt, correctedScore, correctedPoints)
                .outcome())
        .isEqualTo(ObservationOutcomeEnum.ACCEPTED);
    assertThat(sql.queryForObject(playedSets, Long.class, match)).isEqualTo(5L);
    assertThat(sql.queryForList(inbox, UUID.class, follower, match)).containsExactly(notification);
    results.complete(followUp, followUpAt);
    Instant nextPoll = followUpAt.plus(Duration.ofMinutes(5));
    UUID complete = admitLnvAt(STARTUP, nextPoll);
    assertThat(lnvDetailTargets(complete)).isEmpty();
    results.complete(complete, nextPoll);
  }

  @ParameterizedTest(name = "direct group = {0}, verified sharing = {1}")
  @CsvSource({"none,true", "none,false", "A,true", "A,false", "B,true", "B,false"})
  @DisplayName("A sibling's points qualify a follow-up only through a proven shared publication")
  void sharesPointsEvidenceAcrossVerifiedIndividualCalendars(String direct, boolean shared) {
    // Given
    createSyntheticDivision();
    String base =
        "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?saison=2026%2F2027&codent=ABCCS";
    String a = base + "&coddiv=N2&poule=A&calend=COMPLET";
    String b = base + "&coddiv=N2&poule=B&calend=COMPLET";
    String division = base + "&division=N2&calend=COMPLET";
    UUID first = classifiedPool("A", direct.equals("A") ? division : a);
    UUID second = classifiedPool("B", direct.equals("B") ? division : b);
    if (shared) {
      sql.update(
          """
          INSERT INTO collection_ffvb_publication(source_binding_id, pool_id, individual_url, shared_url)
          SELECT ?, id, calendar_url, ? FROM sporting_pool WHERE id IN (?, ?) AND calendar_url <> ?
          """,
          SOURCE,
          division,
          first,
          second,
          division);
    }
    UUID seed = admitFfvbAt(0);
    CalendarObservation.Match scored = finalWithPoints();
    CalendarObservation.Match pending = finalMatch("M2", 0);
    assertThat(acceptCalendar(seed, first, 1, true, scored).acceptedCount()).isOne();
    assertThat(acceptCalendar(seed, second, 2, true, pending).acceptedCount()).isOne();
    recordObserved(seed, first, CollectionStageEnum.CALENDAR, 1, NOW);
    recordObserved(seed, second, CollectionStageEnum.CALENDAR, 2, NOW);
    results.complete(seed, NOW);
    UUID four = admitFfvbAt(4);
    assertThat(acceptCalendar(four, first, 1, true, scored).unchangedCount()).isOne();
    assertThat(acceptCalendar(four, second, 2, true, pending).unchangedCount()).isOne();
    recordObserved(four, first, CollectionStageEnum.CALENDAR, 1, clock.instant());
    recordObserved(four, second, CollectionStageEnum.CALENDAR, 2, clock.instant());
    results.complete(four, clock.instant());

    // When
    UUID five = admitFfvbAt(5);

    // Then
    assertThat(targets(five))
        .filteredOn(target -> target.kind() == CollectionTargetKindEnum.CALENDAR)
        .extracting(CollectionState.Target::poolId, CollectionState.Target::pointsFollowUp)
        .containsExactlyElementsOf(shared ? List.of(tuple(second, true)) : List.of());
  }

  private CalendarObservation.Match finalWithPoints() {
    TeamCandidate home = new TeamCandidate(null, "Synthetic home", "99990", null);
    TeamCandidate away = new TeamCandidate(null, "Synthetic away", "99991", null);
    MatchObservation.Result score = new MatchObservation.Result(ResultStateEnum.FINAL, 3, 0, null);
    List<SetScore> sets = List.of(new SetScore(25, 20), new SetScore(25, 22), new SetScore(25, 23));
    return new CalendarObservation.Match("M1", home, away, resultFacts(score, sets), null);
  }

  @ParameterizedTest(name = "release {0}s, first poll {1} min, due {2}")
  @CsvSource({"270,6,true", "270,10,true", "1230,21,false", "1230,30,false"})
  @DisplayName("An open passage alone cannot extend the FFVB points window")
  void checksFfvbPointsAfterRelease(long release, long poll, boolean due) {
    // Given
    UUID pool = classifiedPool();
    UUID primary = admitFfvbAt(0);
    CalendarObservation.Match complete = finalWithPoints();
    CalendarObservation.Match incomplete = finalMatch("M2", 0);
    assertThat(acceptCalendar(primary, pool, 1, true, complete, incomplete).acceptedCount())
        .isEqualTo(2);
    recordObserved(primary, pool, CollectionStageEnum.CALENDAR, 1, NOW);
    // A read during the primary covers the +4 check before the +5 points opportunity opens.
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(240));
    assertThat(acceptCalendar(primary, pool, 2, true, complete, incomplete).unchangedCount())
        .isEqualTo(2);
    recordObserved(primary, pool, CollectionStageEnum.CALENDAR, 2, clock.instant());
    results.complete(primary, NOW.plusSeconds(release));

    // When
    UUID replacement = admitFfvbAt(poll);

    // Then
    assertThat(targets(replacement))
        .filteredOn(target -> pool.equals(target.poolId()))
        .extracting(CollectionState.Target::pointsFollowUp)
        .containsExactlyElementsOf(due ? List.of(true) : List.of());
    results.complete(replacement, clock.instant());
    UUID later = admitFfvbAt(25 + poll);
    assertThat(targets(later)).noneMatch(CollectionState.Target::pointsFollowUp);
  }

  @Test
  @DisplayName("A withdrawn FFVB result leaves a qualified publication on ordinary cadence")
  void excludesWithdrawnFfvbMatchFromSetPointsFollowUp() {
    // Given
    UUID pool = classifiedPool();
    UUID seed = admitFfvbAt(0);
    MatchObservation.Result finalScore =
        new MatchObservation.Result(ResultStateEnum.FINAL, 3, 1, null);
    List<SetScore> points =
        List.of(
            new SetScore(25, 21), new SetScore(25, 21), new SetScore(20, 25), new SetScore(25, 21));
    TeamCandidate home = new TeamCandidate(null, "Synthetic home", "99990", null);
    TeamCandidate away = new TeamCandidate(null, "Synthetic away", "99991", null);
    CalendarObservation.Match scored =
        new CalendarObservation.Match("M1", home, away, resultFacts(finalScore, points), null);
    CalendarObservation.Match pending =
        new CalendarObservation.Match("M2", home, away, resultFacts(finalScore, null), null);

    ObservationOutcome.Calendar accepted = acceptCalendar(seed, pool, 1, true, scored, pending);
    assertThat(accepted.acceptedCount()).isEqualTo(2);
    assertThat(accepted.absenceReconciled()).isTrue();

    // When
    assertThat(acceptCalendar(seed, pool, 2, true, scored).absenceReconciled()).isTrue();
    UUID withdrawn = accepted.outcomes().getLast().resourceId();
    assertThat(
            sql.queryForObject(
                "SELECT present FROM sporting_match WHERE id=?", Boolean.class, withdrawn))
        .isFalse();
    assertThat(missingSetPointsSince(withdrawn)).isEqualTo(Timestamp.from(NOW));
    assertThat(
            sql.queryForObject(
                "SELECT sets_available FROM sporting_match WHERE id=?",
                Boolean.class,
                accepted.outcomes().getFirst().resourceId()))
        .isTrue();
    recordObserved(seed, pool, CollectionStageEnum.CALENDAR, 2, NOW);
    results.complete(seed, NOW);

    // Then
    UUID check = admitFfvbAt(4);
    assertThat(dueRoles(check, pool)).containsExactly(CollectionTargetKindEnum.CALENDAR);
    recordObserved(check, pool, CollectionStageEnum.CALENDAR, 1, clock.instant());
    results.complete(check, clock.instant());
    UUID next = admitFfvbAt(5);
    assertThat(calendarWindows(next, pool)).isEmpty();
    results.complete(next, clock.instant());
    UUID ordinary = admitFfvbAt(64);
    assertThat(targets(ordinary))
        .filteredOn(target -> pool.equals(target.scopeId()))
        .extracting(CollectionState.Target::kind, CollectionState.Target::pointsFollowUp)
        .containsExactly(tuple(CollectionTargetKindEnum.CALENDAR, false));
    results.complete(ordinary, clock.instant());
  }

  @Test
  @DisplayName("A withdrawn LNV match can receive ordinary detail without a set-points follow-up")
  void excludesWithdrawnLnvMatchFromSetPointsFollowUp() {
    // Given
    prepareLnvSource();
    UUID pool = qualifiedLnvPool("A");
    UUID withdrawn = UUID.fromString("00000000-0000-4000-8000-000000000009");
    lnvMatch(pool, "M1", withdrawn);
    UUID seed = admitLnvAt(STARTUP, NOW);
    MatchObservation.Result finalScore =
        new MatchObservation.Result(ResultStateEnum.FINAL, 3, 1, null);
    assertThat(observeLnvDetail(seed, withdrawn, 1, NOW, finalScore, null).finalResultChanged())
        .isTrue();
    CalendarObservation.Match sibling =
        new CalendarObservation.Match(
            "M2",
            new TeamCandidate("H", "Home", null, null),
            new TeamCandidate("A", "Away", null, null),
            resultFacts(null, null),
            null);

    // When
    assertThat(acceptCalendar(seed, pool, 2, true, sibling).absenceReconciled()).isTrue();
    assertThat(
            sql.queryForObject(
                "SELECT present FROM sporting_match WHERE id=?", Boolean.class, withdrawn))
        .isFalse();
    assertThat(missingSetPointsSince(withdrawn)).isEqualTo(Timestamp.from(NOW));
    recordObserved(seed, pool, CollectionStageEnum.CALENDAR, 2, NOW);
    results.complete(seed, NOW);

    // Then
    Instant nextPoll = NOW.plus(Duration.ofMinutes(5));
    UUID next = admitLnvAt(STARTUP, nextPoll);
    assertThat(lnvDetailTargets(next)).isEmpty();
    results.complete(next, nextPoll);
    Instant ordinaryPoll = NOW.plus(Duration.ofMinutes(25));
    UUID ordinary = admitLnvAt(STARTUP, ordinaryPoll);
    assertThat(lnvDetailTargets(ordinary))
        .extracting(CollectionState.Target::matchId, CollectionState.Target::pointsFollowUp)
        .containsExactly(tuple(withdrawn, false));
    results.complete(ordinary, ordinaryPoll);
  }

  @Test
  @DisplayName("An FFVB pool with no accepted set points keeps its ordinary cadence")
  void excludesFfvbPoolWithoutQualifiedSetPoints() {
    // Given
    createSyntheticDivision();
    UUID pool =
        classifiedPool("TOTALS", "https://www.ffvb.org/synthetic/without-points?calend=COMPLET");
    assertThat(admitFfvb(CYCLE).created()).isTrue();
    MatchObservation.Context context = new MatchObservation.Context(CYCLE, 1, NOW, null);
    ObservationOrder order = ingestion.begin(pool, context);
    MatchObservation.Result finalScore =
        new MatchObservation.Result(ResultStateEnum.FINAL, 3, 1, null);
    ObservationOutcome accepted =
        ingestion.accept(
            pool,
            context,
            order,
            new CalendarObservation.Match(
                "TOTALS001",
                new TeamCandidate(null, "Synthetic home", "99990", null),
                new TeamCandidate(null, "Synthetic away", "99991", null),
                resultFacts(finalScore, null),
                null));
    assertThat(accepted.finalResultChanged()).isTrue();
    assertThat(missingSetPointsSince(accepted.resourceId())).isEqualTo(Timestamp.from(NOW));
    recordObserved(CYCLE, pool, CollectionStageEnum.CALENDAR, 1, NOW);
    results.complete(CYCLE, NOW);

    // When
    UUID check = admitFfvbAt(4);
    assertThat(dueRoles(check, pool)).containsExactly(CollectionTargetKindEnum.CALENDAR);
    recordObserved(check, pool, CollectionStageEnum.CALENDAR, 1, clock.instant());
    results.complete(check, clock.instant());
    UUID next = admitFfvbAt(5);

    // Then
    assertThat(dueRoles(next, pool)).isEmpty();
    results.complete(next, clock.instant());
  }

  private Timestamp missingSetPointsSince(UUID match) {
    return sql.queryForObject(
        "SELECT missing_set_points_since FROM sporting_match WHERE id=?", Timestamp.class, match);
  }

  /** Persists both the sporting observation and the attempt that consumes its revisit. */
  private ObservationOutcome observeLnvDetail(
      UUID cycle,
      UUID match,
      int ordinal,
      Instant now,
      MatchObservation.Result result,
      List<SetScore> points) {
    ObservationOutcome outcome =
        ingestion.detail(
            new MatchObservation(
                match,
                new MatchObservation.Context(cycle, ordinal, now, null),
                resultFacts(result, points)));
    results.record(
        cycle,
        new RecordCollectionResult(
            match,
            CollectionStageEnum.DETAILS,
            CollectionPhaseEnum.ACQUISITION,
            ordinal,
            now,
            CollectionOutcomeEnum.SUCCESS,
            null,
            null,
            null,
            null,
            now));
    return outcome;
  }

  private MatchObservation.Facts resultFacts(
      MatchObservation.Result result, List<SetScore> points) {
    return new MatchObservation.Facts(
        JsonNullable.undefined(),
        JsonNullable.undefined(),
        null,
        JsonNullable.of(result),
        points == null ? JsonNullable.undefined() : JsonNullable.of(points),
        JsonNullable.undefined(),
        JsonNullable.undefined(),
        JsonNullable.undefined(),
        JsonNullable.undefined(),
        JsonNullable.undefined(),
        JsonNullable.undefined(),
        JsonNullable.undefined());
  }

  private void lnvMatch(UUID pool, String reference, UUID id) {
    UUID match =
        identities
            .identifyMatch(
                pool,
                reference,
                new TeamCandidate("H", "Home", null, null),
                new TeamCandidate("A", "Away", null, null))
            .id();
    sql.update(
        "UPDATE sporting_match SET id=?, detail_url=? WHERE id=?",
        id,
        "https://lnv.example.invalid/match/" + reference,
        match);
  }

  /** One fresh cycle per control revision, including when a replacement uses the same poll time. */
  private UUID admitLnvAt(UUID startup, Instant now) {
    Mockito.when(clock.instant()).thenReturn(now);
    long revision = collectionWork.work(startup).controls().getFirst().revision();
    UUID cycle = new UUID(2, revision);
    assertThat(
            cycles.admit(new StartCycle(cycle, startup, CONTROL, null, revision, null)).created())
        .isTrue();
    return cycle;
  }

  private List<CollectionState.Target> lnvDetailTargets(UUID cycle) {
    return targets(cycle).stream()
        .filter(target -> target.kind() == CollectionTargetKindEnum.DETAILS)
        .toList();
  }

  /** Finishes a real passage with successful acquisitions so the next poll sees their attempts. */
  private List<UUID> runLnvDetailPassageAt(Instant now) {
    UUID cycle = admitLnvAt(STARTUP, now);
    List<UUID> details =
        lnvDetailTargets(cycle).stream().map(CollectionState.Target::scopeId).toList();
    long ordinal = 0;
    for (UUID match : details) {
      recordPhase(
          cycle,
          match,
          CollectionStageEnum.DETAILS,
          CollectionPhaseEnum.ACQUISITION,
          ++ordinal,
          now);
    }
    results.complete(cycle, now);
    return details;
  }

  /** The last verified page start survives without relying on a current integration row. */
  private void previousVerifiedFfvbRead(UUID scope, CollectionStageEnum stage) {
    previousVerifiedFfvbRead(scope, stage, NOW);
  }

  private void previousVerifiedFfvbRead(UUID scope, CollectionStageEnum stage, Instant observedAt) {
    previousAttempt(scope, stage, observedAt);
    sql.update(
        """
        UPDATE collection_result SET last_verified_start = last_attempt_at
        WHERE control_id = ? AND scope_id = ? AND stage = ? AND phase = 'ACQUISITION'
        """,
        CONTROL,
        scope,
        stage.name());
  }

  /** Records an actual attempt in the current slot so this role is outside its next cadence. */
  private void previousAttempt(UUID scope, CollectionStageEnum stage) {
    previousAttempt(scope, stage, NOW);
  }

  private void previousAttempt(UUID scope, CollectionStageEnum stage, Instant observedAt) {
    sql.update(
        "INSERT INTO collection_result(control_id,scope_id,stage,phase,last_attempt_at,cycle_order,read_ordinal,outcome) VALUES (?,?,?,'ACQUISITION',?,nextval('collection_cycle_order'),1,'SUCCESS')",
        CONTROL,
        scope,
        stage.name(),
        Timestamp.from(observedAt));
  }

  @Test
  @DisplayName("Freezes ordered due LNV details across bounded acquisition pages")
  void freezesLnvDetailsAcrossAcquisitionPages() {
    // Given
    prepareLnvSource();
    UUID firstPool = qualifiedLnvPool("A");
    UUID fastPool = qualifiedLnvPool("B");
    UUID offCadencePool = qualifiedLnvPool("C");
    UUID seedMatch = lnvMatch(firstPool);
    UUID firstMatch = UUID.fromString("00000000-0000-4000-8000-000000002606");
    UUID fastMatch = UUID.fromString("00000000-0000-4000-8000-000000002607");
    UUID sameSlotMatch = UUID.fromString("00000000-0000-4000-8000-000000002608");
    Instant admittedAt = NOW.plusSeconds(300);
    Instant fastStart = admittedAt.plusSeconds(3600);
    Mockito.when(clock.instant()).thenReturn(admittedAt);
    sql.update(
        """
        INSERT INTO sporting_match(id, pool_id, reference, home_team_id, away_team_id, detail_url)
        SELECT ('00000000-0000-4000-8000-' || lpad((2000 + n)::text, 12, '0'))::uuid,
               CASE n % 3 WHEN 0 THEN seed.pool_id WHEN 1 THEN ? ELSE ? END,
               'D' || n, seed.home_team_id, seed.away_team_id, 'https://lnv.example.invalid/match/' || n
        FROM sporting_match seed CROSS JOIN generate_series(1, 609) n
        WHERE seed.id = ?
        """,
        fastPool, offCadencePool, seedMatch);
    sql.update(
        "UPDATE sporting_match SET reliable_start = ? WHERE id IN (?, ?)",
        Timestamp.from(fastStart),
        fastMatch,
        sameSlotMatch);
    sql.update(
        """
        INSERT INTO collection_result(control_id, scope_id, stage, phase, last_attempt_at,
                                      last_success_at, cycle_order, read_ordinal, outcome)
        SELECT ?, id, 'DETAILS', 'ACQUISITION',
               CASE WHEN id = ? THEN CAST(? AS timestamptz) ELSE ? END, ?, 1, 1, 'SUCCESS'
        FROM sporting_match WHERE detail_url IS NOT NULL AND id <> ?
        """,
        CONTROL,
        fastMatch,
        Timestamp.from(NOW),
        Timestamp.from(admittedAt),
        Timestamp.from(NOW),
        firstMatch);
    sql.update(
        """
        INSERT INTO collection_result(control_id, scope_id, stage, phase, last_attempt_at,
                                      cycle_order, read_ordinal, outcome)
        SELECT ?, p.id, stage, 'ACQUISITION', ?, 1, 1, 'SUCCESS'
        FROM sporting_pool p CROSS JOIN (VALUES ('CALENDAR'), ('STANDINGS')) cadence(stage)
        """,
        CONTROL,
        Timestamp.from(admittedAt));
    previousAttempt(SOURCE, CollectionStageEnum.DISCOVERY);

    // When
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    sql.update(
        "UPDATE sporting_match SET detail_url = NULL, reliable_start = NULL WHERE id = ?",
        fastMatch);
    CollectionState.TargetPage page = collectionWork.targets(CYCLE, 0, 50);

    // Then
    assertThat(page.hasNext()).isFalse();
    assertThat(page.items())
        .extracting(CollectionState.ServedTarget::target)
        .allSatisfy(
            target -> {
              assertThat(target.kind()).isEqualTo(CollectionTargetKindEnum.DETAILS);
              assertThat(target.matchId()).isEqualTo(target.scopeId());
              assertThat(target.sourceBindingId()).isEqualTo(SOURCE);
              assertThat(target.divisionId()).isEqualTo(DIVISION);
            })
        .extracting(
            CollectionState.Target::scopeId,
            CollectionState.Target::poolId,
            CollectionState.Target::nativeMatchReference,
            CollectionState.Target::url,
            CollectionState.Target::lastAttemptAt,
            CollectionState.Target::lastSuccessAt,
            CollectionState.Target::fastWindowEndsAt)
        .containsExactly(
            tuple(
                firstMatch,
                firstPool,
                "D606",
                "https://lnv.example.invalid/match/606",
                null,
                null,
                null),
            tuple(
                fastMatch,
                fastPool,
                "D607",
                "https://lnv.example.invalid/match/607",
                NOW,
                NOW,
                fastStart.plusSeconds(14400)));
    assertThat(page.afterFinalScoreStandings())
        .extracting(CollectionState.ServedTarget::target)
        .allSatisfy(
            target -> assertThat(target.kind()).isEqualTo(CollectionTargetKindEnum.STANDINGS))
        .extracting(CollectionState.Target::poolId)
        .containsExactlyInAnyOrder(firstPool, fastPool);
  }

  private void prepareLnvSource() {
    sql.update("UPDATE collection_control SET family='LNV' WHERE id=?", CONTROL);
    sql.update(
        "UPDATE collection_source_binding SET provider='LNV', organizer_reference='LM', accepted_url='https://lnv.example.invalid/source' WHERE id=?",
        SOURCE);
    createSyntheticDivision();
  }

  private UUID qualifiedLnvPool(String group) {
    UUID pool =
        identities
            .createPool(
                new PoolKey(CollectionProviderEnum.LNV, season, "LM", "LM", null, "7", group),
                "LM",
                "Synthetic group",
                new SportingClassification(DIVISION, SportFormatEnum._6X6, SportGenderEnum.MALE))
            .id();
    sql.update(
        "UPDATE sporting_pool SET setting_division_id=?, setting_format='_6X6', setting_gender='MALE', calendar_url='https://lnv.example.invalid/calendar', standings_url='https://lnv.example.invalid/standings' WHERE id=?",
        DIVISION,
        pool);
    return pool;
  }

  private UUID lnvMatch(UUID pool) {
    return identities
        .identifyMatch(
            pool,
            "M1",
            new TeamCandidate("H", "Home", null, null),
            new TeamCandidate("A", "Away", null, null))
        .id();
  }

  @Test
  @DisplayName("An FFVB overrun keeps hourly monitoring anchored to the observed minute")
  void retainsObservedReadAfterOverrun() {
    // Given
    UUID pool = classifiedPool();
    Instant observedAt = Instant.parse("2026-10-19T10:00:01Z");
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    Mockito.when(clock.instant()).thenReturn(observedAt);
    reliableStart(pool, observedAt.plus(Duration.ofHours(5)));
    recordObserved(CYCLE, pool, CollectionStageEnum.CALENDAR, 1, observedAt);
    recordObserved(CYCLE, SOURCE, CollectionStageEnum.DISCOVERY, 2, observedAt);
    Instant completedAt = Instant.parse("2026-10-19T10:15:01Z");
    Mockito.when(clock.instant()).thenReturn(completedAt);
    results.complete(CYCLE, completedAt);
    Instant skippedPollAt = Instant.parse("2026-10-19T10:20:00Z");
    Mockito.when(clock.instant()).thenReturn(skippedPollAt);
    UUID skippedCycle = UUID.fromString("00000000-0000-4000-8000-000000000181");
    long revision = collectionWork.work(STARTUP).controls().getFirst().revision();
    cycles.admit(new StartCycle(skippedCycle, STARTUP, CONTROL, null, revision, null));
    CollectionState.TargetPage skippedTargets = collectionWork.targets(skippedCycle, 0, 50);
    Instant skippedCompletedAt = skippedPollAt.plusSeconds(1);
    Mockito.when(clock.instant()).thenReturn(skippedCompletedAt);
    results.complete(skippedCycle, skippedCompletedAt);
    Mockito.when(clock.instant()).thenReturn(Instant.parse("2026-10-19T11:00:01Z"));
    UUID nextCycle = UUID.fromString("00000000-0000-4000-8000-000000000182");
    revision = collectionWork.work(STARTUP).controls().getFirst().revision();

    // When
    cycles.admit(new StartCycle(nextCycle, STARTUP, CONTROL, null, revision, null));

    // Then
    assertThat(skippedTargets.items()).isEmpty();
    CollectionState.TargetPage targets = collectionWork.targets(nextCycle, 0, 50);
    assertThat(targets.items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.target().scopeId()).isEqualTo(pool);
              assertThat(item.target().lastAttemptAt()).isEqualTo(observedAt);
            });
  }

  @Test
  @DisplayName("Reads changed permitted locality when serving a frozen geocoding target")
  void resolvesCurrentLocality() {
    // Given
    UUID club = UUID.fromString("00000000-0000-4000-8000-000000000156");
    sql.update(
        "UPDATE collection_control SET season_id = NULL, family = 'GEOCODING' WHERE id = ?",
        CONTROL);
    sql.update(
        "INSERT INTO sporting_club(id,provider,reference,municipality,postal_code,locality_revision) VALUES (?,'FFVB','000042','Paris','75001',1)",
        club);
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));

    // When
    sql.update(
        "UPDATE sporting_club SET municipality = 'Lyon', postal_code = '69001', locality_revision = 2 WHERE id = ?",
        club);

    // Then
    assertThat(collectionWork.targets(CYCLE, 0, 50).items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.municipality()).isEqualTo("Lyon");
              assertThat(item.localityRevision()).isEqualTo("2");
            });
    sql.update(
        "UPDATE sporting_club SET municipality_restricted = TRUE, locality_revision = 3 WHERE id = ?",
        club);
    assertThat(collectionWork.targets(CYCLE, 0, 50).items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.municipality()).isNull();
              assertThat(item.postalCode()).isNull();
              assertThat(item.localityRevision()).isEqualTo("3");
            });
  }

  @Test
  @DisplayName("Serving a larger geocoding page does not add one SQL read per club")
  void readsLocalitiesAsOneBatch() {
    // Given
    List<UUID> clubs =
        List.of(
            UUID.fromString("00000000-0000-4000-8000-000000000160"),
            UUID.fromString("00000000-0000-4000-8000-000000000161"),
            UUID.fromString("00000000-0000-4000-8000-000000000162"));
    sql.update(
        "UPDATE collection_control SET season_id = NULL, family = 'GEOCODING' WHERE id = ?",
        CONTROL);
    for (UUID club : clubs) {
      sql.update(
          "INSERT INTO sporting_club(id,provider,reference,municipality,postal_code,locality_revision) VALUES (?,'FFVB',?,'Paris','75001',1)",
          club,
          club.toString());
    }
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean enabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long before = statistics.getPrepareStatementCount();
      collectionWork.targets(CYCLE, 0, 1);
      long singleTargetReads = statistics.getPrepareStatementCount() - before;
      before = statistics.getPrepareStatementCount();

      // When
      CollectionState.TargetPage page = collectionWork.targets(CYCLE, 0, 200);
      long pageReads = statistics.getPrepareStatementCount() - before;

      // Then
      assertThat(page.items())
          .extracting(item -> item.target().clubId())
          .containsExactlyElementsOf(clubs);
      assertThat(page.items())
          .allSatisfy(
              item -> {
                assertThat(item.municipality()).isEqualTo("Paris");
                assertThat(item.localityRevision()).isEqualTo("1");
              });
      assertThat(pageReads).isEqualTo(singleTargetReads);
    } finally {
      statistics.setStatisticsEnabled(enabled);
    }
  }

  @Test
  @DisplayName("Inserts new frozen targets without reading each assigned key first")
  void insertsNewTargetsWithoutExistenceReads() {
    // Given
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    List<UUID> scopes =
        List.of(
            UUID.fromString("00000000-0000-4000-8000-000000000163"),
            UUID.fromString("00000000-0000-4000-8000-000000000164"),
            UUID.fromString("00000000-0000-4000-8000-000000000165"));
    List<CollectionState.Target> targets =
        scopes.stream()
            .map(
                scope ->
                    CollectionState.Target.builder()
                        .scopeId(scope)
                        .kind(CollectionTargetKindEnum.CALENDAR)
                        .poolId(scope)
                        .url("https://www.ffvb.org/calendar")
                        .build())
            .toList();
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean enabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long before = statistics.getPrepareStatementCount();

      // When
      new TransactionTemplate(transactions)
          .executeWithoutResult(status -> store.addTargets(CYCLE, targets));
      long statements = statistics.getPrepareStatementCount() - before;

      // Then
      assertThat(statements).isOne();
      assertThat(collectionWork.targets(CYCLE, 0, 50).items())
          .filteredOn(item -> item.target().kind() == CollectionTargetKindEnum.CALENDAR)
          .extracting(item -> item.target().scopeId())
          .containsExactlyElementsOf(scopes);
    } finally {
      statistics.setStatisticsEnabled(enabled);
    }
  }

  @ParameterizedTest
  @EnumSource(
      value = CollectionFamilyEnum.class,
      names = {"CLUB_SHEETS", "GEOCODING"})
  @DisplayName("Concurrent club creation before the page boundary preserves the admitted selection")
  void preservesClubsAcrossConcurrentCreation(CollectionFamilyEnum family) {
    // Given
    sql.update(
        "UPDATE collection_control SET season_id = NULL, family = ? WHERE id = ?",
        family.name(),
        CONTROL);
    sql.update(
        "INSERT INTO sporting_club(id, provider, reference, municipality) SELECT ('00000000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid, 'FFVB', n::text, 'Paris' FROM generate_series(1000, 1200) n");
    List<UUID> initialClubs =
        sql.queryForList("SELECT id FROM sporting_club ORDER BY id", UUID.class);
    AtomicBoolean changed = new AtomicBoolean();
    TransactionTemplate independent = new TransactionTemplate(transactions);
    independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    // Configure Mockito without entering transaction advice; application actions retain their
    // proxy.
    CollectionStore persistence = AopTestUtils.getUltimateTargetObject(store);
    Mockito.doAnswer(
            invocation -> {
              Object result = invocation.callRealMethod();
              if (changed.compareAndSet(false, true)) {
                independent.executeWithoutResult(
                    status ->
                        sql.update(
                            "INSERT INTO sporting_club(id, provider, reference, municipality) VALUES ('00000000-0000-4000-8000-000000000999', 'FFVB', '999', 'Paris')"));
              }
              return result;
            })
        .when(persistence)
        .addTargets(Mockito.eq(CYCLE), Mockito.anyList());

    // When
    Admission admission = cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));

    // Then
    assertThat(admission.created()).isTrue();
    assertThat(
            sql.queryForList(
                "SELECT scope_id FROM collection_target WHERE cycle_id = ? ORDER BY scope_id",
                UUID.class,
                CYCLE))
        .containsExactlyElementsOf(initialClubs);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_club", Long.class)).isEqualTo(202);
  }

  @ParameterizedTest(name = "activate division {0}")
  @ValueSource(booleans = {true, false})
  @DisplayName("Division changes preserve pool identities and bindings across organizer pages")
  void preservesPoolsAcrossDivisionActivity(boolean activate) {
    // Given
    UUID otherSource = addOtherFfvbSource();
    UUID changingDivision = UUID.fromString("00000000-0000-4000-8000-000000000176");
    createSyntheticDivision();
    sql.update(
        "INSERT INTO sporting_division(id, name, active, color) VALUES (?, 'Changing division', ?, '#112233')",
        changingDivision,
        !activate);
    sql.update(
        """
        INSERT INTO sporting_pack(id, season_id, provider, organizer_reference, reference)
        SELECT gen_random_uuid(), season_id, provider, organizer_reference, 'PACK'
        FROM collection_source_binding
        """);
    // Interleave both organizers across the 200-pool boundary.
    sql.update(
        """
        INSERT INTO sporting_pool(id, season_id, pack_id, provider, organizer_reference,
          competition_reference, reference, source_name, setting_division_id, setting_format,
          setting_gender, calendar_url)
        SELECT ('00000000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid,
          season_id, id, provider, organizer_reference, 'N2', n::text, 'Synthetic pool',
          ?, '_6X6', 'MALE', 'https://www.ffvb.org/calendar'
        FROM generate_series(1000, 1200) n
        JOIN sporting_pack ON organizer_reference = CASE WHEN n % 2 = 0 THEN 'ABCCS' ELSE 'OTHER' END
        """,
        DIVISION);
    sql.update(
        "INSERT INTO sporting_pool(id, season_id, pack_id, provider, organizer_reference, competition_reference, reference, source_name, setting_division_id, setting_format, setting_gender, calendar_url) SELECT '00000000-0000-4000-8000-000000000999', season_id, pack_id, provider, organizer_reference, competition_reference, '999', 'Changing pool', ?, setting_format, setting_gender, calendar_url FROM sporting_pool WHERE id = '00000000-0000-4000-8000-000000001000'",
        changingDivision);
    // Two members of the same official division straddle the page boundary.
    String base =
        "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?saison=2026%2F2027&codent=ABCCS";
    sql.update(
        "UPDATE sporting_pool SET reference='2MA', calendar_url=?, division_id=setting_division_id, format=setting_format, gender=setting_gender WHERE reference='1000'",
        base + "&division=N2M");
    sql.update(
        "UPDATE sporting_pool SET reference='2MB', calendar_url=? WHERE reference='1200'",
        base + "&division=N2M");
    List<Map<String, Object>> initialPools =
        sql.queryForList(
            """
            SELECT p.id AS scope_id, s.id AS source_binding_id
            FROM sporting_pool p
            JOIN collection_source_binding s USING (season_id, provider, organizer_reference)
            JOIN sporting_division d ON d.id = p.setting_division_id
            WHERE d.active ORDER BY p.id
            """);
    AtomicBoolean changed = new AtomicBoolean();
    TransactionTemplate independent = new TransactionTemplate(transactions);
    independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    // Configure Mockito without entering transaction advice; application actions retain their
    // proxy.
    CollectionStore persistence = AopTestUtils.getUltimateTargetObject(store);
    Mockito.doAnswer(
            invocation -> {
              Object result = invocation.callRealMethod();
              List<CollectionState.Target> targets = invocation.getArgument(1);
              if (!targets.isEmpty()
                  && targets.getFirst().kind() == CollectionTargetKindEnum.CALENDAR
                  && changed.compareAndSet(false, true)) {
                independent.executeWithoutResult(
                    status ->
                        sql.update(
                            "UPDATE sporting_division SET active = ? WHERE id = ?",
                            activate,
                            changingDivision));
              }
              return result;
            })
        .when(persistence)
        .addTargets(Mockito.eq(CYCLE), Mockito.anyList());

    // When
    Admission admission = cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));

    // Then
    assertThat(admission.created()).isTrue();
    assertThat(
            sql.queryForList(
                """
                SELECT scope_id, source_binding_id FROM collection_target
                WHERE cycle_id = ? AND kind = 'CALENDAR' ORDER BY scope_id
                """,
                CYCLE))
        .containsExactlyElementsOf(initialPools);
    assertThat(
            sql.queryForList(
                "SELECT url FROM collection_target WHERE cycle_id=? AND pool_reference IN ('2MA','2MB')",
                String.class,
                CYCLE))
        .containsExactly(base + "&division=N2M", base + "&division=N2M");
    assertThat(
            sql.queryForObject(
                "SELECT active FROM sporting_division WHERE id = ?",
                Boolean.class,
                changingDivision))
        .isEqualTo(activate);

    // One finished role on page one cannot release the page still owned on page two.
    UUID first = UUID.fromString("00000000-0000-4000-8000-000000001000");
    UUID last = UUID.fromString("00000000-0000-4000-8000-000000001200");
    reliableStart(first, NOW.minusSeconds(3600));
    recordObserved(CYCLE, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW);
    recordObserved(CYCLE, otherSource, CollectionStageEnum.DISCOVERY, 2, NOW);
    recordObserved(CYCLE, first, CollectionStageEnum.CALENDAR, 3, NOW);
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(240));
    assertThatThrownBy(() -> admitFfvb(FOLLOW_UP)).isInstanceOf(CollectionConflictException.class);
    recordObserved(CYCLE, last, CollectionStageEnum.CALENDAR, 3, NOW);
    assertThat(admitFfvb(FOLLOW_UP).created()).isTrue();
    assertThat(targets(FOLLOW_UP))
        .extracting(CollectionState.Target::scopeId)
        .containsExactly(first);
  }

  @Test
  @DisplayName("Reads pending selections without one SQL query per control")
  void readsControlSelectionsTogether() {
    // Given
    UUID otherControl = UUID.fromString("00000000-0000-4000-8000-000000000166");
    UUID seasonless = UUID.fromString("00000000-0000-4000-8000-000000000167");
    sql.update(
        "INSERT INTO collection_request_source(control_id, source_binding_id) VALUES (?, ?)",
        CONTROL,
        SOURCE);
    sql.update(
        "INSERT INTO collection_request_scope(control_id, scope_id) VALUES (?, ?)",
        CONTROL,
        SOURCE);
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean enabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long before = statistics.getPrepareStatementCount();
      transaction.execute(status -> store.controls());
      long singleControlReads = statistics.getPrepareStatementCount() - before;
      sql.update(
          "INSERT INTO collection_control(id, season_id, family, enabled) VALUES (?, ?, 'LNV', FALSE), (?, NULL, 'GEOCODING', FALSE)",
          otherControl,
          season,
          seasonless);
      before = statistics.getPrepareStatementCount();

      // When
      List<CollectionState.Control> controls = transaction.execute(status -> store.controls());
      long listReads = statistics.getPrepareStatementCount() - before;

      // Then
      assertThat(controls)
          .extracting(CollectionState.Control::id)
          .containsExactly(CONTROL, otherControl, seasonless);
      assertThat(controls.getFirst().sourceBindingIds()).containsExactly(SOURCE);
      assertThat(controls.getFirst().scopeIds()).containsExactly(SOURCE);
      assertThat(controls.getLast().sourceBindingIds()).isEmpty();
      assertThat(controls.getLast().scopeIds()).isEmpty();
      assertThat(listReads).isEqualTo(singleControlReads);
    } finally {
      statistics.setStatisticsEnabled(enabled);
    }
  }

  @Test
  @DisplayName("Polling reads current cycle states together without reviving old work")
  void readsWorkCyclesTogether() {
    // Given
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    UUID completedControl = UUID.fromString("00000000-0000-4000-8000-000000000168");
    UUID interruptedControl = UUID.fromString("00000000-0000-4000-8000-000000000169");
    UUID completedCycle = UUID.fromString("00000000-0000-4000-8000-000000000170");
    UUID interruptedCycle = UUID.fromString("00000000-0000-4000-8000-000000000171");
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean enabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long before = statistics.getPrepareStatementCount();
      collectionWork.work(STARTUP);
      long singleCycleReads = statistics.getPrepareStatementCount() - before;
      sql.update(
          "INSERT INTO collection_control(id, season_id, family, enabled, current_cycle_id) VALUES (?, ?, 'LNV', FALSE, ?), (?, NULL, 'GEOCODING', FALSE, ?)",
          completedControl,
          season,
          completedCycle,
          interruptedControl,
          interruptedCycle);
      sql.update(
          "INSERT INTO collection_cycle(cycle_order, id, incarnation_id, control_id, started_at, completed_at) VALUES (nextval('collection_cycle_order'), ?, ?, ?, ?, ?), (nextval('collection_cycle_order'), ?, ?, ?, ?, NULL)",
          completedCycle,
          STARTUP,
          completedControl,
          Timestamp.from(NOW),
          Timestamp.from(NOW.plusSeconds(1)),
          interruptedCycle,
          REPLACEMENT,
          interruptedControl,
          Timestamp.from(NOW));
      before = statistics.getPrepareStatementCount();

      // When
      CollectionState.Work work = collectionWork.work(STARTUP);
      long listReads = statistics.getPrepareStatementCount() - before;

      // Then
      assertThat(work.controls())
          .extracting(CollectionState.ControlWork::id)
          .containsExactly(CONTROL, completedControl, interruptedControl);
      assertThat(work.controls())
          .extracting(CollectionState.ControlWork::runningCycleId)
          .containsExactly(CYCLE, null, null);
      assertThat(listReads).isEqualTo(singleCycleReads);
    } finally {
      statistics.setStatisticsEnabled(enabled);
    }
  }

  @Test
  @DisplayName("Polling reads only its current seasonal configuration in one lookup")
  void readsWorkSeasonsTogether() {
    // Given
    UUID preparing = seasons.getOrCreate(2027).id();
    UUID closed = seasons.getOrCreate(2028).id();
    sql.update("UPDATE sporting_season SET collection_state = 'CLOSED' WHERE id = ?", closed);
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean enabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long before = statistics.getPrepareStatementCount();
      collectionWork.work(STARTUP);
      long singleSeasonReads = statistics.getPrepareStatementCount() - before;
      sql.update(
          "INSERT INTO collection_control(id, season_id, family, enabled) VALUES ('00000000-0000-4000-8000-000000000172', ?, 'FFVB', FALSE), ('00000000-0000-4000-8000-000000000173', ?, 'FFVB', FALSE)",
          preparing,
          closed);
      sql.update(
          "INSERT INTO collection_source_binding(id, season_id, provider, organizer_reference, candidate_url, locked, launched, validation_state) VALUES ('00000000-0000-4000-8000-000000000174', ?, 'FFVB', 'LIRA', 'https://www.ffvb.org/candidate', FALSE, FALSE, 'PENDING'), ('00000000-0000-4000-8000-000000000175', ?, 'FFVB', 'LIRA', 'https://www.ffvb.org/candidate', FALSE, FALSE, 'PENDING')",
          preparing,
          closed);
      before = statistics.getPrepareStatementCount();

      // When
      CollectionState.Work work = collectionWork.work(STARTUP);
      long listReads = statistics.getPrepareStatementCount() - before;

      // Then
      assertThat(work.controls())
          .extracting(CollectionState.ControlWork::seasonState)
          .containsExactly(
              CollectionSeasonStateEnum.ACTIVE,
              CollectionSeasonStateEnum.PREPARING,
              CollectionSeasonStateEnum.CLOSED);
      assertThat(work.validations())
          .singleElement()
          .satisfies(candidate -> assertThat(candidate.seasonLabel()).isEqualTo("2027/2028"));
      assertThat(listReads).isEqualTo(singleSeasonReads);
    } finally {
      statistics.setStatisticsEnabled(enabled);
    }
  }

  @Test
  @DisplayName("Admission waits for the lifecycle owner and observes its committed closure")
  void serializesWithClosure() {
    // Given
    StartCycle command = new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null);

    // When
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      Future<?> admission =
          new TransactionTemplate(transactions)
              .execute(
                  status -> {
                    seasons.lockCollectionState(season);
                    sql.update(
                        "UPDATE sporting_season SET collection_state = 'CLOSED' WHERE id = ?",
                        season);
                    return submitBlockedTransaction(worker, () -> cycles.admit(command));
                  });

      // Then
      assertThatThrownBy(() -> admission.get(10, TimeUnit.SECONDS))
          .cause()
          .isInstanceOfSatisfying(
              CollectionConflictException.class,
              conflict -> assertThat(conflict.getType()).isEqualTo("invalid-cycle-context"));
    }
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM collection_cycle", Long.class)).isZero();
  }

  @Test
  @DisplayName("Only one concurrent admission can consume the current control revision")
  void serializesCompetingAdmissions() {
    // Given
    StartCycle first = new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null);
    StartCycle competitor = new StartCycle(COMPETITOR, STARTUP, CONTROL, null, 0, null);

    // When
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      Future<?> second =
          new TransactionTemplate(transactions)
              .execute(
                  status -> {
                    assertThat(cycles.admit(first).created()).isTrue();
                    return submitBlockedTransaction(worker, () -> cycles.admit(competitor));
                  });

      // Then
      assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS))
          .cause()
          .isInstanceOfSatisfying(
              CollectionConflictException.class,
              conflict -> assertThat(conflict.getType()).isEqualTo("stale-revision"));
    }
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM collection_cycle", Long.class))
        .isEqualTo(1);
    assertThat(
            sql.queryForObject(
                "SELECT current_cycle_id FROM collection_control WHERE id = ?",
                UUID.class,
                CONTROL))
        .isEqualTo(CYCLE);
  }

  @Test
  @DisplayName("Rejects an edited candidate revision without admitting validation")
  void rejectsStaleCandidate() {
    // Given
    sql.update(
        "UPDATE collection_source_binding SET revision = 1, locked = FALSE, launched = FALSE, validation_state = 'PENDING' WHERE id = ?",
        SOURCE);

    // When / Then
    assertThatThrownBy(() -> cycles.admit(new StartCycle(CYCLE, STARTUP, null, SOURCE, 0, null)))
        .isInstanceOfSatisfying(
            CollectionConflictException.class,
            conflict -> assertThat(conflict.getType()).isEqualTo("stale-revision"));
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM collection_cycle", Long.class)).isZero();
  }

  @Test
  @DisplayName("Refuses control revision overflow before creating a cycle")
  void refusesControlOverflow() {
    // Given
    sql.update("UPDATE collection_control SET revision = 9007199254740991 WHERE id = ?", CONTROL);

    // When / Then
    assertThatThrownBy(
            () ->
                cycles.admit(
                    new StartCycle(CYCLE, STARTUP, CONTROL, null, 9_007_199_254_740_991L, null)))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM collection_cycle", Long.class)).isZero();
  }

  private void prepareInitialRequest(UUID request) {
    sql.update("UPDATE sporting_season SET collection_state = 'PREPARING' WHERE id = ?", season);
    sql.update(
        "UPDATE collection_source_binding SET locked = FALSE, launched = FALSE WHERE id = ?",
        SOURCE);
    sql.update(
        "UPDATE collection_control SET enabled = FALSE, request_id = ?, requested_mode = 'INITIAL_IMPORT' WHERE id = ?",
        request,
        CONTROL);
    sql.update(
        "INSERT INTO collection_request_source(control_id,source_binding_id) VALUES (?,?)",
        CONTROL,
        SOURCE);
  }

  @Test
  @DisplayName(
      "Initial import consumes only its explicit source selection without enabling periodic work")
  void admitsSelectedInitialImport() {
    // Given
    UUID historicalPool = classifiedPool();
    reliableStart(historicalPool, NOW);
    sql.update("UPDATE sporting_match SET present = FALSE WHERE pool_id = ?", historicalPool);
    sql.update("UPDATE sporting_pool SET catalog_eligible = FALSE WHERE id = ?", historicalPool);
    UUID request = UUID.fromString("00000000-0000-4000-8000-000000000158");
    UUID otherSource = UUID.fromString("00000000-0000-4000-8000-000000000159");
    prepareInitialRequest(request);
    sql.update(
        "INSERT INTO collection_source_binding(id,season_id,provider,organizer_reference,validation_state,locked,launched) VALUES (?,?,'FFVB','OTHER','UNVALIDATED',FALSE,FALSE)",
        otherSource,
        season);

    // When
    Admission admitted = cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, request));

    // Then
    assertThat(admitted.cycle().mode()).isEqualTo(CollectionModeEnum.INITIAL_IMPORT);
    assertThat(collectionWork.targets(CYCLE, 0, 50).items())
        .extracting(item -> item.target().scopeId())
        .containsExactly(historicalPool, SOURCE);
    assertThat(calendarWindows(CYCLE, historicalPool)).containsExactly((Instant) null);
    assertThat(
            sql.queryForObject(
                "SELECT locked FROM collection_source_binding WHERE id = ?", Boolean.class, SOURCE))
        .isTrue();
    assertThat(
            sql.queryForObject(
                "SELECT locked FROM collection_source_binding WHERE id = ?",
                Boolean.class,
                otherSource))
        .isFalse();
    assertThat(
            sql.queryForObject(
                "SELECT enabled FROM collection_control WHERE id = ?", Boolean.class, CONTROL))
        .isFalse();
    assertThat(
            sql.queryForObject(
                "SELECT request_id FROM collection_control WHERE id = ?", UUID.class, CONTROL))
        .isNull();
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM collection_request_source", Long.class))
        .isZero();
  }

  @Test
  @DisplayName("Inactive divisions cannot authorize a sporting target even with a qualified URL")
  void excludesInactiveDivision() {
    // Given
    classifiedPool();
    sql.update("UPDATE sporting_division SET active = FALSE WHERE id = ?", DIVISION);

    // When
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));

    // Then
    assertThat(collectionWork.targets(CYCLE, 0, 50).items())
        .singleElement()
        .satisfies(item -> assertThat(item.target().scopeId()).isEqualTo(SOURCE));
  }

  /**
   * Creates an actual F02 pool, then supplies the current acquisition setting and qualified URL.
   *
   * @return persisted pool eligible for the scenario's acquisition selection
   */
  private UUID classifiedPool() {
    createSyntheticDivision();
    return classifiedPool("P1", "https://www.ffvb.org/calendar");
  }

  private void createSyntheticDivision() {
    sql.update(
        "INSERT INTO sporting_division(id,name,active,color) VALUES (?,'Synthetic division',TRUE,'#112233')",
        DIVISION);
  }

  private UUID classifiedPool(String poolReference, String calendarUrl) {
    return classifiedPool("ABCCS", poolReference, calendarUrl);
  }

  private UUID classifiedPool(String organizer, String poolReference, String calendarUrl) {
    PoolKey key =
        new PoolKey(
            CollectionProviderEnum.FFVB, season, organizer, "N2", null, null, poolReference);
    UUID pool =
        identities
            .createPool(
                key,
                "PACK",
                "Synthetic pool",
                new SportingClassification(DIVISION, SportFormatEnum._6X6, SportGenderEnum.MALE))
            .id();
    sql.update(
        "UPDATE sporting_pool SET setting_division_id = ?, setting_format = '_6X6', setting_gender = 'MALE', calendar_url = ? WHERE id = ?",
        DIVISION,
        calendarUrl,
        pool);
    return pool;
  }

  @Test
  @DisplayName("Admits one cycle with frozen source context before returning it")
  void admitsCurrentCycle() {
    // Given
    StartCycle command = new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null);

    // When
    Admission admitted = cycles.admit(command);
    sql.update(
        "UPDATE collection_source_binding SET accepted_url = 'https://www.ffvb.org/changed' WHERE id = ?",
        SOURCE);

    // Then
    assertThat(admitted.created()).isTrue();
    assertThat(admitted.cycle().cycleOrder()).isPositive();
    assertThat(collectionWork.targets(CYCLE, 0, 50).items())
        .singleElement()
        .satisfies(
            target -> {
              assertThat(target.target().scopeId()).isEqualTo(SOURCE);
              assertThat(target.target().url()).isEqualTo("https://www.ffvb.org/source");
            });
    assertThat(cycles.admit(command).created()).isFalse();
    assertThatThrownBy(
            () -> cycles.admit(new StartCycle(COMPETITOR, STARTUP, CONTROL, null, 1, null)))
        .isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName("Records preparation only after the ordinary admission transaction completes")
  void timesOrdinaryAdmissionThroughCommit() {
    // Given
    StartCycle command = new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null);
    long acquired = ffvbAdmissionCount(GUARD_ACQUISITION, "success");
    long prepared = ffvbAdmissionCount(TARGET_PREPARATION, "success");
    long selected = ffvbAdmissionCount(TARGET_SELECTION, "success");
    long completed = ffvbAdmissionCount(TRANSACTION_COMPLETION, "success");

    // When
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            status -> {
              assertThat(cycles.admit(command).created()).isTrue();
              assertThat(ffvbAdmissionCount(GUARD_ACQUISITION, "success")).isEqualTo(acquired + 1);
              assertThat(ffvbAdmissionCount(TARGET_PREPARATION, "success")).isEqualTo(prepared);
              assertThat(ffvbAdmissionCount(TRANSACTION_COMPLETION, "success"))
                  .isEqualTo(completed);
            });

    // Then
    assertThat(ffvbAdmissionCount(TARGET_PREPARATION, "success")).isEqualTo(prepared + 1);
    assertThat(ffvbAdmissionCount(TARGET_SELECTION, "success")).isEqualTo(selected + 1);
    assertThat(ffvbAdmissionCount(TRANSACTION_COMPLETION, "success")).isEqualTo(completed + 1);
    assertThat(
            meters
                .get("collection.admission.duration")
                .tags(
                    "phase",
                    TARGET_PREPARATION,
                    "family",
                    CollectionFamilyEnum.FFVB.getValue(),
                    "outcome",
                    "success")
                .timer()
                .totalTime(TimeUnit.NANOSECONDS))
        .isPositive();

    long replayed =
        admissionCount("phase", GUARD_ACQUISITION, "family", "unknown", "outcome", "success");
    long preparations = admissionCount("phase", TARGET_PREPARATION);
    long selections = admissionCount("phase", TARGET_SELECTION);
    long completions = admissionCount("phase", TRANSACTION_COMPLETION);
    assertThat(cycles.admit(command).created()).isFalse();
    assertThat(
            admissionCount("phase", GUARD_ACQUISITION, "family", "unknown", "outcome", "success"))
        .isEqualTo(replayed + 1);
    assertThat(admissionCount("phase", TARGET_PREPARATION)).isEqualTo(preparations);
    assertThat(admissionCount("phase", TARGET_SELECTION)).isEqualTo(selections);
    assertThat(admissionCount("phase", TRANSACTION_COMPLETION)).isEqualTo(completions);
  }

  @Test
  @DisplayName("Records target preparation as failed when admission rolls back")
  void timesRolledBackAdmission() {
    // Given
    StartCycle command = new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null);
    long prepared = ffvbAdmissionCount(TARGET_PREPARATION, "success");
    long failed = ffvbAdmissionCount(TARGET_PREPARATION, "failed");
    long selected = ffvbAdmissionCount(TARGET_SELECTION, "success");
    long completed = ffvbAdmissionCount(TRANSACTION_COMPLETION, "success");
    long failedCompletions = ffvbAdmissionCount(TRANSACTION_COMPLETION, "failed");

    // When
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            status -> {
              assertThat(cycles.admit(command).created()).isTrue();
              status.setRollbackOnly();
            });

    // Then
    assertThat(ffvbAdmissionCount(TARGET_PREPARATION, "success")).isEqualTo(prepared);
    assertThat(ffvbAdmissionCount(TARGET_PREPARATION, "failed")).isEqualTo(failed + 1);
    assertThat(ffvbAdmissionCount(TARGET_SELECTION, "success")).isEqualTo(selected + 1);
    assertThat(ffvbAdmissionCount(TRANSACTION_COMPLETION, "success")).isEqualTo(completed);
    assertThat(ffvbAdmissionCount(TRANSACTION_COMPLETION, "failed"))
        .isEqualTo(failedCompletions + 1);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM collection_cycle", Long.class)).isZero();
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  @DisplayName("Records a PostgreSQL guard timeout and its opt-in route diagnostic")
  void timesGuardTimeoutWithoutPreparation(CapturedOutput output) {
    StartCycle command = new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null);
    long failed = ffvbAdmissionCount(GUARD_ACQUISITION, "failed");
    long preparations = admissionCount("phase", TARGET_PREPARATION);
    long selections = admissionCount("phase", TARGET_SELECTION);
    long completions = admissionCount("phase", TRANSACTION_COMPLETION);

    Logger logger = (Logger) LoggerFactory.getLogger("blockout.collection.control.lock");
    Level previousLevel = logger.getLevel();
    assertThat(previousLevel).isEqualTo(Level.OFF);
    MockHttpServletRequest request =
        new MockHttpServletRequest("POST", "/synthetic/ingestion/collection-cycles");
    request.setAttribute(
        HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/ingestion/collection-cycles");
    var previousRequest = RequestContextHolder.getRequestAttributes();
    logger.setLevel(Level.INFO);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    try {
      new TransactionTemplate(transactions)
          .executeWithoutResult(
              status -> {
                store.lockControl(CONTROL);
                assertThatThrownBy(() -> independently(() -> cycles.admit(command)))
                    .rootCause()
                    .isInstanceOfSatisfying(
                        SQLException.class,
                        failure -> assertThat(failure.getSQLState()).isEqualTo("55P03"));
              });
    } finally {
      RequestContextHolder.setRequestAttributes(previousRequest);
      logger.setLevel(previousLevel);
    }

    assertThat(
            output
                .getOut()
                .lines()
                .filter(line -> line.contains("\"operation\":\"collection_control_lock\""))
                .toList())
        .singleElement()
        .satisfies(
            line ->
                assertThat(line)
                    .contains("\"http_route\":\"/ingestion/collection-cycles\"")
                    .containsPattern("\"lock_duration_ms\":[1-9][0-9]{3,}")
                    .doesNotContain("/synthetic/ingestion/collection-cycles", CONTROL.toString()));

    assertThat(ffvbAdmissionCount(GUARD_ACQUISITION, "failed")).isEqualTo(failed + 1);
    assertThat(admissionCount("phase", TARGET_PREPARATION)).isEqualTo(preparations);
    assertThat(admissionCount("phase", TARGET_SELECTION)).isEqualTo(selections);
    assertThat(admissionCount("phase", TRANSACTION_COMPLETION)).isEqualTo(completions);
  }

  private long ffvbAdmissionCount(String phase, String outcome) {
    return admissionCount(
        "phase", phase, "family", CollectionFamilyEnum.FFVB.getValue(), "outcome", outcome);
  }

  private long admissionCount(String... tags) {
    return meters.find("collection.admission.duration").tags(tags).timers().stream()
        .mapToLong(Timer::count)
        .sum();
  }

  @Test
  @DisplayName("Rejects a stale control revision without creating a cycle")
  void rejectsStaleRevision() {
    // Given
    StartCycle command = new StartCycle(CYCLE, STARTUP, CONTROL, null, 1, null);

    // When / Then
    assertThatThrownBy(() -> cycles.admit(command))
        .isInstanceOfSatisfying(
            CollectionConflictException.class,
            conflict -> assertThat(conflict.getType()).isEqualTo("stale-revision"));
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM collection_cycle", Long.class)).isZero();
  }

  @Test
  @DisplayName("Refuses new admission after terminal season closure")
  void refusesClosedSeason() {
    // Given
    sql.update("UPDATE sporting_season SET collection_state = 'CLOSED' WHERE id = ?", season);

    // When / Then
    assertThatThrownBy(() -> cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null)))
        .isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName("Repeating the current registration is harmless but stale replacement is refused")
  void preservesRegistrationRevision() {
    // Given
    long revision = collectionWork.current().revision();

    // When
    long duplicate = runtimes.register(0, STARTUP).revision();

    // Then
    assertThat(duplicate).isEqualTo(revision);
    assertThatThrownBy(() -> runtimes.register(0, REPLACEMENT))
        .isInstanceOfSatisfying(
            CollectionConflictException.class,
            conflict -> assertThat(conflict.getType()).isEqualTo("stale-revision"));
  }

  @Test
  @DisplayName("Replacement waits for the fenced domain commit then refuses old writes")
  void holdsFenceThroughDomainCommit() throws Exception {
    // Given
    cycles.admit(new StartCycle(CYCLE, STARTUP, CONTROL, null, 0, null));
    TransactionTemplate transaction = new TransactionTemplate(transactions);

    // When
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      Future<?> replacement =
          transaction.execute(
              status -> {
                runtimeAccess.requireCurrent(STARTUP);
                sql.update(
                    "UPDATE sporting_season SET label = 'Committed fact' WHERE id = ?", season);
                return submitBlockedTransaction(worker, () -> runtimes.register(1, REPLACEMENT));
              });
      replacement.get(10, TimeUnit.SECONDS);
    }

    // Then
    assertThat(
            sql.queryForObject(
                "SELECT label FROM sporting_season WHERE id = ?", String.class, season))
        .isEqualTo("Committed fact");
    assertThatThrownBy(
            () -> transaction.executeWithoutResult(status -> runtimeAccess.requireCurrent(STARTUP)))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(collectionWork.get(CYCLE).state()).isEqualTo(CollectionCycleStateEnum.INTERRUPTED);
  }

  @Test
  @DisplayName(
      "Only the selected current FFVB group reserves one exchange, including a delayed export")
  void exercisesFfvbDispatch() throws Exception {
    // Given
    enableTestDispatch();
    UUID pool = classifiedPool();
    sql.update("UPDATE sporting_pool SET standings_url=calendar_url WHERE id=?", pool);
    UUID cycle = admitFfvbAt(0);
    recordObserved(cycle, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW);
    ReadFfvbDemand.Group group = ffvbDemand.evaluate(STARTUP).controls().getFirst();
    CollectionState.Target page =
        group.needs().stream()
            .map(FfvbCollectionPolicy.Demand::target)
            .filter(t -> t.kind() == CollectionTargetKindEnum.CALENDAR && pool.equals(t.poolId()))
            .findFirst()
            .orElseThrow();
    long revision = group.control().revision();
    FfvbSelection.Role calendar = new FfvbSelection.Role(pool, page.kind(), SOURCE);
    FfvbSelection stale =
        new FfvbSelection(
            STARTUP,
            FfvbPurposeEnum.PUBLICATION,
            CONTROL,
            revision - 1,
            null,
            null,
            null,
            URI.create(page.url()),
            List.of(calendar));

    // When
    assertThatThrownBy(() -> dispatch.reserve(stale))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(ffvbDemand.evaluate(STARTUP).access().reserved()).isFalse();
    FfvbSelection request =
        new FfvbSelection(
            STARTUP,
            FfvbPurposeEnum.PUBLICATION,
            CONTROL,
            revision,
            null,
            null,
            null,
            URI.create(page.url()),
            List.of(calendar));
    FfvbDispatch.Reservation first = dispatch.reserve(request);

    // Then
    assertThat(first.grants()).extracting(Grant::cycleId).containsOnly(cycle);
    assertThat(first.grants())
        .extracting(g -> g.target().kind())
        .containsExactlyInAnyOrder(
            CollectionTargetKindEnum.CALENDAR, CollectionTargetKindEnum.STANDINGS);
    assertThatThrownBy(() -> dispatch.reserve(request))
        .isInstanceOf(CollectionConflictException.class);
    FfvbDispatch.Report delivered =
        new FfvbDispatch.Report(
            STARTUP, first.reservationId(), FfvbOutcomeEnum.VALID, NOW, null, null);
    dispatch.report(delivered);
    assertThatThrownBy(() -> dispatch.report(delivered))
        .isInstanceOf(CollectionConflictException.class);
    FfvbSelection csv =
        new FfvbSelection(
            STARTUP,
            FfvbPurposeEnum.CONTINUATION,
            CONTROL,
            revision,
            null,
            null,
            first.reservationId(),
            null,
            null);
    assertThatThrownBy(() -> dispatch.reserve(csv)).isInstanceOf(CollectionConflictException.class);
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(14));
    assertThatThrownBy(() -> dispatch.reserve(request))
        .isInstanceOf(CollectionConflictException.class);
    FfvbDispatch.Reservation export = dispatch.reserve(csv);
    assertThat(export.grants())
        .extracting(Grant::readOrdinal)
        .containsOnly(first.grants().getFirst().readOrdinal());
    dispatch.report(
        new FfvbDispatch.Report(
            STARTUP,
            export.reservationId(),
            FfvbOutcomeEnum.RATE_LIMITED,
            NOW.plusSeconds(14),
            null,
            null));
    assertThat(ffvbDemand.evaluate(STARTUP).access().hold()).isEqualTo(FfvbHoldEnum.RATE_LIMITED);

    mvc.perform(
            get("/ingestion/ffvb-demand")
                .param("incarnationId", STARTUP.toString())
                .with(
                    jwt()
                        .jwt(token -> token.claim("azp", "collector-test"))
                        .authorities(new SimpleGrantedAuthority("SCOPE_sporting:ingest"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.access.hold").value("rate-limited"))
        .andExpect(jsonPath("$.access.startsUntilBackground").value(3))
        .andExpect(jsonPath("$.controls[0].needs[0].deadlines[0].intervalMinutes").isNumber());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "A proven non-send preserves only an eligible candidate and releases the FFVB budget")
  void returnsUnusedValidation(boolean closed) {
    // Given
    FfvbDispatch.Reservation validation = dispatch.reserve(admitValidation());
    if (closed) {
      sql.update("UPDATE sporting_season SET collection_state = 'CLOSED' WHERE id = ?", season);
    }

    // When
    dispatch.report(
        new FfvbDispatch.Report(
            STARTUP, validation.reservationId(), FfvbOutcomeEnum.LOCAL_REFUSAL, null, null, null));

    // Then
    ReadFfvbDemand.Evaluation evaluation = ffvbDemand.evaluate(STARTUP);
    assertThat(evaluation.access().reserved()).isFalse();
    assertThat(evaluation.access().startsUntilBackground()).isEqualTo(5);
    assertThat(evaluation.validations()).hasSize(closed ? 0 : 1);
    assertThat(collectionWork.work(STARTUP).runningValidationCycleIds()).isEmpty();
  }

  @Test
  @DisplayName("An unsent redirect cannot restore a validation already sent to FFVB")
  void retainsSentValidation() {
    // Given
    FfvbSelection validation = admitValidation();
    UUID first = dispatch.reserve(validation).reservationId();
    dispatch.report(
        new FfvbDispatch.Report(STARTUP, first, FfvbOutcomeEnum.REDIRECT, NOW, null, null));
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(14));
    UUID redirected = dispatch.reserve(validation).reservationId();

    // When
    dispatch.report(
        new FfvbDispatch.Report(
            STARTUP, redirected, FfvbOutcomeEnum.LOCAL_REFUSAL, null, null, null));

    // Then
    ReadFfvbDemand.Evaluation evaluation = ffvbDemand.evaluate(STARTUP);
    assertThat(evaluation.access().reserved()).isFalse();
    assertThat(evaluation.access().startsUntilBackground()).isEqualTo(4);
    assertThat(evaluation.validations()).isEmpty();
    assertThat(collectionWork.work(STARTUP).runningValidationCycleIds()).containsExactly(CYCLE);
  }

  @Test
  @DisplayName("FFVB evaluation crosses pool pages without modifying initial coverage")
  void evaluatesFfvbAcrossPages() {
    // Given
    enableTestDispatch();
    UUID first = classifiedPool();
    for (int i = 2; i <= 201; i++) {
      classifiedPool("P" + i, "https://example.test/fixtures?pool=" + i);
    }
    UUID cycle = admitFfvbAt(0);
    recordObserved(cycle, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW);
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean enabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long updates = statistics.getEntityUpdateCount();
      long before = statistics.getPrepareStatementCount();
      // When
      ReadFfvbDemand.Group group = ffvbDemand.evaluate(STARTUP).controls().getFirst();
      long reads = statistics.getPrepareStatementCount() - before;

      // Then
      assertThat(group.needs().stream().filter(n -> n.target().poolId() != null)).hasSize(201);
      assertThat(statistics.getEntityUpdateCount()).isEqualTo(updates);
      assertThat(reads).isLessThan(201);
      FfvbSelection proposal = selectCalendar(STARTUP, group, calendarNeed(group, first));
      FfvbDispatch.Reservation selected = dispatch.reserve(proposal);
      long reservationStatements = statistics.getPrepareStatementCount() - before - reads;
      assertThat(selected.grants()).hasSize(1);
      assertThat(statistics.getEntityUpdateCount() - updates).isEqualTo(2);
      assertThat(reservationStatements).isLessThan(201);
    } finally {
      statistics.setStatisticsEnabled(enabled);
    }
  }

  @Test
  @DisplayName("An export cannot bypass a failed attempt's retry delay with its existing owner")
  void defersFailedExport() {
    // Given
    enableTestDispatch();
    UUID pool = classifiedPool();
    UUID cycle = admitFfvbAt(0);
    recordObserved(cycle, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW);
    ReadFfvbDemand.Group group = ffvbDemand.evaluate(STARTUP).controls().getFirst();
    FfvbDispatch.Reservation page =
        dispatch.reserve(selectCalendar(STARTUP, group, calendarNeed(group, pool)));
    dispatch.report(
        new FfvbDispatch.Report(
            STARTUP, page.reservationId(), FfvbOutcomeEnum.VALID, NOW, null, null));
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(14));
    FfvbDispatch.Reservation csv = dispatch.reserve(continuation(group, page));

    // When
    dispatch.report(
        new FfvbDispatch.Report(
            STARTUP, csv.reservationId(), FfvbOutcomeEnum.ROUTE_FAILURE, null, null, null));

    // Then
    FfvbSelection retry = continuation(group, csv);
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(73));
    assertThatThrownBy(() -> dispatch.reserve(retry))
        .isInstanceOf(CollectionConflictException.class);
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(74));
    assertThat(dispatch.reserve(retry).grants()).isEqualTo(page.grants());
  }

  private FfvbSelection continuation(
      ReadFfvbDemand.Group group, FfvbDispatch.Reservation previous) {
    return new FfvbSelection(
        STARTUP,
        FfvbPurposeEnum.CONTINUATION,
        CONTROL,
        group.control().revision(),
        null,
        null,
        previous.reservationId(),
        null,
        null);
  }

  @Test
  @DisplayName("An unrelated success and runtime replacement preserve a failed role's retry delay")
  void retainsFfvbRetryAcrossReplacement() {
    // Given
    enableTestDispatch();
    UUID failed = classifiedPool();
    UUID other = classifiedPool("P2", "https://example.org/calendar/P2");
    UUID cycle = admitFfvbAt(0);
    recordObserved(cycle, SOURCE, CollectionStageEnum.DISCOVERY, 1, NOW);
    ReadFfvbDemand.Group group = ffvbDemand.evaluate(STARTUP).controls().getFirst();
    FfvbCollectionPolicy.Demand original = calendarNeed(group, failed);
    FfvbSelection first = selectCalendar(STARTUP, group, original);
    dispatch.report(
        new FfvbDispatch.Report(
            STARTUP,
            dispatch.reserve(first).reservationId(),
            FfvbOutcomeEnum.TRANSPORT_FAILURE,
            NOW,
            null,
            null));
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(14));
    UUID independent =
        dispatch
            .reserve(selectCalendar(STARTUP, group, calendarNeed(group, other)))
            .reservationId();
    dispatch.report(
        new FfvbDispatch.Report(
            STARTUP, independent, FfvbOutcomeEnum.VALID, clock.instant(), null, null));

    // When
    runtimes.register(1, REPLACEMENT);
    Mockito.when(clock.instant()).thenReturn(NOW.plusSeconds(59));
    long revision = ffvbDemand.evaluate(REPLACEMENT).controls().getFirst().control().revision();
    cycles.admit(new StartCycle(CYCLE, REPLACEMENT, CONTROL, null, revision, null));

    // Then
    // The global streak ended on the other page. This role keeps its own 1, 5 and 15 minutes.
    for (long minute : List.of(1L, 6L, 21L)) {
      Instant eligible = NOW.plus(Duration.ofMinutes(minute));
      Mockito.when(clock.instant()).thenReturn(eligible.minusSeconds(1));
      ReadFfvbDemand.Group current = ffvbDemand.evaluate(REPLACEMENT).controls().getFirst();
      FfvbCollectionPolicy.Demand delayed = calendarNeed(current, failed);
      assertThat(delayed.deadlines()).isEqualTo(original.deadlines());
      assertThat(delayed.retryAt()).isEqualTo(eligible);
      FfvbSelection retry = selectCalendar(REPLACEMENT, current, delayed);
      assertThatThrownBy(() -> dispatch.reserve(retry))
          .isInstanceOf(CollectionConflictException.class);
      Mockito.when(clock.instant()).thenReturn(eligible);
      FfvbDispatch.Reservation admitted = dispatch.reserve(retry);
      assertThat(admitted.grants()).extracting(g -> g.target().scopeId()).containsOnly(failed);
      boolean recovered = minute == 21;
      dispatch.report(
          new FfvbDispatch.Report(
              REPLACEMENT,
              admitted.reservationId(),
              recovered ? FfvbOutcomeEnum.VALID : FfvbOutcomeEnum.TRANSPORT_FAILURE,
              recovered ? eligible : null,
              null,
              null));
    }
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM collection_ffvb_retry", Long.class))
        .isZero();
  }

  private FfvbCollectionPolicy.Demand calendarNeed(ReadFfvbDemand.Group group, UUID pool) {
    return group.needs().stream()
        .filter(need -> need.target().kind() == CollectionTargetKindEnum.CALENDAR)
        .filter(need -> pool.equals(need.target().poolId()))
        .findFirst()
        .orElseThrow();
  }

  private FfvbSelection selectCalendar(
      UUID incarnation, ReadFfvbDemand.Group group, FfvbCollectionPolicy.Demand need) {
    CollectionState.Target target = need.target();
    return new FfvbSelection(
        incarnation,
        FfvbPurposeEnum.PUBLICATION,
        CONTROL,
        group.control().revision(),
        null,
        null,
        null,
        URI.create(target.url()),
        List.of(new FfvbSelection.Role(target.scopeId(), target.kind(), SOURCE)));
  }

  private FfvbSelection admitValidation() {
    enableTestDispatch();
    sql.update(
        "UPDATE collection_source_binding SET locked = FALSE, launched = FALSE, validation_state = 'PENDING' WHERE id = ?",
        SOURCE);
    cycles.admit(new StartCycle(CYCLE, STARTUP, null, SOURCE, 0, null));
    return new FfvbSelection(
        STARTUP, FfvbPurposeEnum.VALIDATION, null, null, null, CYCLE, null, null, null);
  }

  private void enableTestDispatch() {
    sql.update(
        """
        UPDATE collection_ffvb_access SET hold = NULL, next_start = NULL, retry_after = NULL,
          starts_until_background = 5, probe = FALSE, reservation_id = NULL, incarnation_id = NULL,
          validation_cycle_id = NULL, consecutive_failures = 0 WHERE id = 1
        """);
  }
}
