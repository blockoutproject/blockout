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

import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
  private final ProviderPages pages = mock(ProviderPages.class);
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
    verify(passages, never()).execute(any());
    verifyNoInteractions(qualification);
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
    verify(passages, never()).execute(any());
    verifyNoInteractions(qualification);
    verifyNoInteractions(pages);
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
    verify(passages, never()).execute(any());
    verifyNoInteractions(qualification);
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
    verifyNoInteractions(qualification);
    verifyNoInteractions(pages);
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
    UUID locations = UUID.fromString("00000000-0000-4000-8000-000000000001");
    UUID source = UUID.fromString("00000000-0000-4000-8000-000000000186");
    when(backend.work(lifecycle.getIncarnationId()))
        .thenReturn(
            new CollectionBackend.Work(
                List.of(
                    manualControl(CONTROL, 2),
                    new CollectionBackend.ControlWork(
                        locations,
                        CollectionFamilyEnum.GEOCODING,
                        null,
                        0,
                        true,
                        null,
                        null,
                        null,
                        null,
                        null)),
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
  @DisplayName("Only the competition tick admits periodic LNV work")
  void separatesPeriodicPolls() {
    // Given
    Runnable minute = poll(timer, "0 * * * * *");
    Runnable competition = poll(timer, "0 */5 * * * *");
    CollectionBackend.ControlWork lnv = competition(2);
    when(backend.work(lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Work(List.of(lnv), List.of()));

    // When
    minute.run();
    competition.run();
    minute.run();

    // Then
    assertThat(admissions)
        .extracting(CollectionBackend.StartCycle::controlId)
        .containsExactly(lnv.id());
  }

  @Test
  @DisplayName("Concurrent polls serve LNV while a live FFVB worker retains its only passage")
  void preservesBlockedFfvbPassage() throws Exception {
    // Given
    CompetitionSource ffvb = mock(CompetitionSource.class);
    when(ffvb.schedules(CollectionFamilyEnum.FFVB)).thenReturn(true);
    DiscoverSeasonSources discovery = mock(DiscoverSeasonSources.class);
    when(discovery.getSources())
        .thenReturn(
            Map.of(
                CollectionProviderEnum.FFVB,
                ffvb,
                CollectionProviderEnum.LNV,
                mock(CompetitionSource.Ordinary.class)));
    TaskScheduler ticks = mock(TaskScheduler.class);
    when(ticks.getClock()).thenReturn(atMinute(5));
    new AcquisitionScheduler(ticks, Runnable::run, lifecycle, discovery, passages, qualification)
        .start();
    Runnable minute = poll(ticks, "0 * * * * *");
    Runnable fiveMinutes = poll(ticks, "0 */5 * * * *");
    CollectionBackend.ControlWork lnv = competition(2);
    CollectionBackend.Role role =
        new CollectionBackend.Role(
            UUID.randomUUID(), CollectionTargetKindEnum.CALENDAR, UUID.randomUUID(), "page", false);
    CompletableFuture<UUID> started = new CompletableFuture<>();
    CompletableFuture<Void> release = new CompletableFuture<>();
    try (ExecutorService workers = Executors.newFixedThreadPool(3)) {
      Future<?> held =
          workers.submit(
              () ->
                  lifecycle.runCycle(
                      CONTROL,
                      null,
                      1,
                      null,
                      List.of(role),
                      context -> {
                        started.complete(context.getCycle().id());
                        release.join();
                        lifecycle.complete(context, ticks.getClock().instant());
                      }));
      UUID cycle;
      try {
        cycle = started.get(10, TimeUnit.SECONDS);
        CollectionBackend.ControlWork running =
            new CollectionBackend.ControlWork(
                CONTROL,
                CollectionFamilyEnum.FFVB,
                SEASON,
                2,
                true,
                CollectionSeasonStateEnum.ACTIVE,
                null,
                null,
                cycle,
                null);
        CyclicBarrier polls = new CyclicBarrier(2);
        when(backend.work(lifecycle.getIncarnationId()))
            .thenAnswer(
                call -> {
                  polls.await(10, TimeUnit.SECONDS);
                  return new CollectionBackend.Work(List.of(running, lnv), List.of());
                });

        // When
        Future<?> reconciliation = workers.submit(minute);
        Future<?> periodic = workers.submit(fiveMinutes);
        reconciliation.get(10, TimeUnit.SECONDS);
        periodic.get(10, TimeUnit.SECONDS);

        // Then
        assertThat(held.isDone()).isFalse();
        verify(passages).execute(any());
        verify(backend, never()).runningCycleStartedAt(any(), any());
        verify(backend, never()).interrupt(any(), any(), any());
      } finally {
        release.complete(null);
      }
      held.get(10, TimeUnit.SECONDS);
      verify(backend).complete(cycle, ticks.getClock().instant());
      assertThat(admissions)
          .extracting(CollectionBackend.StartCycle::controlId)
          .containsExactly(CONTROL, lnv.id());
    }
  }

  @Test
  @DisplayName("An owned LNV passage permits one follow-up on a competition tick")
  void evaluatesLnvFollowUp() {
    // Given
    Runnable competition = poll(timer, "0 */5 * * * *");
    when(timer.getClock()).thenReturn(atMinute(5));

    // When
    lifecycle.runCycle(
        CONTROL,
        null,
        2,
        null,
        primary -> {
          UUID cycle = primary.getCycle().id();
          CollectionBackend.ControlWork free =
              periodicControl(2, CollectionSeasonStateEnum.ACTIVE, cycle, null);
          when(backend.work(lifecycle.getIncarnationId()))
              .thenReturn(new CollectionBackend.Work(List.of(free), List.of()));
          competition.run();
        });

    // Then
    assertThat(admissions)
        .extracting(CollectionBackend.StartCycle::controlId)
        .containsExactly(CONTROL, CONTROL);
    verify(passages).execute(any());
    verify(backend, never()).runningCycleStartedAt(any(), any());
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
    for (int minute : List.of(120, 240)) {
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
    when(newTimer.getClock()).thenReturn(atMinute(360));
    availableWorkers = 1;
    poll(newTimer, "0 */5 * * * *").run();
    assertThat(admissions).hasSize(9);
    assertThat(admissions.getLast().controlId()).isEqualTo(controls.getFirst().id());
    assertThat(admissions.getLast().incarnationId()).isEqualTo(restarted.getIncarnationId());
  }

  @ParameterizedTest(name = "previous unconstrained polls - {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("One worker serves both controls on half-hour, hourly and two-hour opportunities")
  void rotatesWhereBothCalendarsAreDue(boolean afterFullCapacity) {
    // Given
    CollectionBackend.ControlWork a = competition(1);
    CollectionBackend.ControlWork b = competition(2);
    when(backend.work(lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Work(List.of(a, b), List.of()));
    Runnable tick = poll(timer, "0 */5 * * * *");
    List<UUID> halfHours = new ArrayList<>();
    if (afterFullCapacity) {
      for (int minute : List.of(0, 60)) {
        when(timer.getClock()).thenReturn(atMinute(minute));
        tick.run();
      }
      assertThat(admissions).hasSize(4);
      admissions.clear();
    }

    // When
    for (int minute = 0; minute <= 120; minute += 5) {
      when(timer.getClock()).thenReturn(atMinute(24 * 60 + minute));
      availableWorkers = 1;
      tick.run();
      if (minute % 30 == 0) {
        halfHours.add(admissions.getLast().controlId());
      }
    }

    // Then
    assertThat(admissions).hasSize(25);
    assertThat(admissions.get(1).controlId()).isEqualTo(b.id());
    assertThat(halfHours).containsExactly(a.id(), a.id(), b.id(), b.id(), b.id());
  }

  @Test
  @DisplayName("A fully served intervening hour cannot consume the next two-hour turn")
  void preservesTwoHourTurn() {
    // Given
    CollectionBackend.ControlWork a = competition(1);
    CollectionBackend.ControlWork b = competition(2);
    CollectionBackend.Work both = new CollectionBackend.Work(List.of(a, b), List.of());
    when(backend.work(lifecycle.getIncarnationId()))
        .thenReturn(both, new CollectionBackend.Work(List.of(b), List.of()), both);
    Runnable tick = poll(timer, "0 */5 * * * *");

    // When
    for (int minute : List.of(0, 60, 120)) {
      when(timer.getClock()).thenReturn(atMinute(minute));
      availableWorkers = 1;
      tick.run();
    }

    // Then
    assertThat(admissions)
        .extracting(CollectionBackend.StartCycle::controlId)
        .containsExactly(a.id(), b.id(), b.id());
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
  @DisplayName("A saturated minute poll reconciles both cycles even when the provider is absent")
  void reconcilesPrimaryAndFastCycles() {
    // Given
    availableWorkers = 0;
    when(passages.supports(CollectionFamilyEnum.LNV)).thenReturn(false);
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
    verify(timer, times(3)).schedule(any(Runnable.class), triggers.capture());
    List<Instant> initial =
        triggers.getAllValues().stream().map(trigger -> trigger.nextExecution(context)).toList();
    context.update(now, now, Instant.parse("2026-10-24T10:40:01Z"));
    List<Instant> afterOverrun =
        triggers.getAllValues().stream().map(trigger -> trigger.nextExecution(context)).toList();

    // Then
    assertThat(initial)
        .containsExactlyInAnyOrder(
            Instant.parse("2026-10-24T10:30:00Z"),
            Instant.parse("2026-10-24T10:05:00Z"),
            Instant.parse("2026-10-24T10:01:00Z"));
    assertThat(afterOverrun)
        .containsExactlyInAnyOrder(
            Instant.parse("2026-10-24T11:00:00Z"),
            Instant.parse("2026-10-24T10:45:00Z"),
            Instant.parse("2026-10-24T10:41:00Z"));
  }

  private CollectionBackend.ControlWork competition(long id) {
    return new CollectionBackend.ControlWork(
        new UUID(0, id),
        CollectionFamilyEnum.LNV,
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
        CollectionFamilyEnum.LNV,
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
        CollectionFamilyEnum.LNV,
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
    when(passages.supports(any())).thenReturn(true);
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
    when(timer.getClock()).thenReturn(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    schedule(timer, lifecycle);
  }

  private void schedule(TaskScheduler timer, CollectorLifecycle collector) {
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
            CompetitionSourceFixture.discovery(pages, backend, collector, Clock.systemUTC()),
            passages,
            qualification)
        .start();
  }
}
