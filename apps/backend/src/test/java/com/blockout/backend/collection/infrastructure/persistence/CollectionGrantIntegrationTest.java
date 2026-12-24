package com.blockout.backend.collection.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionExchange.Held;
import com.blockout.backend.collection.application.model.CollectionExchange.Role;
import com.blockout.backend.collection.application.model.CollectionState.Control;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.StartCycle;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.RecordCollectionResult;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.service.RecordCollectionResults;
import com.blockout.backend.collection.application.service.RegisterCollectorRuntime;
import com.blockout.backend.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

@Import(PostgresTestConfiguration.class)
@SpringBootTest
@Transactional
@DisplayName("Ordered collection evidence across provider exchanges")
class CollectionGrantIntegrationTest {
  private static final Instant START = Instant.parse("2026-01-11T13:00:00Z");
  private static final UUID SCOPE = new UUID(0, 1001);
  private static final Target TARGET =
      Target.builder().scopeId(SCOPE).kind(CollectionTargetKindEnum.CLUB_SHEET).build();
  @Autowired private RegisterCollectorRuntime runtimes;
  @Autowired private CollectionStore store;
  @Autowired private RecordCollectionResults results;
  @Autowired private EntityManager entities;
  private Cycle cycle;

  /**
   * Install one selected role directly at the persistence boundary without invoking the planner.
   */
  @BeforeEach
  void admitRole() {
    UUID runtime = new UUID(0, 1002);
    runtimes.register(store.runtime().revision(), runtime);
    Control control =
        store.controls().stream()
            .filter(c -> c.family() == CollectionFamilyEnum.CLUB_SHEETS)
            .findFirst()
            .orElseThrow();
    StartCycle command =
        new StartCycle(
            new UUID(0, 1003),
            runtime,
            control.id(),
            null,
            control.revision(),
            null,
            List.of(new Role(SCOPE, TARGET.kind(), null, null, false)));
    cycle = store.createCycle(command, CollectionModeEnum.PERIODIC, null, true, START);
    store.startControl(control, cycle);
    store.addTargets(cycle.id(), List.of(TARGET));
    entities.flush();
    entities.clear();
  }

  @Test
  @DisplayName("A selected role without a reported start cannot produce evidence")
  void refusesUnsentRole() {
    // Given
    grantFirstRead(null);

    // When / Then
    assertThatThrownBy(
            () ->
                results.record(
                    cycle.id(),
                    evidence(1, CollectionPhaseEnum.ACQUISITION, CollectionOutcomeEnum.SUCCESS)))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(store.attempts(cycle.controlId(), List.of(SCOPE))).isEmpty();
  }

  @Test
  @DisplayName("A selected role without a grant cannot produce evidence")
  void refusesUngrantableResult() {
    // Given
    RecordCollectionResult unearned =
        evidence(1, CollectionPhaseEnum.ACQUISITION, CollectionOutcomeEnum.SUCCESS);

    // When / Then
    assertThatThrownBy(() -> results.record(cycle.id(), unearned))
        .isInstanceOf(CollectionConflictException.class);
  }

  @Test
  @DisplayName("An observation cannot claim a later ordinal than its granted read")
  void refusesWrongOrdinal() {
    // Given
    grantFirstRead(START);

    // When / Then
    assertThatThrownBy(
            () ->
                results.record(
                    cycle.id(),
                    evidence(2, CollectionPhaseEnum.ACQUISITION, CollectionOutcomeEnum.SUCCESS)))
        .isInstanceOf(CollectionConflictException.class);
    assertThat(store.attempts(cycle.controlId(), List.of(SCOPE))).isEmpty();
  }

  @ParameterizedTest
  @EnumSource(CollectionPhaseEnum.class)
  @DisplayName(
      "Either phase can arrive first without losing the useful start across a later failed attempt")
  void keepsUsefulStart(CollectionPhaseEnum first) {
    // Given
    CollectionPhaseEnum second =
        first == CollectionPhaseEnum.ACQUISITION
            ? CollectionPhaseEnum.INTEGRATION
            : CollectionPhaseEnum.ACQUISITION;
    UUID reservation = grantFirstRead(START);
    results.record(cycle.id(), evidence(1, first, CollectionOutcomeEnum.SUCCESS));
    assertThat(store.reservationRoles(reservation)).hasSize(1);
    results.record(cycle.id(), evidence(1, second, CollectionOutcomeEnum.SUCCESS));
    assertThat(store.reservationRoles(reservation)).isEmpty();

    // When
    Instant retry = START.plusSeconds(299);
    store.saveGrant(new Held(cycle.id(), TARGET, false, new UUID(0, 1005), 2L, false, null, retry));
    results.record(
        cycle.id(), evidence(2, CollectionPhaseEnum.ACQUISITION, CollectionOutcomeEnum.FAILED));
    results.complete(cycle.id(), START.plusSeconds(310));
    store.discardCycle(cycle.id());
    entities.flush();
    entities.clear();

    // Then
    assertThat(store.attempts(cycle.controlId(), List.of(SCOPE)))
        .singleElement()
        .satisfies(
            attempt -> {
              assertThat(attempt.complete()).isFalse();
              assertThat(attempt.readStartedAt()).isEqualTo(retry);
              assertThat(attempt.lastVerifiedStart()).isEqualTo(START);
            });
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "A failed read on a new link cannot reuse a verification, or claim an unproven start")
  void keepsOnlyTheProvenStart(boolean replacement) {
    // Given
    grantFirstRead(START);
    recordSuccess();
    results.complete(cycle.id(), START.plusSeconds(8));

    // When
    Control control = store.control(cycle.controlId()).orElseThrow();
    StartCycle command =
        new StartCycle(
            new UUID(0, 1008), cycle.incarnationId(), control.id(), null, control.revision(), null);
    Cycle next =
        store.createCycle(
            command, CollectionModeEnum.PERIODIC, null, false, START.plusSeconds(299));
    store.startControl(control, next);
    Target target = replacement ? TARGET.toBuilder().url("replacement").build() : TARGET;
    store.addTargets(next.id(), List.of(target));
    Instant retry = START.plusSeconds(299);
    if (replacement) {
      store.saveGrant(
          new Held(next.id(), target, false, new UUID(0, 1005), 2L, false, null, retry));
    }
    results.record(
        next.id(), evidence(2, CollectionPhaseEnum.ACQUISITION, CollectionOutcomeEnum.FAILED));

    // Then
    assertThat(store.attempts(control.id(), List.of(SCOPE)))
        .singleElement()
        .satisfies(
            attempt -> {
              assertThat(attempt.readStartedAt()).isEqualTo(replacement ? retry : null);
              assertThat(attempt.lastVerifiedStart()).isEqualTo(replacement ? null : START);
            });
  }

  @Test
  @DisplayName("Stale grants stop competing as soon as the runtime changes")
  void forgetsReplacedOwners() {
    // Given
    grantFirstRead(START);
    assertThat(store.exchangeRoles(cycle.id(), Set.of(SCOPE))).hasSize(1);

    // When
    runtimes.register(store.runtime().revision(), new UUID(0, 1007));

    // Then
    assertThat(store.exchangeRoles(cycle.id(), Set.of(SCOPE))).isEmpty();
  }

  @Test
  @DisplayName("A higher acquisition rank never pairs with an earlier integration")
  void refusesMixedOrdinals() {
    // Given
    assertThat(store.nextReadOrdinal(cycle.id())).isOne();
    store.saveGrant(
        new Held(cycle.id(), TARGET, false, new UUID(0, 1004), 1L, false, "shared", START));
    assertThat(store.reservedReference(cycle.id(), "shared")).isTrue();
    recordSuccess();
    assertThat(store.reservedReference(cycle.id(), "shared")).isFalse();
    assertThat(store.nextReadOrdinal(cycle.id())).isEqualTo(2);

    // When
    store.saveGrant(
        new Held(
            cycle.id(), TARGET, false, new UUID(0, 1005), 2L, false, null, START.plusSeconds(299)));
    results.record(
        cycle.id(), evidence(2, CollectionPhaseEnum.ACQUISITION, CollectionOutcomeEnum.SUCCESS));
    results.complete(cycle.id(), START.plusSeconds(310));
    entities.flush();
    entities.clear();

    // Then
    assertThat(store.control(cycle.controlId()).orElseThrow().lastSuccessAt()).isNull();
    assertThat(store.attempts(cycle.controlId(), List.of(SCOPE)))
        .singleElement()
        .satisfies(
            attempt -> {
              assertThat(attempt.complete()).isFalse();
              assertThat(attempt.lastVerifiedStart()).isEqualTo(START);
            });
  }

  @Test
  @DisplayName("Additional unused optional work changes neither primary pages nor success")
  void preservesInitialCoverage() {
    // Given
    Target optional = TARGET.toBuilder().scopeId(new UUID(0, 1006)).build();
    store.saveGrant(new Held(cycle.id(), optional, true, null, 1L, true, null, null));
    grantFirstRead(START);
    recordSuccess();

    assertThat(store.exchangeRoles(cycle.id(), Set.of(SCOPE)))
        .extracting(Held::target)
        .containsExactly(TARGET);
    assertThat(store.exchangeRoles(cycle.id(), Set.of(SCOPE, optional.scopeId()))).hasSize(2);

    // When
    Instant completed = START.plusSeconds(8);
    results.complete(cycle.id(), completed);
    entities.flush();
    entities.clear();

    // Then
    assertThat(store.targets(cycle.id(), 0, 1).hasNext()).isFalse();
    assertThat(store.exchangeRoles(cycle.id(), Set.of(SCOPE))).isEmpty();
    assertThat(store.control(cycle.controlId()).orElseThrow().lastSuccessAt()).isEqualTo(completed);
  }

  /** A reservation alone establishes no departure until its start is reported. */
  private UUID grantFirstRead(Instant startedAt) {
    UUID reservation = new UUID(0, 1004);
    store.saveGrant(new Held(cycle.id(), TARGET, false, reservation, 1L, false, null, startedAt));
    return reservation;
  }

  private void recordSuccess() {
    results.record(
        cycle.id(), evidence(1, CollectionPhaseEnum.ACQUISITION, CollectionOutcomeEnum.SUCCESS));
    results.record(
        cycle.id(), evidence(1, CollectionPhaseEnum.INTEGRATION, CollectionOutcomeEnum.SUCCESS));
  }

  /** Receipt deliberately follows departure by a few seconds. */
  private RecordCollectionResult evidence(
      long ordinal, CollectionPhaseEnum phase, CollectionOutcomeEnum outcome) {
    Instant observed = START.plusSeconds(ordinal == 1 ? 2 : 302);
    return new RecordCollectionResult(
        SCOPE,
        CollectionStageEnum.CLUB_SHEET,
        phase,
        ordinal,
        observed,
        outcome,
        null,
        null,
        null,
        null);
  }
}
