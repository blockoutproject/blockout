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
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.blockout.collector.acquisition.application.CollectPassage;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.Access;
import com.blockout.collector.acquisition.application.CollectionBackend.ControlWork;
import com.blockout.collector.acquisition.application.CollectionBackend.Reservation;
import com.blockout.collector.acquisition.application.CollectionBackend.ScopeFailure;
import com.blockout.collector.acquisition.application.CollectionBackend.Work;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.CollectorLifecycle.AdmittedCycle;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.QualifySource;
import com.blockout.collector.acquisition.ffvb.FfvbSourceDiscovery.Directory;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient.Attempt;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.ExchangeHoldEnum;
import com.blockout.collector.generated.ingestion.model.ExchangeOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ExchangePurposeEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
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
  private final FfvbRequestBudget budget = new FfvbRequestBudget(clock, meters);
  private final DiscoverSeasonSources discovery = mock(DiscoverSeasonSources.class);
  private final TaskScheduler timer = mock(TaskScheduler.class);
  private final SyncTaskExecutor executor = spy(new SyncTaskExecutor());
  private final FfvbCollector collector =
      new FfvbCollector(
          lifecycle,
          backend,
          source,
          discovery,
          new QualifySource(discovery, lifecycle, clock),
          mock(CollectPassage.class),
          mock(FfvbClubSheets.class),
          budget,
          meters,
          timer,
          executor,
          clock);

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
    return new ControlWork(
        open.id(),
        open.family(),
        open.seasonId(),
        2,
        true,
        open.seasonState(),
        null,
        null,
        cycle,
        null);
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
            .firstEligibleAt(NOW.minusSeconds(60))
            .missingSetPointsSince(points ? NOW.minusSeconds(300) : null)
            .pendingStarts(List.of())
            .finalChanges(List.of())
            .build();
    when(backend.facts(eq(runtime), eq(control), anyLong(), any(), any(), any(), any(), isNull()))
        .thenReturn(new CollectionBackend.Facts(List.of(fact), null));
    CollectionBackend.Role role =
        new CollectionBackend.Role(pool, target.kind(), sourceId, target.url().toString(), false);
    AdmittedCycle context = mock(AdmittedCycle.class);
    when(context.getCycle())
        .thenReturn(
            new CollectionBackend.Cycle(
                cycle, runtime, control, null, 1L, CollectionModeEnum.PERIODIC, null, null));
    when(lifecycle.begin(control, null, 1L, null, List.of(role))).thenReturn(context);
    List<CollectionBackend.Grant> grants =
        List.of(new CollectionBackend.Grant(cycle, 1L, 9L, target, false));
    when(backend.reserve(any())).thenReturn(new Reservation(reservation, grants));
    FfvbPassage reader = mock(FfvbPassage.class);
    when(source.passage()).thenReturn(reader);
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
    collector.step();

    // Then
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
    assertThat(collector.step()).isEqualTo(NOW.plusSeconds(8));
    verify(backend, never()).reserve(any());
    verify(directory, never()).next();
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

  @Test
  @DisplayName("A third consecutive transfer failure stops all families")
  void stopsOnThirdFailure() {
    // Given
    when(backend.access(runtime, CollectionProviderEnum.FFVB))
        .thenReturn(new Access(14000, 2, 2, false, false, null, null, null, List.of()));
    when(attempt.send(any(), any())).thenThrow(new UncheckedIOException(new IOException()));

    // When
    collector.step();

    // Then
    verify(backend)
        .report(
            argThat(
                report ->
                    report.outcome() == ExchangeOutcomeEnum.FAILURE
                        && report.hold() == ExchangeHoldEnum.REVIEW));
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
    verify(backend, never()).reserve(any());
  }
}
