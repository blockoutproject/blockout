package com.blockout.backend.collection.infrastructure.persistence;

import static com.blockout.backend.generated.ingestion.model.CollectionInterruptionReasonEnum.EXECUTION_FAILED;
import static com.blockout.backend.sporting.support.SportingIngestionFixture.CONTROL;
import static com.blockout.backend.sporting.support.SportingIngestionFixture.candidate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionStageMapper;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.ServedTarget;
import com.blockout.backend.collection.application.model.CollectionState.StartCycle;
import com.blockout.backend.collection.application.model.RecordCollectionResult;
import com.blockout.backend.collection.application.service.AdmitCollectionCycle;
import com.blockout.backend.collection.application.service.CollectionFacts;
import com.blockout.backend.collection.application.service.InterruptCollectionCycle;
import com.blockout.backend.collection.application.service.ReadCollectionWork;
import com.blockout.backend.collection.application.service.RecordCollectionResults;
import com.blockout.backend.collection.application.service.RegisterCollectorRuntime;
import com.blockout.backend.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.ObservationOrder;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import com.blockout.backend.sporting.ingestion.SportingIngestion;
import com.blockout.backend.sporting.support.SportingIdentityFixture;
import com.blockout.backend.sporting.support.SportingIngestionFixture;
import com.blockout.backend.testsupport.CollectionSelectionFixture;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import com.blockout.backend.testsupport.PostgresTestDatabase;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Tests the explicit terminal operation through real PostgreSQL transactions and domain owners. */
@Import({PostgresTestConfiguration.class, SportingIdentityFixture.class})
@SpringBootTest
@DisplayName("Explicit interruption of an admitted collection cycle")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CollectionInterruptionIntegrationTest {
  private static final Instant STARTED_AT = Instant.parse("2026-10-19T10:00:00Z");
  private static final Instant INTERRUPTED_AT = STARTED_AT.plusSeconds(5);
  private static final LocalDate MATCH_DATE = LocalDate.of(2026, 10, 20);

  @MockitoBean private Clock clock;
  @Autowired private PostgreSQLContainer database;
  @Autowired private CollectionFacts facts;
  @Autowired private JdbcTemplate sql;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private SportingIdentityFixture identities;
  @Autowired private ChangeCollectionSeasons seasons;
  @Autowired private SportingIngestion ingestion;
  @Autowired private AdmitCollectionCycle admission;
  @Autowired private ReadCollectionWork work;
  @Autowired private RecordCollectionResults results;
  @Autowired private CollectionResultRepository resultRows;
  @Autowired private CollectionStageMapper stages;
  @Autowired private RegisterCollectorRuntime runtime;
  @Autowired private InterruptCollectionCycle interruption;

  private SportingIngestionFixture.Scope scope;
  private Cycle cycle;

  @BeforeEach
  void admitControlCycle() throws Exception {
    Mockito.when(clock.instant()).thenReturn(STARTED_AT);
    SportingIngestionFixture.reset(database);
    scope =
        SportingIngestionFixture.admitWithTransport(
            sql, seasons, identities, admission, runtime, CollectionProviderEnum.FFVB);
    cycle = scope.cycle();
  }

  @Test
  @DisplayName("Interruption waits for the sporting transaction and keeps its committed evidence")
  void preservesWritesThatCommitFirst() throws Exception {
    // Given
    Instant priorSuccess = STARTED_AT.minusSeconds(300);
    sql.update(
        "UPDATE collection_control SET last_success_at = ? WHERE id = ?",
        Timestamp.from(priorSuccess),
        CONTROL);
    for (ServedTarget served : work.targets(cycle.id(), 0, 20).items()) {
      CollectionSelectionFixture.startRead(
          sql, cycle.id(), served.target().scopeId(), served.target().kind(), 1, STARTED_AT);
      for (CollectionPhaseEnum phase : CollectionPhaseEnum.values()) {
        results.record(
            cycle.id(),
            new RecordCollectionResult(
                served.target().scopeId(),
                stages.toStage(served.target().kind()),
                phase,
                1,
                STARTED_AT,
                CollectionOutcomeEnum.SUCCESS,
                null,
                null,
                1L,
                0L));
      }
    }
    assertThat(resultRows.successful(CONTROL, cycle.id(), cycle.cycleOrder())).isTrue();
    MatchObservation.Context context = context(2);
    ObservationOrder order = ingestion.begin(scope.pool(), context);

    // When
    contend(
        () ->
            assertThat(
                    ingestion
                        .accept(scope.pool(), context, order, candidate("M1", "Home", MATCH_DATE))
                        .outcome())
                .isEqualTo(ObservationOutcomeEnum.ACCEPTED),
        () -> interrupt(cycle));

    // Then
    assertThat(work.get(cycle.id()).state()).isEqualTo(CollectionCycleStateEnum.INTERRUPTED);
    assertThat(
            sql.queryForObject(
                "SELECT local_date FROM sporting_match WHERE pool_id = ? AND reference = 'M1'",
                LocalDate.class,
                scope.pool()))
        .isEqualTo(MATCH_DATE);
    assertThat(
            sql.queryForMap(
                "SELECT cycle_order, read_ordinal, outcome, obtained_count FROM collection_result"
                    + " WHERE control_id = ? AND scope_id = ? AND stage = 'CALENDAR' AND phase = 'ACQUISITION'",
                CONTROL,
                scope.pool()))
        .containsEntry("cycle_order", cycle.cycleOrder())
        .containsEntry("read_ordinal", 1L)
        .containsEntry("outcome", "SUCCESS")
        .containsEntry("obtained_count", 1L);
    assertThat(
            sql.queryForObject(
                "SELECT last_success_at FROM collection_control WHERE id = ?",
                Timestamp.class,
                CONTROL))
        .isEqualTo(Timestamp.from(priorSuccess));
  }

  @Test
  @DisplayName("A waiting sporting write sees the interruption and cannot integrate")
  void rejectsWritesWhenInterruptionCommitsFirst() {
    // Given
    MatchObservation.Context context = context(1);
    ObservationOrder order = ingestion.begin(scope.pool(), context);

    // When / Then
    assertThatThrownBy(
            () ->
                contend(
                    () -> interrupt(cycle),
                    () ->
                        ingestion.accept(
                            scope.pool(), context, order, candidate("LATE", "Home", MATCH_DATE))))
        .hasCauseInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(() -> results.record(cycle.id(), evidence()))
        .isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(() -> results.complete(cycle.id(), INTERRUPTED_AT))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Long.class)).isZero();
    assertThat(sql.queryForObject("SELECT COUNT(*) FROM collection_result", Long.class)).isZero();
  }

  @Test
  @DisplayName("A waiting interruption cannot replace completed seasonless work")
  void rejectsInterruptionWhenCompletionCommitsFirst() {
    // Given
    Cycle other = admitOtherControl();

    // When / Then
    assertThatThrownBy(
            () ->
                contend(() -> results.complete(other.id(), INTERRUPTED_AT), () -> interrupt(other)))
        .hasCauseInstanceOf(CollectionConflictException.class);
    Cycle completed = work.get(other.id());
    assertThat(completed.state()).isEqualTo(CollectionCycleStateEnum.COMPLETED);
    assertThat(completed.completedAt()).isEqualTo(INTERRUPTED_AT);
    assertThat(completed.interruptionReason()).isNull();
  }

  @ParameterizedTest
  @EnumSource(
      value = CollectionModeEnum.class,
      names = {"PERIODIC", "MANUAL"})
  @DisplayName("An exact replay leaves both the interrupted cycle and other running work intact")
  void replaysExactTerminalIntent(CollectionModeEnum mode) {
    // Given
    if (mode == CollectionModeEnum.PERIODIC) {
      results.complete(cycle.id(), STARTED_AT);
      cycle = admit(CONTROL, controlRevision(CONTROL), null);
    }
    Cycle other = admitOtherControl();
    assertThat(cycle.mode()).isEqualTo(mode);
    assertThatThrownBy(
            () ->
                interruption.interrupt(
                    cycle.id(),
                    cycle.incarnationId(),
                    STARTED_AT.minusSeconds(1),
                    EXECUTION_FAILED))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(work.get(cycle.id())).isEqualTo(cycle);

    // When
    Cycle terminal =
        interruption.interrupt(
            cycle.id(), cycle.incarnationId(), INTERRUPTED_AT.plusNanos(999), EXECUTION_FAILED);

    // Then
    assertThat(terminal.state()).isEqualTo(CollectionCycleStateEnum.INTERRUPTED);
    assertThat(terminal.completedAt()).isEqualTo(INTERRUPTED_AT);
    assertThat(terminal.interruptionReason()).isEqualTo(EXECUTION_FAILED);
    assertThat(interrupt(cycle)).isEqualTo(terminal);
    assertThatThrownBy(
            () ->
                interruption.interrupt(
                    cycle.id(),
                    cycle.incarnationId(),
                    INTERRUPTED_AT.plusSeconds(1),
                    EXECUTION_FAILED))
        .isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(
            () ->
                interruption.interrupt(
                    cycle.id(), UUID.randomUUID(), INTERRUPTED_AT, EXECUTION_FAILED))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(work.get(other.id())).isEqualTo(other);
    assertThat(admit(CONTROL, controlRevision(CONTROL), null).state())
        .isEqualTo(CollectionCycleStateEnum.RUNNING);
  }

  @Test
  @DisplayName("Replacement preserves explicit terminal evidence and fences unfinished old work")
  void preservesExplicitEvidenceAcrossReplacement() {
    // Given
    Cycle other = admitOtherControl();
    Cycle terminal = interrupt(cycle);

    // When
    UUID replacement = UUID.randomUUID();
    runtime.register(work.current().revision(), replacement);

    // Then
    assertThat(work.get(cycle.id())).isEqualTo(terminal);
    assertThatThrownBy(() -> interrupt(other)).isInstanceOf(CollectionConflictException.class);
    assertThatThrownBy(
            () -> interruption.interrupt(other.id(), replacement, INTERRUPTED_AT, EXECUTION_FAILED))
        .isInstanceOf(CollectionConflictException.class);
    Cycle implicit = work.get(other.id());
    assertThat(implicit.state()).isEqualTo(CollectionCycleStateEnum.INTERRUPTED);
    assertThat(implicit.completedAt()).isNull();
    assertThat(implicit.interruptionReason()).isNull();
  }

  @Test
  @DisplayName("Already admitted work can report interruption after closure without reopening")
  void permitsTerminalInterruptionAfterClosure() {
    // Given
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            status -> {
              seasons.lockCollectionState(scope.season());
              seasons.closeCollectionSeason(scope.season());
            });

    // When
    Cycle terminal = interrupt(cycle);

    // Then
    assertThat(terminal.state()).isEqualTo(CollectionCycleStateEnum.INTERRUPTED);
    assertThatThrownBy(() -> admit(CONTROL, controlRevision(CONTROL), null))
        .isInstanceOf(CollectionConflictException.class);
  }

  private Cycle admitOtherControl() {
    UUID control = UUID.randomUUID();
    sql.update(
        "INSERT INTO collection_control(id, family, enabled) VALUES (?, 'CLUB_SHEETS', TRUE)",
        control);
    return admit(control, 0, null);
  }

  private Cycle admit(UUID control, long revision, UUID request) {
    return admission
        .admit(
            CONTROL.equals(control) && request == null
                ? CollectionSelectionFixture.select(
                    facts, UUID.randomUUID(), cycle.incarnationId(), control, revision)
                : new StartCycle(
                    UUID.randomUUID(), cycle.incarnationId(), control, null, revision, request))
        .cycle();
  }

  private long controlRevision(UUID control) {
    return sql.queryForObject(
        "SELECT revision FROM collection_control WHERE id = ?", Long.class, control);
  }

  private Cycle interrupt(Cycle context) {
    return interruption.interrupt(
        context.id(), context.incarnationId(), INTERRUPTED_AT, EXECUTION_FAILED);
  }

  private MatchObservation.Context context(long ordinal) {
    CollectionSelectionFixture.startRead(
        sql, cycle.id(), scope.pool(), CollectionTargetKindEnum.CALENDAR, ordinal, STARTED_AT);
    return new MatchObservation.Context(cycle.id(), ordinal, STARTED_AT.plusSeconds(1), null);
  }

  private RecordCollectionResult evidence() {
    return new RecordCollectionResult(
        scope.pool(),
        CollectionStageEnum.CALENDAR,
        CollectionPhaseEnum.ACQUISITION,
        1,
        STARTED_AT.plusSeconds(1),
        CollectionOutcomeEnum.SUCCESS,
        null,
        null,
        1L,
        0L);
  }

  /** Holds the first transaction after its operation, then verifies a real PostgreSQL lock wait. */
  private void contend(Runnable first, Runnable second) throws Exception {
    CompletableFuture<Void> held = new CompletableFuture<>();
    CompletableFuture<Void> release = new CompletableFuture<>();
    CompletableFuture<Integer> waitingPid = new CompletableFuture<>();
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
      Future<?> leader =
          workers.submit(
              () ->
                  transaction.executeWithoutResult(
                      status -> {
                        first.run();
                        held.complete(null);
                        release.orTimeout(15, TimeUnit.SECONDS).join();
                      }));
      Future<?> follower;
      try {
        held.orTimeout(10, TimeUnit.SECONDS).join();
        follower =
            workers.submit(
                () ->
                    transaction.executeWithoutResult(
                        status -> {
                          waitingPid.complete(
                              sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                          second.run();
                        }));
        PostgresTestDatabase.awaitBlocked(sql, waitingPid);
      } finally {
        release.complete(null);
      }
      leader.get(10, TimeUnit.SECONDS);
      follower.get(10, TimeUnit.SECONDS);
    }
  }
}
