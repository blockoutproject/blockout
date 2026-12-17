package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.CollectionCycleFixture.poll;
import static com.blockout.collector.acquisition.application.CollectionCycleFixture.runningCandidate;
import static com.blockout.collector.acquisition.application.CollectionCycleFixture.runningControl;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.config.AcquisitionScheduleProperties;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSeasonStateEnum;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.support.SimpleTriggerContext;

/** Native trigger time and dispatch are controlled; provider interpretation has separate tests. */
@DisplayName("Native acquisition scheduling")
class AcquisitionSchedulerTest {
  private static final UUID SEASON = UUID.fromString("00000000-0000-4000-8000-000000000183");
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000184");
  private static final UUID REQUEST = UUID.fromString("00000000-0000-4000-8000-000000000185");
  private static final CollectionBackend.Candidate CANDIDATE =
      new CollectionBackend.Candidate(
          URI.create("https://lnv-web.dataproject.com/CompetitionHome.aspx?ID=901"),
          "2026/2027",
          CollectionProviderEnum.LNV,
          "901");
  private final List<CollectionBackend.StartCycle> admissions = new ArrayList<>();
  private int availableWorkers = Integer.MAX_VALUE;
  private final CollectionBackend backend = mock(CollectionBackend.class);
  private final CollectPassage passages = mock(CollectPassage.class);
  private final QualifySource qualification = mock(QualifySource.class);
  private final DiscoverSeasonSources discovery = mock(DiscoverSeasonSources.class);
  private final TaskScheduler timer = mock(TaskScheduler.class);
  private final CollectorLifecycle lifecycle = new CollectorLifecycle(backend);

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  @DisplayName("Only the unexpected worker failure raises a scheduling error before shutdown")
  void distinguishesCancellationFromFailure(CapturedOutput output) {
    // Given
    Runnable tick = poll(timer, "0 * * * * *");
    when(backend.work(lifecycle.getIncarnationId())).thenReturn(pendingWork(false));
    doThrow(new IllegalStateException("Synthetic failure"))
        .doAnswer(
            call -> {
              lifecycle.stop();
              CollectorLifecycle.AdmittedCycle cycle = call.getArgument(0);
              return cycle.nextReadOrdinal();
            })
        .when(passages)
        .execute(any());

    // When the first tick fails unexpectedly
    tick.run();
    assertThat(output).contains("collection_schedule", "ERROR", "failed");

    // When the next tick stops during the passage
    tick.run();

    // Then
    verify(passages, times(2)).execute(any());
    assertThat(output).containsOnlyOnce("collection_schedule").doesNotContain("Synthetic failure");
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("A later ordinary poll remains eligible when admission and runtime inspection fail")
  void preservesDefiniteAdmissionRefusal(boolean validation) {
    // Given
    Runnable tick = poll(timer, "0 * * * * *");
    when(backend.work(lifecycle.getIncarnationId())).thenReturn(pendingWork(validation));
    doThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.CONFLICT, null))
        .when(backend)
        .admit(any());
    when(backend.current())
        .thenThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null));

    // When an operator revision change causes a definite refusal and its secondary read fails.
    tick.run();
    doReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()))
        .when(backend)
        .current();
    tick.run();

    // Then: fresh ordinary opportunities remain possible after definite refusal, without supplier
    // work.
    verify(backend, times(2)).admit(any());
    verifyNoInteractions(passages, qualification);
  }

  @Test
  @DisplayName("A superseded work poll stops subsequent ticks without registering again")
  void stopsSupersededWork() {
    // Given
    Runnable tick = poll(timer, "0 */5 * * * *");
    when(backend.work(lifecycle.getIncarnationId()))
        .thenThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.CONFLICT, null));
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(2, REQUEST));

    // When
    tick.run();
    tick.run();

    // Then
    assertThat(lifecycle.isActive()).isFalse();
    verify(backend).work(lifecycle.getIncarnationId());
    verify(backend).register(0, lifecycle.getIncarnationId());
    verify(backend, never()).admit(any());
    verifyNoInteractions(passages, qualification, discovery);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("A later ordinary tick can attempt fresh admission after a response loss")
  void attemptsLaterAdmission(boolean validation) {
    // Given
    Runnable tick = poll(timer, "0 * * * * *");
    when(backend.work(lifecycle.getIncarnationId())).thenReturn(pendingWork(validation));
    doThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null))
        .when(backend)
        .admit(any());

    // When
    tick.run();
    tick.run();

    // Then: no provider work starts without an acknowledged admission.
    org.mockito.ArgumentCaptor<CollectionBackend.StartCycle> admission =
        org.mockito.ArgumentCaptor.forClass(CollectionBackend.StartCycle.class);
    verify(backend, times(2)).admit(admission.capture());

    assertThat(admission.getAllValues().get(0).cycleId())
        .isNotEqualTo(admission.getAllValues().get(1).cycleId());
    assertThat(admission.getAllValues().getLast().controlId())
        .isEqualTo(validation ? null : CONTROL);
    assertThat(admission.getAllValues().getLast().sourceBindingId())
        .isEqualTo(validation ? CONTROL : null);
    verifyNoInteractions(passages, qualification);
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(
      value = CollectionSeasonStateEnum.class,
      names = {"PREPARING", "ACTIVE"})
  @ExtendWith(OutputCaptureExtension.class)
  @DisplayName(
      "Competition ticks admit fresh configuration and skip an overrun until the next ordinary"
          + " tick")
  void admitsCurrentRevisionAfterRunningWork(
      CollectionSeasonStateEnum seasonState, CapturedOutput output) {
    // Given
    Runnable tick = poll(timer, "0 */5 * * * *");
    CollectionBackend.ControlWork running = periodicControl(3, seasonState, REQUEST, null);
    CollectionBackend.ControlWork eligible = periodicControl(4, seasonState, null, null);
    when(backend.work(lifecycle.getIncarnationId()))
        .thenReturn(
            new CollectionBackend.Work(List.of(running), List.of()),
            new CollectionBackend.Work(List.of(eligible), List.of()));
    // When
    tick.run();
    tick.run();

    // Then
    verify(backend)
        .admit(
            org.mockito.ArgumentMatchers.argThat(
                command -> command.controlId().equals(CONTROL) && command.revision() == 4));
    verify(passages).execute(any());
    verifyNoInteractions(discovery, qualification);
    assertThat(output)
        .containsOnlyOnce("running_passage")
        .contains(REQUEST.toString(), SEASON.toString());
  }

  @Test
  @DisplayName(
      "The minute tick admits pending, seasonless and exact candidate work, without promising a"
          + " start time")
  void admitsEachEligibleMinuteScope() {
    // Given
    Runnable tick = poll(timer, "0 * * * * *");
    UUID clubs = UUID.fromString("00000000-0000-4000-8000-000000000001");
    UUID source = UUID.fromString("00000000-0000-4000-8000-000000000186");
    when(backend.work(lifecycle.getIncarnationId()))
        .thenReturn(
            new CollectionBackend.Work(
                List.of(
                    manualControl(CONTROL, 2), seasonless(clubs, CollectionFamilyEnum.CLUB_SHEETS)),
                List.of(
                    new CollectionBackend.ValidationWork(source, 7, CollectionProviderEnum.LNV))));
    // When
    tick.run();
    // Then
    verify(backend, times(3)).admit(any());
    verify(passages, times(2)).execute(any());
    verify(qualification).execute(any());
    verify(backend)
        .admit(
            org.mockito.ArgumentMatchers.argThat(
                command -> source.equals(command.sourceBindingId()) && command.revision() == 7));
    verify(backend)
        .admit(
            org.mockito.ArgumentMatchers.argThat(command -> REQUEST.equals(command.requestId())));
  }

  @Test
  @DisplayName("Disabling FFVB preserves LNV discovery, competitions, validation and geocoding")
  void withholdsFfvbBeforeAdmission() {
    // Given
    TaskScheduler restricted = mock(TaskScheduler.class);
    schedule(restricted, lifecycle, CollectionProviderEnum.FFVB);
    UUID lnvCandidate = new UUID(0, 6);
    UUID geocoding = new UUID(0, 7);
    CollectionBackend.ControlWork lnv = competition(8, CollectionFamilyEnum.LNV);
    when(backend.work(lifecycle.getIncarnationId()))
        .thenReturn(
            new CollectionBackend.Work(
                List.of(
                    competition(1),
                    manualControl(new UUID(0, 2), 3),
                    new CollectionBackend.ControlWork(
                        new UUID(0, 3),
                        CollectionFamilyEnum.FFVB,
                        SEASON,
                        1,
                        false,
                        CollectionSeasonStateEnum.PREPARING,
                        REQUEST,
                        CollectionModeEnum.INITIAL_IMPORT,
                        null,
                        null),
                    seasonless(new UUID(0, 4), CollectionFamilyEnum.CLUB_SHEETS),
                    seasonless(geocoding, CollectionFamilyEnum.GEOCODING),
                    lnv),
                List.of(
                    new CollectionBackend.ValidationWork(
                        new UUID(0, 5), 1, CollectionProviderEnum.FFVB),
                    new CollectionBackend.ValidationWork(
                        lnvCandidate, 2, CollectionProviderEnum.LNV))));

    // When
    poll(restricted, "0 */30 * * * *").run();
    poll(restricted, "0 */5 * * * *").run();
    poll(restricted, "0 * * * * *").run();

    // Then
    verify(discovery).currentLnvEntries();
    verify(discovery, never()).currentFfvbEntries();
    assertThat(admissions)
        .extracting(CollectionBackend.StartCycle::controlId)
        .containsExactly(lnv.id(), null, geocoding);
    assertThat(admissions)
        .extracting(CollectionBackend.StartCycle::sourceBindingId)
        .containsExactly(null, lnvCandidate, null);
  }

  @Test
  @DisplayName("Disabling LNV preserves FFVB discovery, competitions and club sheets")
  void withholdsLnvBeforeAdmission() {
    // Given
    TaskScheduler restricted = mock(TaskScheduler.class);
    schedule(restricted, lifecycle, CollectionProviderEnum.LNV);
    CollectionBackend.ControlWork ffvb = competition(1);
    UUID clubs = new UUID(0, 3);
    when(backend.work(lifecycle.getIncarnationId()))
        .thenReturn(
            new CollectionBackend.Work(
                List.of(
                    ffvb,
                    competition(2, CollectionFamilyEnum.LNV),
                    seasonless(clubs, CollectionFamilyEnum.CLUB_SHEETS)),
                List.of(
                    new CollectionBackend.ValidationWork(
                        new UUID(0, 4), 1, CollectionProviderEnum.LNV))));

    // When
    poll(restricted, "0 */30 * * * *").run();
    poll(restricted, "0 */5 * * * *").run();
    poll(restricted, "0 * * * * *").run();

    // Then
    verify(discovery).currentFfvbEntries();
    verify(discovery, never()).currentLnvEntries();
    assertThat(admissions)
        .extracting(CollectionBackend.StartCycle::controlId)
        .containsExactly(ffvb.id(), clubs);
    verifyNoInteractions(qualification);
  }

  @Test
  @DisplayName(
      "A dormant scheduler reconciles unfinished work and leaves pending intent to the backend")
  void rechecksCurrentIntentAfterReactivation() {
    // Given
    TaskScheduler restricted = mock(TaskScheduler.class);
    schedule(restricted, lifecycle, CollectionProviderEnum.FFVB, CollectionProviderEnum.LNV);
    UUID previous = lifecycle.getIncarnationId();
    UUID cancelled = new UUID(0, 1);
    UUID validation = new UUID(0, 2);
    UUID passage = new UUID(0, 3);
    UUID retained = new UUID(0, 4);
    when(backend.runningCycleStartedAt(validation, previous))
        .thenReturn(Optional.of(Instant.EPOCH));
    when(backend.runningCycleStartedAt(passage, previous)).thenReturn(Optional.of(Instant.EPOCH));
    when(backend.work(previous))
        .thenReturn(
            new CollectionBackend.Work(
                List.of(
                    manualControl(retained, 4),
                    manualControl(cancelled, 5),
                    periodicControl(1, CollectionSeasonStateEnum.ACTIVE, passage, null)),
                List.of(),
                List.of(validation)));

    // When
    poll(restricted, "0 * * * * *").run();

    // Then
    verify(restricted, times(2)).schedule(any(Runnable.class), any(Trigger.class));
    verify(backend).interrupt(validation, previous, Instant.EPOCH);
    verify(backend).interrupt(passage, previous, Instant.EPOCH);
    verify(backend, never()).admit(any());
    verifyNoInteractions(discovery, qualification, passages);

    // When acquisition is re-enabled after one pending request was cancelled
    TaskScheduler enabled = mock(TaskScheduler.class);
    CollectorLifecycle restarted = new CollectorLifecycle(backend);
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(1, previous));
    when(backend.register(1, restarted.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(2, restarted.getIncarnationId()));
    restarted.start();
    when(backend.work(restarted.getIncarnationId()))
        .thenReturn(
            new CollectionBackend.Work(List.of(manualControl(retained, 6)), List.of()),
            new CollectionBackend.Work(List.of(), List.of()));
    schedule(enabled, restarted);
    Runnable minute = poll(enabled, "0 * * * * *");
    minute.run();
    minute.run();

    // Then
    assertThat(admissions)
        .singleElement()
        .satisfies(
            command -> {
              assertThat(command.controlId()).isEqualTo(retained);
              assertThat(command.requestId()).isEqualTo(REQUEST);
              assertThat(command.revision()).isEqualTo(6);
            });
  }

  @Test
  @DisplayName(
      "A committed completion whose response is lost permits a later backend-admitted opportunity")
  void pollsAfterLostCompletion() {
    // Given
    Runnable poll = poll(timer, "0 */5 * * * *");
    when(backend.work(lifecycle.getIncarnationId()))
        .thenReturn(
            new CollectionBackend.Work(
                List.of(periodicControl(0, CollectionSeasonStateEnum.ACTIVE, null, null)),
                List.of()));
    doThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null))
        .when(passages)
        .execute(any());

    // When
    poll.run();
    poll.run();

    // Then: backend work, not client acknowledgement memory, owns eligibility.
    verify(backend, times(2)).admit(any());
    verify(passages, times(2)).execute(any());
  }

  @Test
  @DisplayName("Six submissions give the seventh control the next turn for its slot")
  void rotatesAtCapacity() {
    // Given
    List<CollectionBackend.ControlWork> controls =
        LongStream.rangeClosed(1, 7).mapToObj(this::competition).toList();
    CollectionBackend.Work work = new CollectionBackend.Work(controls.reversed(), List.of());
    when(backend.work(lifecycle.getIncarnationId())).thenReturn(work);
    Runnable tick = poll(timer, "0 */5 * * * *");

    // When
    availableWorkers = 6;
    tick.run();
    assertThat(admissions).hasSize(6);
    for (int minute : List.of(60, 120)) {
      when(timer.getClock()).thenReturn(atMinute(minute));
      availableWorkers = 1;
      tick.run();
    }

    // Then
    assertThat(admissions.subList(0, 7))
        .extracting(CollectionBackend.StartCycle::controlId)
        .containsExactlyElementsOf(
            controls.stream().map(CollectionBackend.ControlWork::id).toList());
    assertThat(admissions.get(7).controlId()).isEqualTo(controls.getFirst().id());

    // A replacement process starts from its fresh projection, without retaining a pending job.
    CollectorLifecycle restarted = new CollectorLifecycle(backend);
    when(backend.current())
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    when(backend.register(1, restarted.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(2, restarted.getIncarnationId()));
    restarted.start();
    when(backend.work(restarted.getIncarnationId())).thenReturn(work);
    TaskScheduler newTimer = mock(TaskScheduler.class);
    schedule(newTimer, restarted);
    when(newTimer.getClock()).thenReturn(atMinute(180));
    availableWorkers = 1;
    poll(newTimer, "0 */5 * * * *").run();
    assertThat(admissions).hasSize(9);
    assertThat(admissions.getLast().controlId()).isEqualTo(controls.getFirst().id());
    assertThat(admissions.getLast().incarnationId()).isEqualTo(restarted.getIncarnationId());
  }

  @Test
  @DisplayName("Intervening five-minute polls do not consume a later half-hour opportunity")
  void rotatesWhereBothCalendarsAreDue() {
    // Given
    CollectionBackend.ControlWork a = competition(1);
    CollectionBackend.ControlWork b = competition(2);
    when(backend.work(lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Work(List.of(a, b), List.of()));
    Runnable tick = poll(timer, "0 */5 * * * *");
    List<UUID> halfHours = new ArrayList<>();

    // When
    for (int minute = 0; minute <= 90; minute += 5) {
      when(timer.getClock()).thenReturn(atMinute(minute));
      availableWorkers = 1;
      tick.run();
      if (minute % 30 == 0) {
        halfHours.add(admissions.getLast().controlId());
      }
    }

    // Then
    assertThat(admissions).hasSize(19);
    assertThat(admissions.get(1).controlId()).isEqualTo(b.id());
    assertThat(halfHours).containsExactly(a.id(), a.id(), b.id(), b.id());
  }

  @Test
  @DisplayName(
      "A removed validation gives way to current intent and a control can share its UUID with a"
          + " binding")
  void rotatesAcrossCurrentMinuteWork() {
    // Given
    UUID lower = new UUID(0, 5);
    UUID removed = new UUID(0, 10);
    UUID shared = new UUID(0, 20);
    CollectionBackend.Work original =
        new CollectionBackend.Work(
            List.of(manualControl(shared, 1)),
            List.of(new CollectionBackend.ValidationWork(removed, 2, CollectionProviderEnum.LNV)));
    CollectionBackend.Work updated =
        new CollectionBackend.Work(
            List.of(manualControl(shared, 3), manualControl(lower, 1)),
            List.of(new CollectionBackend.ValidationWork(shared, 4, CollectionProviderEnum.LNV)));
    when(backend.work(lifecycle.getIncarnationId())).thenReturn(original, updated, updated);
    Runnable tick = poll(timer, "0 * * * * *");

    // When
    for (int minute = 0; minute < 3; minute++) {
      when(timer.getClock()).thenReturn(atMinute(minute));
      availableWorkers = 1;
      tick.run();
    }

    // Then
    assertThat(admissions)
        .extracting(CollectionBackend.StartCycle::sourceBindingId)
        .containsExactly(removed, null, shared);
    assertThat(admissions)
        .extracting(CollectionBackend.StartCycle::controlId)
        .containsExactly(null, shared, null);
    assertThat(admissions)
        .extracting(CollectionBackend.StartCycle::revision)
        .containsExactly(2L, 3L, 4L);
    assertThat(admissions.get(1).requestId()).isEqualTo(REQUEST);
  }

  @Test
  @DisplayName("A saturated minute poll still reconciles both cycles of its FFVB control")
  void reconcilesPrimaryAndFastCycles() {
    // Given
    availableWorkers = 0;
    UUID fast = UUID.fromString("00000000-0000-4000-8000-000000000186");
    Instant now = Instant.parse("2026-12-05T16:05:00Z");
    UUID incarnation = lifecycle.getIncarnationId();
    when(timer.getClock()).thenReturn(Clock.fixed(now, ZoneOffset.UTC));
    Instant fastStartedAt = now.plusSeconds(1);
    when(backend.runningCycleStartedAt(REQUEST, incarnation)).thenReturn(Optional.of(now));
    when(backend.runningCycleStartedAt(fast, incarnation)).thenReturn(Optional.of(fastStartedAt));
    when(backend.work(incarnation))
        .thenReturn(
            new CollectionBackend.Work(
                List.of(periodicControl(4, CollectionSeasonStateEnum.ACTIVE, REQUEST, fast)),
                List.of(
                    new CollectionBackend.ValidationWork(CONTROL, 1, CollectionProviderEnum.LNV))));

    // When
    poll(timer, "0 * * * * *").run();

    // Then
    verify(backend).interrupt(REQUEST, incarnation, now);
    verify(backend).interrupt(fast, incarnation, fastStartedAt);
    verify(backend, never()).admit(any());
  }

  @Test
  @DisplayName("Discovery is independent of seasons and lenient triggers skip overrun firings")
  void skipsOverrunFirings() {
    // Given
    Instant now = Instant.parse("2026-10-24T10:00:00Z");
    SimpleTriggerContext context = new SimpleTriggerContext(Clock.fixed(now, ZoneOffset.UTC));
    org.mockito.ArgumentCaptor<Trigger> triggers =
        org.mockito.ArgumentCaptor.forClass(Trigger.class);

    // When
    verify(timer, times(4)).schedule(any(Runnable.class), triggers.capture());
    List<Instant> initial =
        triggers.getAllValues().stream().map(trigger -> trigger.nextExecution(context)).toList();
    context.update(now, now, Instant.parse("2026-10-24T10:40:01Z"));
    List<Instant> afterOverrun =
        triggers.getAllValues().stream().map(trigger -> trigger.nextExecution(context)).toList();

    // Then
    assertThat(initial)
        .containsExactlyInAnyOrder(
            Instant.parse("2026-10-24T10:30:00Z"),
            Instant.parse("2026-10-24T10:30:00Z"),
            Instant.parse("2026-10-24T10:05:00Z"),
            Instant.parse("2026-10-24T10:01:00Z"));
    assertThat(afterOverrun)
        .containsExactlyInAnyOrder(
            Instant.parse("2026-10-24T11:00:00Z"),
            Instant.parse("2026-10-24T11:00:00Z"),
            Instant.parse("2026-10-24T10:45:00Z"),
            Instant.parse("2026-10-24T10:41:00Z"));
  }

  private CollectionBackend.ControlWork seasonless(UUID id, CollectionFamilyEnum family) {
    return new CollectionBackend.ControlWork(
        id, family, null, 0, true, null, null, null, null, null);
  }

  private CollectionBackend.ControlWork competition(long id) {
    return competition(id, CollectionFamilyEnum.FFVB);
  }

  private CollectionBackend.ControlWork competition(long id, CollectionFamilyEnum family) {
    return new CollectionBackend.ControlWork(
        new UUID(0, id),
        family,
        new UUID(1, id),
        0,
        true,
        CollectionSeasonStateEnum.ACTIVE,
        null,
        null,
        null,
        null);
  }

  private static Clock atMinute(int minute) {
    return Clock.fixed(Instant.EPOCH.plusSeconds(minute * 60L), ZoneOffset.UTC);
  }

  private CollectionBackend.Work pendingWork(boolean validation) {
    if (validation) {
      return new CollectionBackend.Work(
          List.of(),
          List.of(new CollectionBackend.ValidationWork(CONTROL, 0, CollectionProviderEnum.LNV)));
    }
    return new CollectionBackend.Work(List.of(manualControl(CONTROL, 0)), List.of());
  }

  private CollectionBackend.ControlWork manualControl(UUID id, long revision) {
    return new CollectionBackend.ControlWork(
        id,
        CollectionFamilyEnum.FFVB,
        SEASON,
        revision,
        true,
        CollectionSeasonStateEnum.ACTIVE,
        REQUEST,
        CollectionModeEnum.MANUAL,
        null,
        null);
  }

  private CollectionBackend.ControlWork periodicControl(
      long revision, CollectionSeasonStateEnum seasonState, UUID primary, UUID fast) {
    return new CollectionBackend.ControlWork(
        CONTROL,
        CollectionFamilyEnum.FFVB,
        SEASON,
        revision,
        true,
        seasonState,
        null,
        null,
        primary,
        fast);
  }

  @BeforeEach
  void startScheduler() {
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    lifecycle.start();
    when(backend.admit(any()))
        .thenAnswer(
            call -> {
              CollectionBackend.StartCycle command = call.getArgument(0);
              admissions.add(command);
              return command.sourceBindingId() == null
                  ? runningControl(command)
                  : runningCandidate(command, CANDIDATE);
            });
    schedule(timer, lifecycle);
  }

  private void schedule(
      TaskScheduler timer, CollectorLifecycle collector, CollectionProviderEnum... disabled) {
    when(timer.getClock()).thenReturn(atMinute(0));
    new AcquisitionScheduler(
            timer,
            task -> {
              if (availableWorkers == 0) {
                throw new TaskRejectedException("Test workers occupied");
              }
              availableWorkers--;
              task.run();
            },
            collector,
            discovery,
            passages,
            qualification,
            new AcquisitionScheduleProperties(Set.of(disabled)))
        .start();
  }
}
