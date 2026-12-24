package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectPassage;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.Access;
import com.blockout.collector.acquisition.application.CollectionBackend.Reservation;
import com.blockout.collector.acquisition.application.CollectionBackend.Work;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.CollectorLifecycle.AdmittedCycle;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources;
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
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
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
import org.mockito.InOrder;
import org.springframework.scheduling.TaskScheduler;

@DisplayName("Single FFVB wake across physical exchanges")
class FfvbCollectorTest {
  private static final Instant NOW = Instant.parse("2026-10-24T16:00:00Z");
  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final CollectionBackend backend = mock(CollectionBackend.class);
  private final CollectorLifecycle lifecycle = mock(CollectorLifecycle.class);
  private final FfvbSourceDiscovery source = mock(FfvbSourceDiscovery.class);
  private final Directory directory = mock(Directory.class);
  private final Attempt attempt = mock(Attempt.class);
  private final UUID runtime = UUID.randomUUID();
  private final UUID reservation = UUID.randomUUID();
  private final FfvbRequestBudget budget = new FfvbRequestBudget(clock, meters);
  private final FfvbCollector collector =
      new FfvbCollector(
          lifecycle,
          backend,
          source,
          mock(DiscoverSeasonSources.class),
          mock(QualifySource.class),
          mock(CollectPassage.class),
          mock(FfvbClubSheets.class),
          budget,
          meters,
          mock(TaskScheduler.class),
          Runnable::run,
          clock);

  @BeforeEach
  void prepare() {
    when(lifecycle.getIncarnationId()).thenReturn(runtime);
    when(lifecycle.work()).thenReturn(new Work(List.of(), List.of()));
    when(backend.access(runtime, CollectionProviderEnum.FFVB))
        .thenReturn(new Access(14000, 0, 0, false, false, null, null, null));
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
  @DisplayName("A completed directory has no next link to consult for the previous outcome")
  void finishesDirectory() {
    // Given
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
    UUID control = UUID.randomUUID();
    UUID pool = UUID.randomUUID();
    UUID sourceId = UUID.randomUUID();
    UUID season = UUID.randomUUID();
    CollectionBackend.ControlWork open =
        new CollectionBackend.ControlWork(
            control,
            CollectionFamilyEnum.FFVB,
            season,
            1,
            true,
            CollectionSeasonStateEnum.ACTIVE,
            null,
            null,
            null,
            null);
    CollectionBackend.ControlWork owned =
        new CollectionBackend.ControlWork(
            control,
            CollectionFamilyEnum.FFVB,
            season,
            2,
            true,
            CollectionSeasonStateEnum.ACTIVE,
            null,
            null,
            cycle,
            null);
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
    when(source.passage(any(), any())).thenReturn(reader);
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
              return new com.blockout.collector.acquisition.application.ProviderResponse(
                  new byte[0], target.url());
            });

    // When
    collector.step();

    // Then
    InOrder order = inOrder(backend, reader, lifecycle);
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
    verify(backend)
        .report(
            argThat(
                report ->
                    report.reservationId().equals(reservation)
                        && report.outcome() == ExchangeOutcomeEnum.INCONCLUSIVE
                        && report.hold() == hold
                        && (report.retryAfter() != null) == instruction.equals("30")));
    verify(directory).next();
  }

  @Test
  @DisplayName("A retained reservation or a pending start date prevents every send")
  void unavailable() {
    // Given
    when(backend.access(runtime, CollectionProviderEnum.FFVB))
        .thenReturn(
            new Access(14000, 3, 0, true, false, null, null, null),
            new Access(14000, 3, 0, false, false, NOW.plusSeconds(8), null, null));

    // When / Then
    assertThat(collector.step()).isEqualTo(NOW.plusSeconds(60));
    assertThat(collector.step()).isEqualTo(NOW.plusSeconds(8));
    verify(backend, never()).reserve(any());
    verify(directory, never()).next();
  }

  @Test
  @DisplayName("A third consecutive transfer failure stops all families")
  void stopsOnThirdFailure() {
    // Given
    when(backend.access(runtime, CollectionProviderEnum.FFVB))
        .thenReturn(new Access(14000, 2, 2, false, false, null, null, null));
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
        .thenReturn(new Access(13999, 1, 0, false, false, null, null, null));
    org.assertj.core.api.Assertions.assertThatThrownBy(collector::step)
        .isInstanceOf(IllegalStateException.class);
    verify(backend, never()).reserve(any());
  }

  @Test
  @DisplayName("An explicit retry time wakes the probe before the next minute poll")
  void resumesAtTheUsableBound() {
    when(backend.access(runtime, CollectionProviderEnum.FFVB))
        .thenReturn(
            new Access(
                14000, 1, 0, false, false, null, ExchangeHoldEnum.TEMPORARY, NOW.plusSeconds(16)));
    assertThat(collector.step()).isEqualTo(NOW.plusSeconds(16));
    verify(backend, never()).reserve(any());
  }
}
