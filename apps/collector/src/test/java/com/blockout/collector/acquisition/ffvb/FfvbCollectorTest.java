package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.blockout.collector.acquisition.application.CollectPassage;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.Access;
import com.blockout.collector.acquisition.application.CollectionBackend.ControlWork;
import com.blockout.collector.acquisition.application.CollectionBackend.Fact;
import com.blockout.collector.acquisition.application.CollectionBackend.Facts;
import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Reservation;
import com.blockout.collector.acquisition.application.CollectionBackend.ReserveExchange;
import com.blockout.collector.acquisition.application.CollectionBackend.ScopeFailure;
import com.blockout.collector.acquisition.application.CollectionBackend.Work;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.CollectorLifecycle.AdmittedCycle;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.QualifySource;
import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
import com.blockout.collector.acquisition.ffvb.FfvbSourceDiscovery.Directory;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient.Attempt;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.ExchangeHoldEnum;
import com.blockout.collector.generated.ingestion.model.ExchangeOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ExchangePurposeEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.message.BasicHttpResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.TaskScheduler;

@DisplayName("Single FFVB wake across physical exchanges")
class FfvbCollectorTest {
  private static final Instant NOW = Instant.parse("2026-10-24T16:00:00Z");
  private final Clock clock = mock(Clock.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final CollectionBackend backend = mock(CollectionBackend.class);
  private final CollectorLifecycle lifecycle = mock(CollectorLifecycle.class);
  private final FfvbSourceDiscovery source = mock(FfvbSourceDiscovery.class);
  private final Directory directory = mock(Directory.class);
  private final Attempt attempt = mock(Attempt.class);
  private final UUID runtime = UUID.randomUUID();
  private final UUID reservation = UUID.randomUUID();
  private final FfvbRequestBudget budget = new FfvbRequestBudget(clock, meters, null);
  private final DiscoverSeasonSources discovery = mock(DiscoverSeasonSources.class);
  private final TaskScheduler timer = mock(TaskScheduler.class);
  private final SyncTaskExecutor executor = spy(new SyncTaskExecutor());
  private final CollectPassage passages = mock(CollectPassage.class);
  private final FfvbCollector collector = collector(budget);

  private FfvbCollector collector(FfvbRequestBudget requests) {
    return new FfvbCollector(
        lifecycle,
        backend,
        source,
        discovery,
        new QualifySource(discovery, lifecycle, clock),
        passages,
        mock(FfvbClubSheets.class),
        requests,
        meters,
        timer,
        executor,
        clock);
  }

  @ParameterizedTest
  @CsvSource({"3, 0, 60, 0", "2, 1, 60, 0", "2, 0, 0, 0", "2, 0, 60, 1"})
  @DisplayName(
      "Only the current registration, count and time allow qualification to reach selection")
  void guardsPilot(long revision, long starts, long remaining, int selections) {
    // Given
    when(lifecycle.isActive()).thenReturn(true);
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(revision, runtime));
    ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
    collector(new FfvbRequestBudget(clock, meters, permission(starts, remaining))).start();
    verify(timer).schedule(tick.capture(), eq(NOW));

    // When
    tick.getValue().run();

    // Then
    verify(lifecycle, times(selections)).work();
    verify(backend, never()).reserve(any());
    verify(timer, times(1)).schedule(any(Runnable.class), any(Instant.class));
  }

  private static FfvbPilotProperties permission(long starts, long remaining) {
    return new FfvbPilotProperties(
        2,
        starts,
        6,
        NOW.plusSeconds(remaining),
        UUID.randomUUID(),
        Map.of(
            CollectionSourceScopeEnum.NATIONAL, UUID.randomUUID(),
            CollectionSourceScopeEnum.REGIONAL, UUID.randomUUID(),
            CollectionSourceScopeEnum.DEPARTMENTAL, UUID.randomUUID()));
  }

  @Test
  @DisplayName("An expired probe after admission is a non-send without a provider hold")
  void expiresBeforeTransport() {
    // Given
    FfvbRequestBudget requests = new FfvbRequestBudget(clock, meters, permission(0, 5));
    Access probe = new Access(14000, 0, 0, false, true, null, null, null, List.of());
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(2, runtime));
    requests.getPilot().check(backend, runtime, probe);
    ReserveExchange command =
        new ReserveExchange(
            runtime,
            CollectionProviderEnum.FFVB,
            ExchangePurposeEnum.PUBLICATION,
            UUID.randomUUID(),
            1L,
            null,
            null,
            null,
            List.of());
    FfvbRequestBudget.Turn turn =
        requests.reserve(backend, probe, command, null, UUID.randomUUID());
    when(attempt.startedAt()).thenReturn(null);
    when(attempt.send(any(), any()))
        .thenAnswer(
            _ -> {
              requests.beforeStart(() -> when(clock.instant()).thenReturn(NOW.plusSeconds(5)));
              throw new AssertionError("Expired permission reached the provider");
            });

    // When
    assertThatThrownBy(() -> turn.run(_ -> requests.read(attempt, 3)))
        .isInstanceOf(PermitUnavailable.class);

    // Then
    verify(backend)
        .report(
            argThat(
                r ->
                    r.outcome() == ExchangeOutcomeEnum.NOT_SENT
                        && r.startedAt() == null
                        && r.hold() == null));
  }

  @BeforeEach
  void prepare() {
    when(clock.instant()).thenReturn(NOW);
    when(lifecycle.getIncarnationId()).thenReturn(runtime);
    when(lifecycle.work()).thenReturn(new Work(List.of(), List.of()));
    when(backend.access(runtime, CollectionProviderEnum.FFVB))
        .thenReturn(new Access(14000, 0, 0, false, false, null, null, null, List.of()));
    when(backend.reserve(any())).thenReturn(new Reservation(reservation, List.of()));
    when(source.directories(any(), any())).thenReturn(List.of(directory));
    when(directory.url()).thenReturn(URI.create("https://synthetic.invalid/directory"));
    when(directory.due()).thenReturn(NOW);
    when(directory.next())
        .thenAnswer(
            _ -> {
              try {
                budget.read(attempt, 3);
              } catch (UncheckedIOException refused) {
                return true;
              }
              return true;
            });
    when(attempt.startedAt()).thenReturn(NOW);
  }

  @Test
  @DisplayName(
      "Saturation reports one deferred FFVB selection and polls current work a minute later")
  void defersSaturatedSelection() {
    // Given
    when(lifecycle.isActive()).thenReturn(true);
    when(source.directories(any(), any())).thenReturn(List.of());
    doThrow(new TaskRejectedException("busy"))
        .doCallRealMethod()
        .when(executor)
        .execute(any(Runnable.class));
    ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
    collector.start();
    verify(timer).schedule(tick.capture(), eq(NOW));
    Logger logger = (Logger) LoggerFactory.getLogger(FfvbCollector.class);
    ListAppender<ILoggingEvent> events = new ListAppender<>();
    events.start();
    logger.addAppender(events);
    try {
      // When
      tick.getValue().run();

      // Then
      assertThat(events.list)
          .singleElement()
          .satisfies(
              event ->
                  assertThat(event.getKeyValuePairs())
                      .extracting(pair -> pair.key, pair -> pair.value)
                      .contains(
                          tuple("operation", "collection_schedule"),
                          tuple("outcome", "saturated"),
                          tuple("provider", "ffvb"),
                          tuple("collection_deferred_count", 1)));
      verify(lifecycle, never()).work();
      Instant retry = NOW.plusSeconds(60);
      verify(timer).schedule(tick.capture(), eq(retry));
      when(clock.instant()).thenReturn(retry);
      tick.getValue().run();
      verify(lifecycle).work();
      verify(backend, never()).reserve(any());
    } finally {
      logger.detachAppender(events);
      events.stop();
    }
  }

  @Test
  @DisplayName("A rejected candidate page yields one invalid validation after its authorized read")
  void reportsInvalidCandidate() {
    // Given
    UUID cycle = UUID.randomUUID();
    FfvbSourceDiscovery.Traversal traversal = mock(FfvbSourceDiscovery.Traversal.class);
    AdmittedCycle admitted = candidate(cycle, traversal);
    when(traversal.next(any()))
        .thenAnswer(
            _ -> {
              budget.read(attempt, 3);
              throw new FfvbAcquisitionException("Wrong season");
            });

    // When
    collector.step();

    // Then
    verify(backend)
        .reserve(
            argThat(
                command ->
                    command.purpose() == ExchangePurposeEnum.VALIDATION
                        && cycle.equals(command.validationCycleId())));
    verify(lifecycle)
        .validate(
            eq(admitted),
            argThat(
                result ->
                    result.state() == SourceValidationStateEnum.INVALID
                        && result.seasonEvidence() == null));
    verify(lifecycle).release(cycle);
  }

  @Test
  @DisplayName("An unavailable access poll leaves the admitted validation pending without a send")
  void keepsValidationOnFailedPoll() {
    // Given
    UUID cycle = UUID.randomUUID();
    FfvbSourceDiscovery.Traversal traversal = mock(FfvbSourceDiscovery.Traversal.class);
    candidate(cycle, traversal);
    when(traversal.next(any()))
        .thenAnswer(
            _ -> {
              budget.read(attempt, 3);
              return null;
            });
    collector.step();
    when(backend.access(runtime, CollectionProviderEnum.FFVB))
        .thenThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null));
    when(lifecycle.isActive()).thenReturn(true);
    collector.start();
    ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
    verify(timer).schedule(tick.capture(), eq(NOW));

    // When
    tick.getValue().run();

    // Then
    verify(backend).reserve(any());
    verify(lifecycle, never()).release(cycle);
    verify(timer).schedule(any(Runnable.class), eq(NOW.plusSeconds(60)));
  }

  private AdmittedCycle candidate(UUID cycle, FfvbSourceDiscovery.Traversal traversal) {
    UUID binding = UUID.randomUUID();
    CollectionBackend.ValidationWork work =
        new CollectionBackend.ValidationWork(binding, 1, CollectionProviderEnum.FFVB);
    CollectionBackend.Candidate candidate =
        new CollectionBackend.Candidate(
            directory.url(), "2026/2027", CollectionProviderEnum.FFVB, "TEST");
    AdmittedCycle admitted = mock(AdmittedCycle.class);
    when(admitted.getCycle())
        .thenReturn(
            new CollectionBackend.Cycle(cycle, runtime, null, binding, 1, null, null, candidate));
    when(lifecycle.work()).thenReturn(new Work(List.of(), List.of(work)));
    when(lifecycle.begin(null, binding, 1L, null, null)).thenReturn(admitted);
    when(source.directories(any(), any())).thenReturn(List.of());
    when(source.traversal(candidate)).thenReturn(traversal);
    when(attempt.send(any(), any()))
        .thenAnswer(
            _ -> {
              budget.beforeStart(lifecycle::requireActive);
              return new ProviderResponse(new byte[0], candidate.candidateUrl());
            });
    return admitted;
  }

  private static ControlWork openControl(UUID request) {
    return new ControlWork(
        UUID.randomUUID(),
        CollectionFamilyEnum.FFVB,
        UUID.randomUUID(),
        1,
        true,
        CollectionSeasonStateEnum.ACTIVE,
        request,
        request == null ? null : CollectionModeEnum.MANUAL,
        null,
        null);
  }

  private static ControlWork ownedControl(ControlWork open, UUID cycle) {
    return ownedControl(open, cycle, null);
  }

  private static ControlWork ownedControl(ControlWork open, UUID cycle, UUID follow) {
    return new ControlWork(
        open.id(),
        open.family(),
        open.seasonId(),
        follow == null ? 2 : 3,
        true,
        open.seasonState(),
        null,
        null,
        cycle,
        follow);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("Only a confirmed reservation conflict allows another season to continue")
  void isolatesReservationConflict(boolean confirmed) {
    // Given
    List<ControlWork> requested = new ArrayList<>();
    List<ControlWork> running = new ArrayList<>();
    for (String page : List.of("a", "b")) {
      ControlWork open = openControl(UUID.randomUUID());
      UUID control = open.id();
      UUID cycle = UUID.randomUUID();
      requested.add(open);
      running.add(ownedControl(open, cycle));
      AdmittedCycle admitted = mock(AdmittedCycle.class);
      when(admitted.getCycle())
          .thenReturn(
              new CollectionBackend.Cycle(
                  cycle, runtime, control, null, 1, CollectionModeEnum.MANUAL, null, null));
      when(lifecycle.begin(control, null, 1L, open.requestId(), null)).thenReturn(admitted);
      CollectionBackend.Target target =
          CollectionBackend.Target.builder()
              .scopeId(UUID.randomUUID())
              .sourceBindingId(UUID.randomUUID())
              .kind(CollectionTargetKindEnum.CALENDAR)
              .url(URI.create("https://example.invalid/" + page))
              .build();
      when(backend.targets(cycle, 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));
    }
    when(lifecycle.work()).thenReturn(new Work(requested, List.of()), new Work(running, List.of()));
    when(backend.facts(
            eq(runtime),
            eq(running.getFirst().id()),
            anyLong(),
            any(),
            any(),
            any(),
            any(),
            isNull()))
        .thenReturn(new CollectionBackend.Facts(List.of(), null));
    when(source.schedules(CollectionFamilyEnum.FFVB)).thenReturn(true);
    when(source.directories(any(), any())).thenReturn(List.of());
    CollectionBackendFailure refusal =
        new CollectionBackendFailure(
            confirmed
                ? CollectionBackendFailure.Kind.CONFLICT
                : CollectionBackendFailure.Kind.UNCONFIRMED,
            null);
    when(backend.reserve(any())).thenThrow(refusal);

    // When / Then
    if (confirmed) {
      collector.step();
      verify(lifecycle, never()).release(running.getLast().runningCycleId());
      collector.step();
      verify(backend)
          .reserve(argThat(command -> running.getLast().id().equals(command.controlId())));
    } else {
      assertThatThrownBy(collector::step).isSameAs(refusal);
      verify(lifecycle).release(running.getLast().runningCycleId());
      verify(backend).reserve(any());
    }
    verify(lifecycle).release(running.getFirst().runningCycleId());
    verify(backend, never()).report(any());
    verify(source, never()).passage();
  }

  @ParameterizedTest(name = "primary needs CSV = {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("The owner of a self-contained pool closes before its neighbor's export")
  void closesReadyOwner(boolean primaryNeedsCsv) {
    // Given
    ControlWork open = openControl(null);
    UUID control = open.id();
    UUID primary = UUID.randomUUID();
    UUID follow = UUID.randomUUID();
    AdmittedCycle initial = periodic(control, primary, 1);
    AdmittedCycle additional = periodic(control, follow, 2);
    when(source.schedules(CollectionFamilyEnum.FFVB)).thenReturn(true);
    when(source.directories(any(), any())).thenReturn(List.of());
    when(lifecycle.work())
        .thenReturn(
            new Work(List.of(open), List.of()),
            new Work(List.of(ownedControl(open, primary)), List.of()));
    when(lifecycle.begin(eq(control), isNull(), eq(1L), isNull(), any())).thenReturn(initial);
    when(lifecycle.proposeFollowUp()).thenReturn(follow);
    when(passages.observations(any())).thenAnswer(_ -> mock(PassageObservations.class));

    URI seedUrl = FfvbCalendarFixture.publication("SEED");
    URI shared = FfvbCalendarFixture.publication("TEST");
    Fact seed = dueCalendar(seedUrl, "S", NOW.minusSeconds(7200));
    Fact ready = dueCalendar(shared, "AX", NOW.minusSeconds(60));
    Fact deferred = dueCalendar(shared, "BX", NOW.minusSeconds(60));
    Fact early = primaryNeedsCsv ? deferred : ready;
    Fact late = primaryNeedsCsv ? ready : deferred;
    when(backend.facts(eq(runtime), eq(control), anyLong(), any(), any(), any(), any(), isNull()))
        .thenReturn(new Facts(List.of(seed, early), null), new Facts(List.of(early, late), null));
    Grant other = new Grant(follow, 2, 1, late.target(), false);
    when(lifecycle.followUp(control, other)).thenReturn(additional);
    when(backend.reserve(any()))
        .thenReturn(
            new Reservation(reservation, List.of(new Grant(primary, 1, 1, seed.target(), false))),
            new Reservation(
                UUID.randomUUID(),
                List.of(new Grant(primary, 1, 2, early.target(), false), other)));
    String html =
        FfvbCalendarFixture.form("TEST", "DIV")
            + FfvbCalendarFixture.group("AX", "M1")
            + FfvbCalendarFixture.withoutClubs(FfvbCalendarFixture.group("BX", "M2"));
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    when(source.passage()).thenAnswer(_ -> new FfvbPassage(http, clock, meters, new HashMap<>()));
    when(http.page(any())).thenAnswer(_ -> budget.read(attempt, 3));
    when(attempt.send(any(), any()))
        .thenReturn(
            new ProviderResponse(
                FfvbCalendarFixture.group("S", "S1").getBytes(FfvbPage.CHARSET), seedUrl),
            new ProviderResponse(html.getBytes(FfvbPage.CHARSET), shared));
    collector.step();

    // When
    when(clock.instant()).thenReturn(NOW.plusSeconds(14));
    collector.step();

    // Then
    verify(http).page(seedUrl);
    verify(http).page(shared);
    verifyNoMoreInteractions(http);
    verify(lifecycle).complete(primaryNeedsCsv ? additional : initial, NOW.plusSeconds(14));
    verify(lifecycle, never()).complete(eq(primaryNeedsCsv ? initial : additional), any());
  }

  private static Fact dueCalendar(URI url, String pool, Instant due) {
    return Fact.builder()
        .target(FfvbCalendarFixture.target(url, pool))
        .firstEligibleAt(due)
        .pendingStarts(List.of())
        .finalChanges(List.of())
        .build();
  }

  private AdmittedCycle periodic(UUID control, UUID cycle, long order) {
    AdmittedCycle context = mock(AdmittedCycle.class);
    when(context.getCycle())
        .thenReturn(
            new CollectionBackend.Cycle(
                cycle, runtime, control, null, order, CollectionModeEnum.PERIODIC, null, null));
    return context;
  }

  private enum ExportStop {
    REVIEW,
    UNCERTAIN,
    LOST_OWNER,
    PAUSE
  }

  @ParameterizedTest
  @CsvSource({"REVIEW,true", "UNCERTAIN,false", "LOST_OWNER,false", "PAUSE,true"})
  @DisplayName("A pause or review hold retains verified HTML only under the current confirmed GET")
  void retainsHtmlOnReviewHold(ExportStop stop, boolean deliver) {
    // Given one usable result and a second match requiring an export.
    ControlWork open = openControl(UUID.randomUUID());
    UUID cycle = UUID.randomUUID();
    AdmittedCycle admitted = mock(AdmittedCycle.class);
    when(admitted.getCycle())
        .thenReturn(
            new CollectionBackend.Cycle(
                cycle, runtime, open.id(), null, 1, CollectionModeEnum.MANUAL, null, null));
    when(lifecycle.begin(open.id(), null, 1L, open.requestId(), null)).thenReturn(admitted);
    when(lifecycle.work())
        .thenReturn(
            new Work(List.of(open), List.of()),
            new Work(List.of(ownedControl(open, cycle)), List.of()));
    when(source.schedules(CollectionFamilyEnum.FFVB)).thenReturn(true);
    when(source.directories(any(), any())).thenReturn(List.of());
    URI url = FfvbCalendarFixture.publication("TEST");
    CollectionBackend.Target target = FfvbCalendarFixture.target(url, "AX");
    when(backend.targets(cycle, 0))
        .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));
    when(backend.reserve(any()))
        .thenReturn(
            new Reservation(
                reservation, List.of(new CollectionBackend.Grant(cycle, 1, 2, target, false))));
    PassageObservations observations = mock(PassageObservations.class);
    when(passages.observations(admitted)).thenReturn(observations);
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    when(source.passage()).thenReturn(new FfvbPassage(http, clock, meters, new HashMap<>()));
    String html =
        FfvbCalendarFixture.form("TEST", "DIV")
            + FfvbCalendarFixture.group("AX", "M1")
            + FfvbCalendarFixture.withoutClubs(
                FfvbCalendarFixture.fixtures("M2").replace("Journée 01", "Journée 02"));
    when(http.page(url)).thenAnswer(_ -> budget.read(attempt, 3));
    when(attempt.send(any(), any()))
        .thenReturn(new ProviderResponse(html.getBytes(FfvbPage.CHARSET), url, NOW));
    collector.step();
    verifyNoInteractions(observations);

    // When
    when(clock.instant()).thenReturn(NOW.plusSeconds(28));
    if (stop == ExportStop.PAUSE) {
      ControlWork paused =
          new ControlWork(
              open.id(),
              open.family(),
              open.seasonId(),
              3,
              false,
              open.seasonState(),
              null,
              null,
              cycle,
              null);
      when(lifecycle.work()).thenReturn(new Work(List.of(paused), List.of()));
    } else {
      boolean uncertain = stop == ExportStop.UNCERTAIN;
      when(backend.access(runtime, CollectionProviderEnum.FFVB))
          .thenReturn(
              new Access(
                  14000,
                  2,
                  0,
                  uncertain,
                  false,
                  null,
                  uncertain ? null : ExchangeHoldEnum.REVIEW,
                  null,
                  List.of()));
      if (stop == ExportStop.LOST_OWNER) {
        when(lifecycle.work()).thenReturn(new Work(List.of(), List.of()));
      }
    }
    collector.step();

    // Then
    verify(backend).reserve(any());
    verify(http).page(url);
    verifyNoMoreInteractions(http);
    if (!deliver) {
      verifyNoInteractions(observations);
    } else {
      ArgumentCaptor<Calendar> calendar = ArgumentCaptor.captor();
      verify(observations)
          .submitCalendar(eq(target), eq(2L), calendar.capture(), eq(NOW), any(), any(), isNull());
      assertThat(calendar.getValue().complete()).isFalse();
      assertThat(calendar.getValue().matches())
          .extracting(match -> match.nativeMatchReference())
          .containsExactly("M1");
      assertThat(meters.get("collection.ffvb.export").tag("outcome", "cancelled").counter().count())
          .isOne();
    }
    if (stop == ExportStop.PAUSE) {
      verify(lifecycle).complete(admitted, NOW.plusSeconds(28));
    }
    verify(lifecycle).release(cycle);
  }

  @Test
  @DisplayName("A completed directory has no next link to consult for the previous outcome")
  void finishesDirectory() {
    // Given
    ProviderResponse reply = new ProviderResponse(new byte[0], directory.url());
    when(attempt.send(any(), any())).thenReturn(reply);
    doAnswer(
            _ -> {
              budget.read(attempt, 3);
              when(directory.url()).thenThrow(new java.util.NoSuchElementException());
              return true;
            })
        .when(directory)
        .next();

    // When
    collector.step();

    // Then
    verify(backend).report(argThat(report -> report.outcome() == ExchangeOutcomeEnum.VALID));
    assertThat(meters.get("collection.ffvb.access.next.start.time").gauge().value())
        .isEqualTo(NOW.plusSeconds(14).getEpochSecond());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("A calendar uses its precise admitted reference and order before closing its owner")
  void selectsARealScope(boolean points) {
    // Given
    UUID cycle = UUID.randomUUID();
    UUID pool = UUID.randomUUID();
    UUID sourceId = UUID.randomUUID();
    ControlWork open = openControl(null);
    UUID control = open.id();
    ControlWork owned = ownedControl(open, cycle);
    when(source.schedules(CollectionFamilyEnum.FFVB)).thenReturn(true);
    when(source.directories(any(), any())).thenReturn(List.of());
    when(lifecycle.work())
        .thenReturn(new Work(List.of(open), List.of()), new Work(List.of(owned), List.of()));
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .scopeId(pool)
            .poolId(pool)
            .kind(CollectionTargetKindEnum.CALENDAR)
            .sourceBindingId(sourceId)
            .url(URI.create("https://synthetic.invalid/fixture?group=A"))
            .build();
    CollectionBackend.Fact fact =
        CollectionBackend.Fact.builder()
            .target(target)
            .level(CollectionSourceScopeEnum.REGIONAL)
            .firstEligibleAt(NOW.minusSeconds(60))
            .missingSetPointsSince(points ? NOW.minusSeconds(300) : null)
            .pendingStarts(List.of())
            .finalChanges(List.of())
            .build();
    when(backend.facts(eq(runtime), eq(control), anyLong(), any(), any(), any(), any(), isNull()))
        .thenReturn(new CollectionBackend.Facts(List.of(fact), null));
    CollectionBackend.Role role =
        new CollectionBackend.Role(pool, target.kind(), sourceId, target.url().toString(), false);
    AdmittedCycle context = periodic(control, cycle, 1L);
    when(lifecycle.begin(control, null, 1L, null, List.of(role))).thenReturn(context);
    List<CollectionBackend.Grant> grants =
        List.of(new CollectionBackend.Grant(cycle, 1L, 9L, target, false));
    when(backend.reserve(any())).thenReturn(new Reservation(reservation, grants));
    FfvbPassage reader = mock(FfvbPassage.class);
    when(source.passage()).thenReturn(reader);
    when(attempt.startedAt()).thenReturn(NOW.plusSeconds(7));
    when(reader.begin(any(), any(), any(), any(), any()))
        .thenAnswer(
            _ -> {
              budget.read(attempt, 3);
              return null;
            });
    when(attempt.send(any(), any()))
        .thenAnswer(
            _ -> {
              budget.beforeStart(lifecycle::requireActive);
              return new ProviderResponse(new byte[0], target.url());
            });

    // When
    collector.step();

    // Then
    Timer delay =
        meters
            .get("collection.ffvb.admission.start.delay")
            .tags("level", "regional", "role", "calendar")
            .timer();
    assertThat(delay.count()).isEqualTo(1);
    assertThat(delay.totalTime(TimeUnit.SECONDS)).isEqualTo(67);
    InOrder order = inOrder(backend, reader, lifecycle);
    verify(lifecycle, never()).proposeFollowUp();
    order.verify(lifecycle).begin(control, null, 1L, null, List.of(role));
    order
        .verify(backend)
        .reserve(
            argThat(command -> command.revision() == 2L && command.roles().equals(List.of(role))));
    order
        .verify(reader)
        .begin(
            eq(FfvbPage.complete(target.url())),
            eq(grants),
            eq(points ? Set.of(pool) : Set.of()),
            any(),
            any());
    order.verify(backend).report(argThat(report -> report.outcome() == ExchangeOutcomeEnum.VALID));
    order.verify(lifecycle).complete(context, NOW);
    order.verify(lifecycle).release(cycle);
  }

  @ParameterizedTest(name = "unstarted primary role = {0}, seconds overdue = {1}")
  @CsvSource({"false,112,false", "false,140,true", "true,112,false", "true,140,true"})
  @DisplayName("With both owners open, a confirmation competes against the outstanding export")
  void reconsidersConfirmation(boolean unstarted, int overdue, boolean wins) {
    // Given
    ControlWork open = openControl(null);
    UUID control = open.id();
    UUID primary = UUID.randomUUID();
    UUID follow = UUID.randomUUID();
    Work running = new Work(List.of(ownedControl(open, primary)), List.of());
    Work both = new Work(List.of(ownedControl(open, primary, follow)), List.of());
    when(source.schedules(CollectionFamilyEnum.FFVB)).thenReturn(true);
    when(source.directories(any(), any())).thenReturn(List.of());
    when(lifecycle.work()).thenReturn(new Work(List.of(open), List.of()), running, running, both);
    AdmittedCycle initial = periodic(control, primary, 1);
    when(lifecycle.begin(eq(control), isNull(), eq(1L), isNull(), any())).thenReturn(initial);
    when(lifecycle.proposeFollowUp()).thenReturn(follow);

    // The export's hourly check is 31 minutes overdue when the four-minute confirmation falls due.
    Fact first = calendar(1, 100);
    Fact waiting = calendar(2, 90);
    Fact export = calendar(3, 91);
    Fact confirmation =
        (unstarted ? waiting : calendar(4, 5))
            .toBuilder().finalChanges(List.of(NOW.minusSeconds(240))).build();
    Fact committed = export.toBuilder().committed(true).build();
    when(backend.facts(eq(runtime), eq(control), anyLong(), any(), any(), any(), any(), isNull()))
        .thenReturn(
            new Facts(List.of(first, waiting), null),
            new Facts(List.of(waiting, export), null),
            new Facts(
                unstarted
                    ? List.of(confirmation, committed)
                    : List.of(confirmation, waiting, committed),
                null));

    Grant pending = new Grant(follow, 2, 1, export.target(), false);
    AdmittedCycle additional = periodic(control, follow, 2);
    when(lifecycle.followUp(control, pending)).thenReturn(additional);
    Grant selected =
        new Grant(unstarted ? primary : follow, unstarted ? 1 : 2, 2, confirmation.target(), false);
    when(backend.reserve(any()))
        .thenReturn(
            new Reservation(
                UUID.randomUUID(), List.of(new Grant(primary, 1, 1, first.target(), false))),
            new Reservation(reservation, List.of(pending)),
            new Reservation(UUID.randomUUID(), List.of(wins ? selected : pending)));
    FfvbPassage reader = mock(FfvbPassage.class);
    when(source.passage()).thenReturn(reader);
    when(reader.validStructure(any())).thenReturn(true);
    when(attempt.startedAt()).thenAnswer(_ -> clock.instant());
    when(attempt.send(any(), any()))
        .thenReturn(new ProviderResponse(new byte[0], first.target().url()));
    when(reader.begin(any(), any(), any(), any(), any()))
        .thenAnswer(
            invocation -> {
              budget.read(attempt, 3);
              List<Grant> grants = invocation.getArgument(1);
              return grants.contains(pending)
                  ? new FfvbPassage.PendingExport(
                      Set.of(new FfvbRead.Key(pending.target())),
                      () -> budget.read(attempt, 3),
                      () -> {})
                  : null;
            });
    when(clock.instant()).thenReturn(NOW.minusSeconds(270));
    collector.step();
    when(clock.instant()).thenReturn(NOW.minusSeconds(256));
    collector.step();

    // When
    when(clock.instant()).thenReturn(NOW.plusSeconds(overdue));
    collector.step();

    // Then
    ArgumentCaptor<ReserveExchange> requests = ArgumentCaptor.captor();
    verify(backend, times(3)).reserve(requests.capture());
    assertThat(requests.getAllValues().subList(0, 2))
        .extracting(command -> command.roles().getFirst().scopeId())
        .containsExactly(first.target().scopeId(), export.target().scopeId());
    verify(lifecycle).proposeFollowUp();
    ReserveExchange last = requests.getValue();
    assertThat(last.followUpId()).isNull();
    if (wins) {
      assertThat(last.roles())
          .extracting(CollectionBackend.Role::scopeId)
          .containsExactly(confirmation.target().scopeId());
      verify(lifecycle, never()).complete(eq(additional), any());
    } else {
      assertThat(last.previousReservationId()).isEqualTo(reservation);
      verify(lifecycle).complete(additional, NOW.plusSeconds(overdue));
    }
  }

  private static Fact calendar(int scope, int minutesAgo) {
    return FfvbScheduleFixture.candidate(scope, CollectionTargetKindEnum.CALENDAR)
        .lastVerifiedStart(NOW.minusSeconds(minutesAgo * 60L))
        .verified(true)
        .build();
  }

  @ParameterizedTest
  @CsvSource({"429,30,TEMPORARY", "429,invalid,REVIEW", "403,invalid,REVIEW", "503,30,REVIEW"})
  @DisplayName("A refusal survives a broken response body and an immediate second wake")
  void reportsHeaders(int status, String instruction, ExchangeHoldEnum hold) {
    // Given
    BasicHttpResponse headers = new BasicHttpResponse(status);
    headers.addHeader("Retry-After", instruction);
    when(attempt.send(any(), any()))
        .thenAnswer(
            invocation -> {
              budget.beforeStart(lifecycle::requireActive);
              Predicate<HttpResponse> onHeaders = invocation.getArgument(1);
              onHeaders.test(headers);
              throw new UncheckedIOException(new IOException());
            });

    // When
    collector.step();

    // Then
    assertThat(
            meters
                .get("collection.ffvb.access.suspended")
                .tag("reason", hold.getValue())
                .gauge()
                .value())
        .isEqualTo(1);
    if (hold == ExchangeHoldEnum.TEMPORARY) {
      assertThat(meters.get("collection.ffvb.access.next.start.time").gauge().value())
          .isEqualTo(NOW.plusSeconds(30).getEpochSecond());
    }

    collector.step();
    verify(backend, times(1))
        .reserve(argThat(command -> command.purpose() == ExchangePurposeEnum.DIRECTORY));
    Instant expected = instruction.equals("30") ? NOW.plusSeconds(30) : null;
    verify(backend)
        .report(
            argThat(
                report ->
                    report.reservationId().equals(reservation)
                        && report.outcome() == ExchangeOutcomeEnum.INCONCLUSIVE
                        && report.hold() == hold
                        && Objects.equals(report.retryAfter(), expected)));
    verify(directory).next();
  }

  @Test
  @DisplayName("A retained reservation or a pending start date prevents every send")
  void unavailable() {
    // Given
    when(backend.access(runtime, CollectionProviderEnum.FFVB))
        .thenReturn(
            new Access(14000, 3, 0, true, false, null, null, null, List.of()),
            new Access(14000, 3, 0, false, false, NOW.plusSeconds(8), null, null, List.of()));

    // When / Then
    assertThat(collector.step()).isEqualTo(NOW.plusSeconds(60));
    assertThat(
            meters
                .get("collection.ffvb.access.suspended")
                .tag("reason", "reserved")
                .gauge()
                .value())
        .isEqualTo(1);
    assertThat(meters.get("collection.ffvb.access.next.start.time").gauge().value()).isNaN();
    assertThat(collector.step()).isEqualTo(NOW.plusSeconds(8));
    assertThat(
            meters
                .get("collection.ffvb.access.suspended")
                .tag("reason", "reserved")
                .gauge()
                .value())
        .isZero();
    assertThat(meters.get("collection.ffvb.access.next.start.time").gauge().value())
        .isEqualTo(NOW.plusSeconds(8).getEpochSecond());
    verify(backend, never()).reserve(any());
    verify(directory, never()).next();
  }

  @Test
  @DisplayName("A review hold keeps periodic demand visible without promising a start")
  void measuresSuspendedDemand() {
    // Given
    when(backend.access(runtime, CollectionProviderEnum.FFVB))
        .thenReturn(
            new Access(
                14000,
                1,
                0,
                false,
                false,
                null,
                ExchangeHoldEnum.REVIEW,
                NOW.plusSeconds(90),
                List.of()));
    ControlWork open = openControl(null);
    when(source.schedules(CollectionFamilyEnum.FFVB)).thenReturn(true);
    when(lifecycle.work())
        .thenReturn(new Work(List.of(open, openControl(UUID.randomUUID())), List.of()));
    CollectionBackend.Fact page =
        FfvbScheduleFixture.candidate(1, CollectionTargetKindEnum.CALENDAR).build();
    when(backend.facts(eq(runtime), eq(open.id()), anyLong(), any(), any(), any(), any(), isNull()))
        .thenReturn(new CollectionBackend.Facts(List.of(page), null));

    // When
    collector.step();

    // Then
    verify(backend, never()).reserve(any());
    assertThat(
            meters.get("collection.ffvb.access.suspended").tag("reason", "review").gauge().value())
        .isEqualTo(1);
    assertThat(meters.get("collection.ffvb.access.next.start.time").gauge().value()).isNaN();
    assertThat(
            meters
                .get("collection.ffvb.admission.due")
                .tags("role", "calendar", "outcome", "available")
                .summary()
                .mean())
        .isEqualTo(1);
  }

  @Test
  @DisplayName("An intermediate redirect cannot reset the retry delay of its failing destination")
  void keepsDelayAcrossRedirects() {
    // Given
    Attempt destination = mock(Attempt.class);
    BasicHttpResponse redirect = new BasicHttpResponse(302);
    when(attempt.redirect(redirect)).thenReturn(destination);
    when(attempt.startedAt()).thenAnswer(_ -> clock.instant());
    when(attempt.send(any(), any()))
        .thenAnswer(
            invocation -> {
              Predicate<HttpResponse> onHeaders = invocation.getArgument(1);
              onHeaders.test(redirect);
              return null;
            });
    when(destination.startedAt()).thenAnswer(_ -> clock.instant());
    when(destination.send(any(), any())).thenThrow(new UncheckedIOException(new IOException()));

    // When
    Instant firstFailure = NOW.plusSeconds(14);
    Instant retry = firstFailure.plusSeconds(60);
    Instant secondFailure = retry.plusSeconds(14);
    collector.step();
    when(clock.instant()).thenReturn(firstFailure);
    collector.step();
    when(clock.instant()).thenReturn(retry);
    collector.step();
    when(clock.instant()).thenReturn(secondFailure);
    collector.step();

    // Then
    verify(backend, times(2))
        .report(argThat(report -> report.outcome() == ExchangeOutcomeEnum.INCONCLUSIVE));
    verify(backend, times(2))
        .report(argThat(report -> report.outcome() == ExchangeOutcomeEnum.FAILURE));
    UUID key = new FfvbRead(directory).scopeKey();
    verify(backend, times(4)).report(argThat(report -> key.equals(report.scopeKey())));
    when(backend.access(runtime, CollectionProviderEnum.FFVB))
        .thenReturn(
            new Access(
                14000,
                4,
                1,
                false,
                false,
                null,
                null,
                null,
                List.of(new ScopeFailure(key, 2, secondFailure))));
    Instant next = secondFailure.plusSeconds(300);
    when(clock.instant()).thenReturn(next.minusSeconds(1));
    assertThat(collector.step()).isEqualTo(next);
    verify(backend, times(4)).reserve(any());
    when(clock.instant()).thenReturn(next);
    collector.step();
    verify(backend, times(5)).reserve(any());
  }

  @ParameterizedTest
  @CsvSource({"false, 2", "true, 0"})
  @DisplayName(
      "A third failure or a failed probe before transmission exposes review without another wake")
  void stopsOnFailure(boolean probe, int failures) {
    // Given
    when(backend.access(runtime, CollectionProviderEnum.FFVB))
        .thenReturn(
            new Access(14000, failures, failures, false, probe, null, null, null, List.of()));
    Instant start = probe ? null : NOW;
    when(attempt.startedAt()).thenReturn(start);
    when(attempt.send(any(), any())).thenThrow(new UncheckedIOException(new IOException()));

    // When
    collector.step();

    // Then
    verify(backend)
        .report(
            argThat(
                report ->
                    report.outcome() == ExchangeOutcomeEnum.FAILURE
                        && Objects.equals(report.startedAt(), start)
                        && report.hold() == ExchangeHoldEnum.REVIEW));
    verify(backend).access(runtime, CollectionProviderEnum.FFVB);
    assertThat(
            meters.get("collection.ffvb.access.suspended").tag("reason", "review").gauge().value())
        .isEqualTo(1);
    assertThat(meters.get("collection.ffvb.access.next.start.time").gauge().value()).isNaN();
  }

  @Test
  @DisplayName("An unconfirmed report leaves access unknown without replay")
  void losesOutcome() {
    // Given
    ProviderResponse reply = new ProviderResponse(new byte[0], directory.url());
    when(attempt.send(any(), any())).thenReturn(reply);
    CollectionBackendFailure lost =
        new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null);
    doThrow(lost).when(backend).report(any());

    // When / Then
    assertThatThrownBy(collector::step).isSameAs(lost);
    verify(backend).report(any());
    assertThat(
            meters.get("collection.ffvb.access.suspended").tag("reason", "review").gauge().value())
        .isNaN();
    assertThat(meters.get("collection.ffvb.access.next.start.time").gauge().value()).isNaN();
  }

  @Test
  @DisplayName("A misconfigured provider profile cannot fall back to a faster cadence")
  void refusesFasterProfile() {
    when(backend.access(runtime, CollectionProviderEnum.FFVB))
        .thenReturn(new Access(13999, 1, 0, false, false, null, null, null, List.of()));
    assertThatThrownBy(collector::step).isInstanceOf(IllegalStateException.class);
    verify(backend, never()).reserve(any());
  }

  @Test
  @DisplayName("An explicit retry time wakes the probe before the next minute poll")
  void resumesAtTheUsableBound() {
    when(backend.access(runtime, CollectionProviderEnum.FFVB))
        .thenReturn(
            new Access(
                14000,
                1,
                0,
                false,
                false,
                null,
                ExchangeHoldEnum.TEMPORARY,
                NOW.plusSeconds(16),
                List.of()));
    assertThat(collector.step()).isEqualTo(NOW.plusSeconds(16));
    assertThat(
            meters
                .get("collection.ffvb.access.suspended")
                .tag("reason", "temporary")
                .gauge()
                .value())
        .isEqualTo(1);
    assertThat(meters.get("collection.ffvb.access.next.start.time").gauge().value())
        .isEqualTo(NOW.plusSeconds(16).getEpochSecond());
    verify(backend, never()).reserve(any());
  }
}
