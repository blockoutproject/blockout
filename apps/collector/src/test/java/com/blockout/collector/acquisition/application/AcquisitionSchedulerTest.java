package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.CollectionCycleFixture.runningCandidate;
import static com.blockout.collector.acquisition.application.CollectionCycleFixture.runningControl;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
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
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.scheduling.support.SimpleTriggerContext;

/** Native trigger time and dispatch are controlled; provider interpretation has separate tests. */
@DisplayName("Native acquisition scheduling")
class AcquisitionSchedulerTest {
  private static final UUID SEASON = UUID.fromString("00000000-0000-4000-8000-000000000183");
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000184");
  private static final UUID REQUEST = UUID.fromString("00000000-0000-4000-8000-000000000185");
  private final CollectionBackend backend = mock(CollectionBackend.class);
  private final CollectPassage passages = mock(CollectPassage.class);
  private final QualifySource qualification = mock(QualifySource.class);
  private final DiscoverSeasonSources discovery = mock(DiscoverSeasonSources.class);
  private final TaskScheduler timer = mock(TaskScheduler.class);
  private final CollectorLifecycle lifecycle = new CollectorLifecycle(backend);

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("A later ordinary poll remains eligible when admission and runtime inspection fail")
  void preservesDefiniteAdmissionRefusal(boolean validation) {
    // Given
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    lifecycle.start();
    AcquisitionScheduler scheduler =
        new AcquisitionScheduler(
            timer, new SyncTaskExecutor(), lifecycle, discovery, passages, qualification);
    scheduler.start();
    org.mockito.ArgumentCaptor<Runnable> scheduled =
        org.mockito.ArgumentCaptor.forClass(Runnable.class);
    verify(timer, times(3)).schedule(scheduled.capture(), any(Trigger.class));
    List<Runnable> tasks = scheduled.getAllValues();
    CollectionBackend.Work work =
        new CollectionBackend.Work(
            validation
                ? List.of()
                : List.of(
                    new CollectionBackend.ControlWork(
                        CONTROL,
                        CollectionFamilyEnum.FFVB,
                        SEASON,
                        0,
                        true,
                        CollectionSeasonStateEnum.ACTIVE,
                        REQUEST,
                        CollectionModeEnum.MANUAL,
                        null,
                        null)),
            validation ? List.of(new CollectionBackend.ValidationWork(CONTROL, 0)) : List.of());
    when(backend.work(lifecycle.getIncarnationId())).thenReturn(work);
    doThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.CONFLICT, null))
        .when(backend)
        .admit(any());
    when(backend.current())
        .thenThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null));

    // When an operator revision change causes a definite refusal and its secondary read fails.
    tasks.get(2).run();
    doReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()))
        .when(backend)
        .current();
    tasks.get(2).run();

    // Then: fresh ordinary opportunities remain possible after definite refusal, without supplier
    // work.
    verify(backend, times(2)).admit(any());
    verifyNoInteractions(passages, qualification);
  }

  @Test
  @DisplayName("A superseded work poll stops subsequent ticks without registering again")
  void stopsSupersededWork() {
    // Given
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    lifecycle.start();
    AcquisitionScheduler scheduler =
        new AcquisitionScheduler(
            timer, new SyncTaskExecutor(), lifecycle, discovery, passages, qualification);
    scheduler.start();
    org.mockito.ArgumentCaptor<Runnable> scheduled =
        org.mockito.ArgumentCaptor.forClass(Runnable.class);
    verify(timer, times(3)).schedule(scheduled.capture(), any(Trigger.class));
    List<Runnable> tasks = scheduled.getAllValues();
    when(backend.work(lifecycle.getIncarnationId()))
        .thenThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.CONFLICT, null));
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(2, REQUEST));

    // When
    tasks.get(1).run();
    tasks.get(1).run();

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
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    lifecycle.start();
    AcquisitionScheduler scheduler =
        new AcquisitionScheduler(
            timer, new SyncTaskExecutor(), lifecycle, discovery, passages, qualification);
    scheduler.start();
    org.mockito.ArgumentCaptor<Runnable> scheduled =
        org.mockito.ArgumentCaptor.forClass(Runnable.class);
    verify(timer, times(3)).schedule(scheduled.capture(), any(Trigger.class));
    List<Runnable> tasks = scheduled.getAllValues();
    CollectionBackend.Work work =
        new CollectionBackend.Work(
            validation
                ? List.of()
                : List.of(
                    new CollectionBackend.ControlWork(
                        CONTROL,
                        CollectionFamilyEnum.FFVB,
                        SEASON,
                        0,
                        true,
                        CollectionSeasonStateEnum.ACTIVE,
                        REQUEST,
                        CollectionModeEnum.MANUAL,
                        null,
                        null)),
            validation ? List.of(new CollectionBackend.ValidationWork(CONTROL, 0)) : List.of());
    when(backend.work(lifecycle.getIncarnationId())).thenReturn(work);
    doThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null))
        .when(backend)
        .admit(any());

    // When
    tasks.get(2).run();
    tasks.get(2).run();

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
      "Competition ticks admit fresh configuration and skip an overrun until the next ordinary tick")
  void admitsCurrentRevisionAfterRunningWork(
      CollectionSeasonStateEnum seasonState, CapturedOutput output) {
    // Given
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    lifecycle.start();
    when(backend.admit(any())).thenAnswer(call -> runningControl(call.getArgument(0)));
    AcquisitionScheduler scheduler =
        new AcquisitionScheduler(
            timer, new SyncTaskExecutor(), lifecycle, discovery, passages, qualification);
    scheduler.start();
    org.mockito.ArgumentCaptor<Runnable> scheduled =
        org.mockito.ArgumentCaptor.forClass(Runnable.class);
    verify(timer)
        .schedule(
            scheduled.capture(),
            argThat(
                (Trigger trigger) ->
                    trigger instanceof CronTrigger cron
                        && "0 */5 * * * *".equals(cron.getExpression())));
    CollectionBackend.ControlWork running =
        new CollectionBackend.ControlWork(
            CONTROL,
            CollectionFamilyEnum.FFVB,
            SEASON,
            3,
            true,
            seasonState,
            null,
            null,
            REQUEST,
            null);
    CollectionBackend.ControlWork eligible =
        new CollectionBackend.ControlWork(
            CONTROL,
            CollectionFamilyEnum.FFVB,
            SEASON,
            4,
            true,
            seasonState,
            null,
            null,
            null,
            null);
    when(backend.work(lifecycle.getIncarnationId()))
        .thenReturn(
            new CollectionBackend.Work(List.of(running), List.of()),
            new CollectionBackend.Work(List.of(eligible), List.of()));
    // When
    scheduled.getValue().run();
    scheduled.getValue().run();

    // Then
    verify(backend)
        .admit(
            org.mockito.ArgumentMatchers.argThat(
                command -> command.controlId().equals(CONTROL) && command.revision() == 4));
    verify(passages).execute(any());
    verifyNoInteractions(discovery, qualification);
    assertThat(output).containsOnlyOnce("running_passage").contains(REQUEST.toString());
  }

  @Test
  @DisplayName(
      "The minute tick admits pending, seasonless and exact candidate work, without promising a start time")
  void admitsEachEligibleMinuteScope() {
    // Given
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    lifecycle.start();
    CollectionBackend.Candidate candidate =
        new CollectionBackend.Candidate(
            URI.create("https://lnv-web.dataproject.com/CompetitionHome.aspx?ID=901"),
            "2026/2027",
            CollectionProviderEnum.LNV,
            "901");
    when(backend.admit(any()))
        .thenAnswer(
            call -> {
              CollectionBackend.StartCycle command = call.getArgument(0);
              return command.sourceBindingId() == null
                  ? runningControl(command)
                  : runningCandidate(command, candidate);
            });
    AcquisitionScheduler scheduler =
        new AcquisitionScheduler(
            timer, new SyncTaskExecutor(), lifecycle, discovery, passages, qualification);
    scheduler.start();
    org.mockito.ArgumentCaptor<Runnable> scheduled =
        org.mockito.ArgumentCaptor.forClass(Runnable.class);
    verify(timer, times(3)).schedule(scheduled.capture(), any(Trigger.class));
    List<Runnable> tasks = scheduled.getAllValues();
    UUID clubs = UUID.fromString("00000000-0000-4000-8000-000000000001");
    UUID source = UUID.fromString("00000000-0000-4000-8000-000000000186");
    when(backend.work(lifecycle.getIncarnationId()))
        .thenReturn(
            new CollectionBackend.Work(
                List.of(
                    new CollectionBackend.ControlWork(
                        CONTROL,
                        CollectionFamilyEnum.FFVB,
                        SEASON,
                        2,
                        true,
                        CollectionSeasonStateEnum.ACTIVE,
                        REQUEST,
                        CollectionModeEnum.MANUAL,
                        null,
                        null),
                    new CollectionBackend.ControlWork(
                        clubs,
                        CollectionFamilyEnum.CLUB_SHEETS,
                        null,
                        0,
                        true,
                        null,
                        null,
                        null,
                        null,
                        null)),
                List.of(new CollectionBackend.ValidationWork(source, 7))));
    // When
    tasks.get(2).run();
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
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    lifecycle.start();
    when(backend.admit(any())).thenAnswer(call -> runningControl(call.getArgument(0)));
    AcquisitionScheduler scheduler =
        new AcquisitionScheduler(
            timer, new SyncTaskExecutor(), lifecycle, discovery, passages, qualification);
    scheduler.start();
    org.mockito.ArgumentCaptor<Runnable> scheduled =
        org.mockito.ArgumentCaptor.forClass(Runnable.class);
    verify(timer, times(3)).schedule(scheduled.capture(), any(Trigger.class));
    Runnable poll = scheduled.getAllValues().get(1);
    when(backend.work(lifecycle.getIncarnationId()))
        .thenReturn(
            new CollectionBackend.Work(
                List.of(
                    new CollectionBackend.ControlWork(
                        CONTROL,
                        CollectionFamilyEnum.FFVB,
                        SEASON,
                        0,
                        true,
                        CollectionSeasonStateEnum.ACTIVE,
                        null,
                        null,
                        null,
                        null)),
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
  @DisplayName("Reconciles both exact running cycles of one FFVB control")
  void reconcilesPrimaryAndFastCycles() {
    UUID fast = UUID.fromString("00000000-0000-4000-8000-000000000186");
    Instant now = Instant.parse("2026-12-05T16:05:00Z");
    UUID incarnation = lifecycle.getIncarnationId();
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, incarnation))
        .thenReturn(new CollectionBackend.Runtime(1, incarnation));
    lifecycle.start();
    when(timer.getClock()).thenReturn(Clock.fixed(now, ZoneOffset.UTC));
    Instant fastStartedAt = now.plusSeconds(1);
    when(backend.runningCycleStartedAt(REQUEST, incarnation)).thenReturn(Optional.of(now));
    when(backend.runningCycleStartedAt(fast, incarnation)).thenReturn(Optional.of(fastStartedAt));
    when(backend.work(incarnation))
        .thenReturn(
            new CollectionBackend.Work(
                List.of(
                    new CollectionBackend.ControlWork(
                        CONTROL,
                        CollectionFamilyEnum.FFVB,
                        SEASON,
                        4,
                        true,
                        CollectionSeasonStateEnum.ACTIVE,
                        null,
                        null,
                        REQUEST,
                        fast)),
                List.of()));
    new AcquisitionScheduler(
            timer, new SyncTaskExecutor(), lifecycle, discovery, passages, qualification)
        .start();
    var scheduled = org.mockito.ArgumentCaptor.forClass(Runnable.class);
    verify(timer, times(3)).schedule(scheduled.capture(), any(Trigger.class));

    scheduled.getAllValues().get(2).run();

    verify(backend).interrupt(REQUEST, incarnation, now);
    verify(backend).interrupt(fast, incarnation, fastStartedAt);
    verify(backend, never()).admit(any());
  }

  @Test
  @DisplayName("Discovery is independent of seasons and lenient triggers skip overrun firings")
  void skipsOverrunFirings() {
    // Given
    CollectorLifecycle lifecycle = mock(CollectorLifecycle.class);
    when(lifecycle.isActive()).thenReturn(true);
    DiscoverSeasonSources discovery = mock(DiscoverSeasonSources.class);
    TaskScheduler timer = mock(TaskScheduler.class);
    AcquisitionScheduler scheduler =
        new AcquisitionScheduler(
            timer,
            new SyncTaskExecutor(),
            lifecycle,
            discovery,
            mock(CollectPassage.class),
            mock(QualifySource.class));
    Instant now = Instant.parse("2026-10-24T10:00:00Z");
    SimpleTriggerContext context = new SimpleTriggerContext(Clock.fixed(now, ZoneOffset.UTC));
    org.mockito.ArgumentCaptor<Trigger> triggers =
        org.mockito.ArgumentCaptor.forClass(Trigger.class);
    org.mockito.ArgumentCaptor<Runnable> scheduled =
        org.mockito.ArgumentCaptor.forClass(Runnable.class);

    // When
    scheduler.start();
    verify(timer, times(3)).schedule(scheduled.capture(), triggers.capture());
    scheduled.getAllValues().getFirst().run();
    List<Instant> initial =
        triggers.getAllValues().stream().map(trigger -> trigger.nextExecution(context)).toList();
    context.update(now, now, Instant.parse("2026-10-24T10:40:01Z"));
    List<Instant> afterOverrun =
        triggers.getAllValues().stream().map(trigger -> trigger.nextExecution(context)).toList();

    // Then
    verify(discovery).currentEntries();
    assertThat(initial)
        .containsExactly(
            Instant.parse("2026-10-24T10:30:00Z"),
            Instant.parse("2026-10-24T10:05:00Z"),
            Instant.parse("2026-10-24T10:01:00Z"));
    assertThat(afterOverrun)
        .containsExactly(
            Instant.parse("2026-10-24T11:00:00Z"),
            Instant.parse("2026-10-24T10:45:00Z"),
            Instant.parse("2026-10-24T10:41:00Z"));
  }
}
