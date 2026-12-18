package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.CollectionCycleFixture.runningControl;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.blockout.collector.acquisition.application.LnvAcquisition.DocumentTab;
import com.blockout.collector.acquisition.ffvb.FfvbDiscovery;
import com.blockout.collector.acquisition.lnv.LnvAcquisitionException;
import com.blockout.collector.acquisition.lnv.LnvDiscovery;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.GeocodingOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ResultStateEnum;
import com.blockout.collector.generated.ingestion.model.StandingsPublicationStateEnum;
import io.micrometer.core.instrument.MockClock;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.stubbing.Answer;
import org.openapitools.jackson.nullable.JsonNullable;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Isolates passage decisions while using real lifecycle-issued admitted capabilities. */
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Bounded admitted passage and uncertain terminal writes")
class CollectPassageTest {
  private static final Instant NOW = Instant.parse("2026-10-19T12:00:00Z");
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000153");
  private static final UUID POOL = UUID.fromString("00000000-0000-4000-8000-000000000154");
  private final CollectionBackend backend = mock(CollectionBackend.class);
  private final SportingBackend sporting = mock(SportingBackend.class);
  private static final URI SOURCE =
      URI.create("https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?calend=COMPLET");
  private final LnvAcquisition lnv = mock(LnvAcquisition.class);
  private final DiscoverSeasonSources discovery = mock(DiscoverSeasonSources.class);
  private final FfvbAcquisition ffvb = mock(FfvbAcquisition.class);
  private final FfvbAcquisition.Resource resource = mock(FfvbAcquisition.Resource.class);
  private final ClubSheets clubs = mock(ClubSheets.class);
  private final ClubGeocoder geocoder = mock(ClubGeocoder.class);
  private final CollectorLifecycle lifecycle = new CollectorLifecycle(backend);
  private final MockClock meterClock = new MockClock();
  private final SimpleMeterRegistry meters =
      new SimpleMeterRegistry(SimpleConfig.DEFAULT, meterClock);
  private final FfvbPassageActivity ffvbActivity = new FfvbPassageActivity();
  private final CollectPassage passage =
      new CollectPassage(
          backend,
          sporting,
          ffvb,
          lnv,
          clubs,
          geocoder,
          discovery,
          lifecycle,
          Clock.fixed(NOW, ZoneOffset.UTC),
          new CollectionStageMapperImpl(),
          meters,
          Tracer.NOOP,
          ffvbActivity);

  /** Proves seasonless club and locality outcomes with their permitted source data. */
  @Nested
  @DisplayName("Club and municipality acquisition")
  class ClubAndLocality {

    @Test
    @DisplayName("F02's typed secondary-field refusal remains visible in partial club integration")
    void reportsInvalidSecondaryClubFields() {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      CollectionBackend.Target target =
          CollectionBackend.Target.builder()
              .scopeId(POOL)
              .clubId(POOL)
              .kind(CollectionTargetKindEnum.CLUB_SHEET)
              .clubReference("000042")
              .build();
      SportingObservation.Club sheet =
          SportingObservation.Club.builder()
              .sourceName("Synthetic club")
              .email(JsonNullable.of("invalid-email"))
              .build();
      URI refusal = URI.create("urn:blockout:problem:unprocessable-content");
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));
      when(clubs.read("000042")).thenReturn(sheet);
      when(sporting.club(eq(POOL), any(), eq(sheet)))
          .thenReturn(
              new SportingObservation.Outcome(
                  "000042", ObservationOutcomeEnum.ACCEPTED, POOL, refusal, null, null));

      // When
      passage.execute(admitted);

      // Then
      ArgumentCaptor<CollectionBackend.Result> result =
          ArgumentCaptor.forClass(CollectionBackend.Result.class);
      verify(backend, times(2)).record(eq(admitted.getCycle().id()), result.capture());
      assertThat(result.getAllValues().getFirst().outcome())
          .isEqualTo(CollectionOutcomeEnum.SUCCESS);
      assertThat(result.getAllValues().getLast().outcome())
          .isEqualTo(CollectionOutcomeEnum.PARTIAL);
      assertThat(result.getAllValues().getLast().reasonType()).isEqualTo(refusal);
      assertThat(result.getAllValues().getLast().reason()).isEqualTo(refusal.toString());
    }

    @Test
    @DisplayName(
        "A null current municipality skips the provider without inventing attempt evidence")
    void skipsRestrictedMunicipality() {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      CollectionBackend.Target target =
          CollectionBackend.Target.builder()
              .scopeId(POOL)
              .clubId(POOL)
              .kind(CollectionTargetKindEnum.GEOCODING)
              .localityRevision("9")
              .municipality(null)
              .build();
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));

      // When
      passage.execute(admitted);

      // Then
      verifyNoInteractions(geocoder, sporting);
      verify(backend, never()).record(any(), any());
    }

    @ParameterizedTest
    @CsvSource({
      "LOCATED, 48.86, 2.34, IGN location: located",
      "EMPTY, , , IGN location: empty",
      "AMBIGUOUS, , , IGN location: ambiguous"
    })
    @DisplayName(
        "Each qualified municipal outcome preserves the exact F02 revision and source order")
    void integratesMunicipalOutcome(
        GeocodingOutcomeEnum outcome, Double latitude, Double longitude, String reason) {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      CollectionBackend.Target target =
          CollectionBackend.Target.builder()
              .scopeId(POOL)
              .clubId(POOL)
              .kind(CollectionTargetKindEnum.GEOCODING)
              .localityRevision("9")
              .municipality("Paris")
              .postalCode("75015")
              .address("73 Demonstration road")
              .build();
      SportingObservation.Locality point =
          new SportingObservation.Locality("9", outcome, latitude, longitude);
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));
      when(geocoder.read("73 Demonstration road", "Paris", "75015", "9")).thenReturn(point);
      when(sporting.locality(eq(POOL), any(), eq(point)))
          .thenReturn(
              new SportingObservation.Outcome(
                  "000042", ObservationOutcomeEnum.UNCHANGED, POOL, null, null, null));

      // When
      passage.execute(admitted);

      // Then
      ArgumentCaptor<SportingObservation.Context> evidence =
          ArgumentCaptor.forClass(SportingObservation.Context.class);
      verify(sporting).locality(eq(POOL), evidence.capture(), eq(point));
      assertThat(evidence.getValue().cycleId()).isEqualTo(admitted.getCycle().id());
      assertThat(evidence.getValue().readOrdinal()).isEqualTo(1);
      ArgumentCaptor<CollectionBackend.Result> results =
          ArgumentCaptor.forClass(CollectionBackend.Result.class);
      verify(backend, times(2)).record(eq(admitted.getCycle().id()), results.capture());
      assertThat(results.getAllValues().getFirst().reason()).isEqualTo(reason);
      assertThat(results.getAllValues())
          .allSatisfy(
              result -> assertThat(result.outcome()).isEqualTo(CollectionOutcomeEnum.SUCCESS));
    }

    @Test
    @DisplayName("A lost club integration acknowledgement is reported once without replay")
    void reportsUncertainClubIntegration() {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      CollectionBackend.Target target =
          CollectionBackend.Target.builder()
              .scopeId(POOL)
              .clubId(POOL)
              .kind(CollectionTargetKindEnum.CLUB_SHEET)
              .clubReference("000042")
              .build();
      SportingObservation.Club sheet =
          SportingObservation.Club.builder().sourceName("Synthetic club").build();
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));
      when(clubs.read("000042")).thenReturn(sheet);
      when(sporting.club(eq(POOL), any(), eq(sheet))).thenThrow(uncertain());

      // When
      passage.execute(admitted);

      // Then
      verify(sporting).club(eq(POOL), any(), eq(sheet));
      ArgumentCaptor<CollectionBackend.Result> result =
          ArgumentCaptor.forClass(CollectionBackend.Result.class);
      verify(backend, times(2)).record(eq(admitted.getCycle().id()), result.capture());
      assertThat(result.getAllValues().getLast().phase())
          .isEqualTo(CollectionPhaseEnum.INTEGRATION);
      assertThat(result.getAllValues().getLast().outcome())
          .isEqualTo(CollectionOutcomeEnum.UNCONFIRMED);
    }
  }

  /** Proves how discovery changes the selected same-season pools. */
  @Nested
  @DisplayName("Catalog selection")
  class CatalogSelection {

    @ParameterizedTest(name = "Backend reconciled absence: {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("Only backend-confirmed catalog absence excludes a frozen pool")
    void honorsReconciledPoolAbsence(boolean absenceReconciled) {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      CollectionBackend.Target source =
          CollectionBackend.Target.builder()
              .scopeId(CONTROL)
              .sourceBindingId(CONTROL)
              .provider(CollectionProviderEnum.FFVB)
              .kind(CollectionTargetKindEnum.DISCOVERY)
              .build();
      CollectionBackend.Target calendar =
          target(CollectionTargetKindEnum.CALENDAR).toBuilder().sourceBindingId(CONTROL).build();
      SportingObservation.Catalog empty = new SportingObservation.Catalog(true, List.of());
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(calendar, source), 0, false));
      when(discovery.catalog(eq(source), anyBoolean(), any(), any()))
          .thenReturn(new DiscoverSeasonSources.Read(empty, NOW, null, null));
      when(sporting.catalog(eq(CONTROL), any(), eq(empty)))
          .thenReturn(new SportingObservation.CatalogOutcome(List.of(), absenceReconciled));
      when(ffvb.read(SOURCE)).thenReturn(resource);
      SportingObservation.Calendar matches =
          new SportingObservation.Calendar(true, List.of(), List.of(), List.of());
      when(resource.calendar(calendar)).thenReturn(new ProviderObservation<>(matches, NOW));
      when(sporting.calendar(eq(POOL), any(), eq(matches)))
          .thenReturn(new SportingObservation.CalendarOutcome(List.of(), 0, 0, 0, 0, true));

      // When
      passage.execute(admitted);

      // Then
      int remainingReads = absenceReconciled ? 0 : 1;
      verify(ffvb, times(remainingReads)).read(any());
      verify(sporting, times(remainingReads)).calendar(eq(POOL), any(), eq(matches));
    }

    @Test
    @DisplayName("Failed catalog discovery preserves selected same-season acquisition")
    void retainsPoolsAfterDiscoveryFailure() {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      CollectionBackend.Target source =
          CollectionBackend.Target.builder()
              .scopeId(CONTROL)
              .sourceBindingId(CONTROL)
              .provider(CollectionProviderEnum.FFVB)
              .kind(CollectionTargetKindEnum.DISCOVERY)
              .build();
      CollectionBackend.Target calendar =
          target(CollectionTargetKindEnum.CALENDAR).toBuilder().sourceBindingId(CONTROL).build();
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(source, calendar), 0, false));
      when(discovery.catalog(eq(source), anyBoolean(), any(), any()))
          .thenThrow(new FfvbAcquisitionException("Unavailable catalog"));
      when(ffvb.read(SOURCE)).thenReturn(resource);
      SportingObservation.Calendar empty =
          new SportingObservation.Calendar(true, List.of(), List.of(), List.of());
      when(resource.calendar(calendar)).thenReturn(new ProviderObservation<>(empty, NOW));
      when(sporting.calendar(eq(POOL), any(), eq(empty)))
          .thenReturn(new SportingObservation.CalendarOutcome(List.of(), 0, 0, 0, 0, true));

      // When
      passage.execute(admitted);

      // Then
      verify(sporting).calendar(eq(POOL), any(), eq(empty));
    }
  }

  @ParameterizedTest
  @CsvSource({"PERIODIC,true,true", "PERIODIC,false,false", "INITIAL_IMPORT,true,false"})
  @DisplayName("Only a periodic passage with a fast FFVB calendar keeps peak pace through closure")
  void keepsSelectedPaceThroughClosure(CollectionModeEnum mode, boolean fastWindow, boolean peak) {
    // Given
    CollectorLifecycle.AdmittedCycle admitted = admitControl(mode);
    CollectionBackend.Target calendar =
        target(CollectionTargetKindEnum.CALENDAR).toBuilder().fastWindow(fastWindow).build();
    when(backend.targets(admitted.getCycle().id(), 0))
        .thenReturn(new CollectionBackend.TargetPage(List.of(calendar), 0, false));
    when(ffvb.read(SOURCE)).thenThrow(new FfvbAcquisitionException("Unavailable fixture"));
    doAnswer(
            call -> {
              assertThat(ffvbActivity.isFast()).isEqualTo(peak);
              return null;
            })
        .when(backend)
        .complete(any(), any());

    // When
    passage.execute(admitted);

    // Then
    verify(backend).complete(any(), any());
    assertThat(ffvbActivity.isFast()).isFalse();
  }

  @Test
  @DisplayName("The fifth FFVB export starts while the first ready calendar awaits acceptance")
  void submitsReadyCalendarFirst() {
    // Given
    List<CollectionBackend.Target> calendars = fiveFastCalendars();
    CollectorLifecycle.AdmittedCycle admitted = admitFfvb(calendars);
    CollectionBackend.Target ready = calendars.get(3);
    CountDownLatch downloading = new CountDownLatch(4);
    CountDownLatch fifthStarted = new CountDownLatch(1);
    CountDownLatch accepted = new CountDownLatch(1);
    when(ffvb.read(any())).thenReturn(resource);
    doAnswer(
            call -> {
              List<CollectionBackend.Target> scopes = call.getArgument(0);
              if (scopes.contains(calendars.getLast())) {
                fifthStarted.countDown();
              } else {
                downloading.countDown();
                assertThat(downloading.await(5, TimeUnit.SECONDS)).isTrue();
              }
              if (!scopes.contains(ready)) {
                assertThat(accepted.await(5, TimeUnit.SECONDS)).isTrue();
              }
              return null;
            })
        .when(resource)
        .prepareExport(any());
    SportingObservation.Calendar matches =
        new SportingObservation.Calendar(true, List.of(), List.of(), List.of());
    when(resource.calendar(any())).thenReturn(new ProviderObservation<>(matches, NOW));
    when(sporting.calendar(any(), any(), eq(matches)))
        .thenAnswer(
            call -> {
              if (ready.poolId().equals(call.getArgument(0))) {
                assertThat(fifthStarted.await(5, TimeUnit.SECONDS)).isTrue();
                accepted.countDown();
              }
              return new SportingObservation.CalendarOutcome(List.of(), 0, 0, 0, 0, true);
            });

    // When
    passage.execute(admitted);

    // Then
    for (CollectionBackend.Target calendar : calendars) {
      verify(sporting).calendar(eq(calendar.poolId()), any(), eq(matches));
    }
    verify(backend).complete(eq(admitted.getCycle().id()), any());
  }

  @Test
  @DisplayName(
      "Interrupting a passage waiting for FFVB reads cancels the batch without refilling it")
  void interruptsWaitingPassage() throws Exception {
    // Given
    List<CollectionBackend.Target> calendars = fiveFastCalendars();
    CollectorLifecycle.AdmittedCycle admitted = admitFfvb(calendars);
    CountDownLatch downloading = new CountDownLatch(4);
    CountDownLatch release = new CountDownLatch(1);
    when(ffvb.read(any()))
        .thenAnswer(
            call -> {
              downloading.countDown();
              release.await();
              return resource;
            });
    FutureTask<Boolean> passageResult =
        new FutureTask<>(
            () -> {
              assertThatThrownBy(() -> passage.execute(admitted))
                  .isInstanceOf(CancellationException.class)
                  .hasCauseInstanceOf(InterruptedException.class);
              return Thread.currentThread().isInterrupted();
            });
    Thread coordinator = Thread.ofPlatform().start(passageResult);
    try {
      assertThat(downloading.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(ffvbActivity.isFast()).isTrue();

      // When
      coordinator.interrupt();

      // Then
      assertThat(passageResult.get(5, TimeUnit.SECONDS)).isTrue();
      assertThat(ffvbActivity.isFast()).isFalse();
      verify(ffvb, times(4)).read(any());
      verifyNoInteractions(sporting);
      verify(backend, never()).record(any(), any());
      verify(backend, never()).complete(any(), any());
    } finally {
      release.countDown();
    }
  }

  private List<CollectionBackend.Target> fiveFastCalendars() {
    return IntStream.rangeClosed(1, 5)
        .mapToObj(
            index -> {
              UUID pool = new UUID(0, index);
              return target(CollectionTargetKindEnum.CALENDAR).toBuilder()
                  .scopeId(pool)
                  .poolId(pool)
                  .url(URI.create(SOURCE + "&poule=" + index))
                  .fastWindow(true)
                  .build();
            })
        .toList();
  }

  @ParameterizedTest(name = "Another target page available - {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("Supersession during target paging stops before fetching another page or closing")
  void stopsDuringTargetSelection(boolean hasNext) {
    // Given
    CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
    UUID cycle = admitted.getCycle().id();
    when(backend.targets(cycle, 0))
        .thenAnswer(
            call -> {
              lifecycle.stop();
              return new CollectionBackend.TargetPage(List.of(), 0, hasNext);
            });

    // When / Then
    assertThatThrownBy(() -> passage.execute(admitted)).isInstanceOf(IllegalStateException.class);
    verify(backend, never()).targets(cycle, 1);
    verify(backend, never()).complete(any(), any());
    verifyNoInteractions(ffvb, lnv, sporting);
  }

  @ParameterizedTest(name = "Only the worker is interrupted - {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("A late LNV detail response cannot start a sporting or evidence submission")
  void stopsBeforeSubmittingLateDetail(boolean workerOnly) {
    // Given
    CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
    URI url = URI.create("https://lnv-web.dataproject.com/MatchStatistics.aspx?mID=990&ID=901");
    CollectionBackend.Target detail =
        target(CollectionTargetKindEnum.DETAILS).toBuilder()
            .provider(CollectionProviderEnum.LNV)
            .matchId(POOL)
            .url(url)
            .build();
    when(backend.targets(admitted.getCycle().id(), 0))
        .thenReturn(new CollectionBackend.TargetPage(List.of(detail), 0, false));
    LnvAcquisition.Resource page = mock(LnvAcquisition.Resource.class);
    when(lnv.read(url))
        .thenAnswer(
            call -> {
              if (workerOnly) {
                Thread.currentThread().interrupt();
              } else {
                lifecycle.stop();
              }
              return page;
            });
    when(page.detail(detail))
        .thenReturn(new LnvAcquisition.Detail(SportingObservation.Facts.builder().build(), NOW));

    // When
    try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
      Future<?> worker = executor.submit(() -> passage.execute(admitted));

      // Then
      assertThatThrownBy(() -> worker.get(5, TimeUnit.SECONDS))
          .hasCauseInstanceOf(CancellationException.class);
    }
    assertThat(lifecycle.isActive()).isEqualTo(workerOnly);
    verifyNoInteractions(sporting);
    verify(backend, never()).record(any(), any());
    verify(backend, never()).complete(any(), any());
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(CollectionProviderEnum.class)
  @DisplayName(
      "An interrupted publication reader cannot report a provider failure from another thread")
  void cancelsInterruptedPublication(CollectionProviderEnum provider) {
    // Given
    CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
    URI source =
        provider == CollectionProviderEnum.FFVB
            ? SOURCE
            : URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902");
    CollectionBackend.Target first =
        target(CollectionTargetKindEnum.CALENDAR).toBuilder()
            .provider(provider)
            .url(source)
            .build();
    UUID other = new UUID(0, 2);
    CollectionBackend.Target second =
        first.toBuilder().scopeId(other).poolId(other).url(URI.create(source + "&group=2")).build();
    when(backend.targets(admitted.getCycle().id(), 0))
        .thenReturn(new CollectionBackend.TargetPage(List.of(first, second), 0, false));
    Answer<Void> cancelled =
        call -> {
          Thread.currentThread().interrupt();
          throw new CancellationException("Synthetic interruption");
        };
    switch (provider) {
      case FFVB -> when(ffvb.read(any())).thenAnswer(cancelled);
      case LNV -> when(lnv.read(any())).thenAnswer(cancelled);
    }

    // When / Then
    assertThatThrownBy(() -> passage.execute(admitted)).isInstanceOf(CancellationException.class);
    assertThat(lifecycle.isActive()).isTrue();
    verify(backend, never()).record(any(), any());
    verify(backend, never()).complete(any(), any());
    verifyNoInteractions(sporting);
  }

  @ParameterizedTest(name = "Concurrent publication readers - {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("Stopping during an HTML read prevents further exports and sporting writes")
  void stopsBeforeExport(boolean concurrent) {
    // Given
    CollectionBackend.Target first = target(CollectionTargetKindEnum.CALENDAR);
    CollectionBackend.Target other =
        first.toBuilder().url(SOURCE.resolve("vbspo_calendrier.php?tour=01")).build();
    CollectorLifecycle.AdmittedCycle admitted =
        admitFfvb(concurrent ? List.of(first, other) : List.of(first));
    when(ffvb.read(any()))
        .thenAnswer(
            call -> {
              lifecycle.stop();
              return resource;
            });

    // When / Then
    assertThatThrownBy(() -> passage.execute(admitted)).isInstanceOf(CancellationException.class);
    assertThat(meters.find("collection.passage.duration").timers())
        .extracting(timer -> timer.getId().getTag("outcome"), Timer::count)
        .containsExactly(tuple("failed", 1L));
    verify(resource, never()).prepareExport(any());
    verifyNoInteractions(sporting);
    verify(backend, never()).complete(any(), any());
  }

  @Test
  @DisplayName("Rapid and ordinary FFVB calendars share one round read")
  void prioritizesFastCalendarWithinSharedResource() {
    // Given
    URI legacyRound = SOURCE.resolve("vbspo_calendrier.php?tour=01");
    URI round = URI.create(legacyRound + "&calend=COMPLET");
    UUID ordinaryRoundPool = UUID.fromString("00000000-0000-4000-8000-000000000176");
    UUID fastRoundPool = UUID.fromString("00000000-0000-4000-8000-000000000177");
    CollectionBackend.Target ordinary = target(CollectionTargetKindEnum.CALENDAR);
    CollectionBackend.Target ordinaryRound =
        ordinary.toBuilder()
            .url(legacyRound)
            .scopeId(ordinaryRoundPool)
            .poolId(ordinaryRoundPool)
            .build();
    CollectionBackend.Target fastRound =
        ordinaryRound.toBuilder()
            .url(round)
            .scopeId(fastRoundPool)
            .poolId(fastRoundPool)
            .fastWindow(true)
            .build();
    CollectorLifecycle.AdmittedCycle admitted =
        admitFfvb(List.of(ordinary, ordinaryRound, fastRound));
    when(ffvb.read(any())).thenReturn(resource);
    SportingObservation.Calendar matches =
        new SportingObservation.Calendar(true, List.of(), List.of(), List.of());
    when(resource.calendar(any())).thenReturn(new ProviderObservation<>(matches, NOW));
    when(sporting.calendar(any(), any(), eq(matches)))
        .thenReturn(new SportingObservation.CalendarOutcome(List.of(), 0, 0, 0, 0, true));

    // When
    passage.execute(admitted);

    // Then
    InOrder order = inOrder(sporting);
    order.verify(sporting).calendar(eq(fastRoundPool), any(), eq(matches));
    order.verify(sporting).calendar(eq(ordinaryRoundPool), any(), eq(matches));
    verify(sporting).calendar(eq(POOL), any(), eq(matches));
    verify(ffvb).read(round);
    verify(ffvb).read(SOURCE);
    verifyNoMoreInteractions(ffvb);
  }

  private CollectorLifecycle.AdmittedCycle admitPeriodicControl() {
    return admitControl(CollectionModeEnum.PERIODIC);
  }

  private CollectorLifecycle.AdmittedCycle admitControl(CollectionModeEnum mode) {
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    lifecycle.start();
    when(backend.admit(any())).thenAnswer(call -> runningControl(call.getArgument(0), mode));
    UUID request =
        mode == CollectionModeEnum.PERIODIC
            ? null
            : UUID.fromString("00000000-0000-4000-8000-000000000179");
    return lifecycle.admit(CONTROL, null, 0, request);
  }

  private CollectorLifecycle.AdmittedCycle admitFfvb(List<CollectionBackend.Target> calendars) {
    CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
    when(backend.targets(admitted.getCycle().id(), 0))
        .thenReturn(new CollectionBackend.TargetPage(calendars, 0, false));
    return admitted;
  }

  @Nested
  @DisplayName("Official LNV standings after committed final scores")
  class ResultStandings {
    private final UUID calendarMatch = UUID.fromString("00000000-0000-4000-8000-000000000201");
    private final UUID detailMatch = UUID.fromString("00000000-0000-4000-8000-000000000202");
    private final CollectionBackend.Target calendar =
        target(CollectionTargetKindEnum.CALENDAR).toBuilder()
            .provider(CollectionProviderEnum.LNV)
            .groupReference("A")
            .url(
                URI.create(
                    "https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902"))
            .build();
    private final CollectionBackend.Target detail =
        calendar.toBuilder()
            .kind(CollectionTargetKindEnum.DETAILS)
            .scopeId(detailMatch)
            .matchId(detailMatch)
            .nativeMatchReference("2")
            .url(calendar.url().resolve("MatchStatistics.aspx?ID=901&mID=2"))
            .build();
    private final CollectionBackend.Target table =
        calendar.toBuilder()
            .kind(CollectionTargetKindEnum.STANDINGS)
            .url(calendar.url().resolve("CompetitionStandings.aspx?ID=901&PID=902"))
            .build();
    private final LnvAcquisition.Resource calendarPage = mock(LnvAcquisition.Resource.class);
    private final LnvAcquisition.Resource tablePage = mock(LnvAcquisition.Resource.class);
    private final SportingObservation.Standings standings =
        new SportingObservation.Standings(
            StandingsPublicationStateEnum.PUBLISHED, List.of(), List.of());

    @Test
    @DisplayName("Reports LNV calendar acquisition once without supplier URLs")
    void reportsLnvRead() {
      // Given
      CollectorLifecycle.AdmittedCycle cycle = admit(List.of(calendar, detail), List.of());
      provideScores(false, false);
      Logger logger = (Logger) LoggerFactory.getLogger(PassageObservations.class);
      ListAppender<ILoggingEvent> events = new ListAppender<>();
      events.start();
      logger.addAppender(events);
      try {
        // When
        passage.execute(cycle);

        // Then
        assertThat(events.list)
            .singleElement()
            .satisfies(
                event -> {
                  assertThat(event.getKeyValuePairs())
                      .extracting(pair -> pair.key, pair -> pair.value)
                      .contains(
                          tuple("operation", "collection_calendar_read"),
                          tuple("provider", "lnv"),
                          tuple("phase", "acquisition"),
                          tuple("scope", POOL),
                          tuple("cycleId", cycle.getCycle().id()),
                          tuple("outcome", "success"),
                          tuple("collection_observed_at", NOW));
                  assertThat(event.getKeyValuePairs().toString())
                      .doesNotContain("https://", "collection_fast_window");
                });
      } finally {
        logger.detachAppender(events);
        events.stop();
      }
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,true", "true,true"})
    @DisplayName("One conditional table read follows the last changed match in the exact pool")
    void groupsCalendarAndDetailChanges(boolean calendarChanged, boolean detailChanged) {
      // Given
      CollectionBackend.Target otherPool =
          table.toBuilder().poolId(CONTROL).scopeId(CONTROL).build();
      CollectorLifecycle.AdmittedCycle cycle =
          admit(List.of(calendar, detail), List.of(otherPool, table));
      provideScores(calendarChanged, detailChanged);
      when(lnv.read(table.url())).thenReturn(tablePage);
      provideTable(tablePage, table);

      // When
      passage.execute(cycle);

      // Then
      InOrder order = inOrder(sporting, lnv);
      order.verify(sporting).calendar(eq(POOL), any(), any());
      order.verify(sporting).detail(eq(detailMatch), any(), any());
      order.verify(lnv).read(table.url());
      order.verify(sporting).standings(eq(POOL), any(), eq(standings));
      verify(lnv).read(table.url());
      verify(tablePage, never()).standings(otherPool);
    }

    @Test
    @DisplayName("One LNV page serves the due and triggered standings of distinct pools")
    void sharesDueAndTriggeredStandings() {
      // Given
      CollectionBackend.Target dueTable =
          table.toBuilder().poolId(CONTROL).scopeId(CONTROL).groupReference("B").build();
      CollectorLifecycle.AdmittedCycle cycle =
          admit(List.of(calendar, detail, dueTable), List.of(table));
      provideScores(true, true);
      when(lnv.read(table.url())).thenReturn(tablePage);
      provideTable(tablePage, table);
      provideTable(tablePage, dueTable);

      // When
      passage.execute(cycle);

      // Then
      InOrder order = inOrder(sporting, lnv);
      order.verify(sporting).calendar(eq(POOL), any(), any());
      order.verify(sporting).detail(eq(detailMatch), any(), any());
      order.verify(lnv).read(table.url());
      verify(lnv).read(table.url());
      verify(sporting).standings(eq(POOL), any(), eq(standings));
      verify(sporting).standings(eq(CONTROL), any(), eq(standings));
    }

    @ParameterizedTest
    @CsvSource({"false, true", "true, false"})
    @DisplayName("Both a changed score and a qualified table are required for an extra read")
    void skipsWithoutChangeOrQualifiedTable(boolean changed, boolean qualified) {
      // Given
      CollectionBackend.Target available =
          qualified ? table : table.toBuilder().poolId(CONTROL).scopeId(CONTROL).build();
      CollectorLifecycle.AdmittedCycle cycle = admit(List.of(calendar, detail), List.of(available));
      provideScores(changed, changed);

      // When
      passage.execute(cycle);

      // Then
      verify(sporting).detail(eq(detailMatch), any(), any());
      verify(lnv, never()).read(table.url());
    }

    @ParameterizedTest(name = "Table independently due - {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("A later calendar page also serves the affected pool's official table")
    void reusesLaterScheduledPage(boolean due) {
      // Given
      CollectionBackend.Target otherCalendar =
          calendar.toBuilder().scopeId(CONTROL).poolId(CONTROL).url(table.url()).build();
      CollectorLifecycle.AdmittedCycle cycle =
          due
              ? admit(List.of(calendar, otherCalendar, table, detail), List.of())
              : admit(List.of(calendar, otherCalendar, detail), List.of(table));
      provideScores(true, false);
      SportingObservation.Calendar empty =
          new SportingObservation.Calendar(true, List.of(), List.of(), List.of());
      when(lnv.read(table.url())).thenReturn(tablePage);
      when(tablePage.calendar(otherCalendar))
          .thenReturn(new LnvAcquisition.Calendar(empty, NOW, null));
      when(sporting.calendar(eq(CONTROL), any(), eq(empty)))
          .thenReturn(new SportingObservation.CalendarOutcome(List.of(), 0, 0, 0, 0, true));
      provideTable(tablePage, table);

      // When
      passage.execute(cycle);

      // Then
      InOrder order = inOrder(sporting, lnv);
      order.verify(sporting).calendar(eq(POOL), any(), any());
      order.verify(lnv).read(table.url());
      order.verify(sporting).standings(eq(POOL), any(), eq(standings));
      order.verify(sporting).detail(eq(detailMatch), any(), any());
      verify(lnv).read(table.url());
    }

    @Test
    @DisplayName(
        "A due standalone table waits for both scores and its failed read ends the attempt")
    void defersDueStandingsAndCompletesAfterFailure() {
      // Given
      CollectorLifecycle.AdmittedCycle cycle = admit(List.of(table, calendar, detail), List.of());
      provideScores(true, true);
      when(lnv.read(table.url()))
          .thenThrow(new UncheckedIOException(new IOException("Unavailable table")));

      // When
      passage.execute(cycle);

      // Then
      InOrder order = inOrder(sporting, lnv, backend);
      order.verify(sporting).calendar(eq(POOL), any(), any());
      order.verify(sporting).detail(eq(detailMatch), any(), any());
      order.verify(lnv).read(table.url());
      order.verify(backend).complete(cycle.getCycle().id(), NOW);
      verify(lnv).read(table.url());
      verify(sporting, never()).standings(any(), any(), any());
    }

    @Test
    @DisplayName(
        "A scheduled table sharing the calendar page requires one fresh read after both changes")
    void rereadsAnEarlierSharedPageOnce() {
      // Given
      CollectionBackend.Target shared = table.toBuilder().url(calendar.url()).build();
      CollectorLifecycle.AdmittedCycle cycle = admit(List.of(calendar, shared, detail), List.of());
      provideScores(true, true);
      when(lnv.read(calendar.url())).thenReturn(calendarPage, tablePage);
      provideTable(calendarPage, shared);
      provideTable(tablePage, shared);

      // When
      passage.execute(cycle);

      // Then
      InOrder order = inOrder(sporting, lnv);
      order.verify(lnv).read(calendar.url());
      order.verify(sporting).calendar(eq(POOL), any(), any());
      order.verify(sporting).standings(eq(POOL), any(), eq(standings));
      order.verify(sporting).detail(eq(detailMatch), any(), any());
      order.verify(lnv).read(calendar.url());
      order.verify(sporting).standings(eq(POOL), any(), eq(standings));
      verify(lnv, times(2)).read(calendar.url());
    }

    @Test
    @DisplayName("The changed calendar advances its due detail during an independent read")
    void advancesFrozenDetailDuringAnIndependentRead() {
      // Given
      CollectionBackend.Target due = detail.toBuilder().fastWindow(true).build();
      CollectionBackend.Target otherCalendar =
          calendar.toBuilder()
              .scopeId(CONTROL)
              .poolId(CONTROL)
              .url(calendar.url().resolve("CompetitionMatches.aspx?ID=901&PID=903"))
              .build();
      CollectorLifecycle.AdmittedCycle cycle =
          admit(List.of(calendar, otherCalendar, due), List.of());
      SportingObservation.Match match =
          new SportingObservation.Match(
              "2",
              new SportingObservation.Team("Home", "A", null, null),
              new SportingObservation.Team("Away", "B", null, null),
              finalScore(1, 3),
              due.url());
      SportingObservation.Calendar rows =
          new SportingObservation.Calendar(true, List.of(match), List.of(), List.of());
      SportingObservation.Calendar empty =
          new SportingObservation.Calendar(true, List.of(), List.of(), List.of());
      LnvAcquisition.Resource otherPage = mock(LnvAcquisition.Resource.class);
      LnvAcquisition.Resource detailPage = mock(LnvAcquisition.Resource.class);
      CountDownLatch pointsAccepted = new CountDownLatch(1);
      when(lnv.read(calendar.url())).thenReturn(calendarPage);
      when(lnv.read(otherCalendar.url()))
          .thenAnswer(
              invocation -> {
                assertThat(pointsAccepted.await(5, TimeUnit.SECONDS)).isTrue();
                return otherPage;
              });
      when(lnv.read(due.url())).thenReturn(detailPage);
      when(calendarPage.calendar(calendar))
          .thenReturn(new LnvAcquisition.Calendar(rows, NOW, null));
      when(otherPage.calendar(otherCalendar))
          .thenReturn(new LnvAcquisition.Calendar(empty, NOW, null));
      when(sporting.calendar(eq(POOL), any(), eq(rows)))
          .thenReturn(
              new SportingObservation.CalendarOutcome(
                  List.of(followUp(due, false)), 1, 0, 0, 0, true));
      when(sporting.calendar(eq(CONTROL), any(), eq(empty)))
          .thenReturn(new SportingObservation.CalendarOutcome(List.of(), 0, 0, 0, 0, true));
      SportingObservation.Facts points =
          SportingObservation.Facts.builder()
              .sets(
                  JsonNullable.of(
                      List.of(
                          new SportingObservation.SetScore(25, 20),
                          new SportingObservation.SetScore(22, 25),
                          new SportingObservation.SetScore(19, 25),
                          new SportingObservation.SetScore(21, 25))))
              .build();
      when(detailPage.detail(due)).thenReturn(new LnvAcquisition.Detail(points, NOW));
      when(sporting.detail(eq(detailMatch), any(), eq(points)))
          .thenAnswer(
              invocation -> {
                pointsAccepted.countDown();
                return new SportingObservation.Outcome(
                    "2", ObservationOutcomeEnum.ACCEPTED, detailMatch, null, null, null);
              });

      // When
      passage.execute(cycle);

      // Then
      InOrder order = inOrder(sporting, lnv, detailPage);
      order.verify(sporting).calendar(eq(POOL), any(), eq(rows));
      order.verify(lnv).read(due.url());
      order.verify(detailPage).detail(due);
      order.verify(sporting).detail(eq(detailMatch), any(), eq(points));
      order.verify(sporting).calendar(eq(CONTROL), any(), eq(empty));
      verify(lnv).read(otherCalendar.url());
      verify(lnv).read(due.url());
    }

    @Test
    @DisplayName("A direct partial score gets one later sporting read before standings")
    void limitsDirectScoreFollowUpAndKeepsDocumentsFromTheDueRead() {
      // Given
      CollectorLifecycle.AdmittedCycle cycle = admit(List.of(detail), List.of(table));
      LnvAcquisition.Resource first = mock(LnvAcquisition.Resource.class);
      LnvAcquisition.Resource second = mock(LnvAcquisition.Resource.class);
      SportingObservation.Facts initial = finalScore(1, 3);
      SportingObservation.Facts corrected = finalScore(2, 3);
      SportingObservation.Facts scoresheet =
          SportingObservation.Facts.builder()
              .scoresheetUrl(JsonNullable.of(detail.url().resolve("Scoresheet.pdf")))
              .build();
      SportingObservation.Facts statistics =
          SportingObservation.Facts.builder()
              .statisticsUrl(JsonNullable.of(detail.url().resolve("Statistics.pdf")))
              .build();
      when(lnv.read(detail.url())).thenReturn(first, second);
      when(first.detail(detail)).thenReturn(new LnvAcquisition.Detail(initial, NOW));
      when(second.detail(detail)).thenReturn(new LnvAcquisition.Detail(corrected, NOW));
      when(first.prepareDocument(detail, DocumentTab.SCORESHEET))
          .thenReturn(() -> new LnvAcquisition.Detail(scoresheet, NOW));
      when(first.prepareDocument(detail, DocumentTab.DATA_VOLLEY))
          .thenReturn(() -> new LnvAcquisition.Detail(statistics, NOW));
      when(sporting.detail(eq(detailMatch), any(), eq(initial))).thenReturn(followUp(detail, null));
      when(sporting.detail(eq(detailMatch), any(), eq(corrected)))
          .thenReturn(followUp(detail, null));
      SportingObservation.Outcome accepted =
          new SportingObservation.Outcome(
              "2", ObservationOutcomeEnum.ACCEPTED, detailMatch, null, null, null);
      when(sporting.detail(eq(detailMatch), any(), eq(scoresheet))).thenReturn(accepted);
      when(sporting.detail(eq(detailMatch), any(), eq(statistics))).thenReturn(accepted);
      when(lnv.read(table.url())).thenReturn(tablePage);
      provideTable(tablePage, table);

      // When
      passage.execute(cycle);

      // Then
      ArgumentCaptor<SportingObservation.Context> firstRead =
          ArgumentCaptor.forClass(SportingObservation.Context.class);
      ArgumentCaptor<SportingObservation.Context> laterRead =
          ArgumentCaptor.forClass(SportingObservation.Context.class);
      InOrder order = inOrder(sporting, lnv);
      order.verify(lnv).read(detail.url());
      order.verify(sporting).detail(eq(detailMatch), firstRead.capture(), eq(initial));
      order.verify(lnv).read(detail.url());
      order.verify(sporting).detail(eq(detailMatch), laterRead.capture(), eq(corrected));
      order.verify(lnv).read(table.url());
      order.verify(sporting).standings(eq(POOL), any(), eq(standings));
      order.verify(sporting).detail(eq(detailMatch), any(), eq(scoresheet));
      order.verify(sporting).detail(eq(detailMatch), any(), eq(statistics));
      assertThat(laterRead.getValue().readOrdinal())
          .isGreaterThan(firstRead.getValue().readOrdinal());
      verify(lnv, times(2)).read(detail.url());
      verify(lnv).read(table.url());
      verify(second, never()).prepareDocument(any(), any());
      verify(sporting).detail(eq(detailMatch), any(), eq(scoresheet));
      verify(sporting).detail(eq(detailMatch), any(), eq(statistics));
    }

    private SportingObservation.Outcome followUp(CollectionBackend.Target target, Boolean created) {
      return new SportingObservation.Outcome(
          "2",
          ObservationOutcomeEnum.ACCEPTED,
          detailMatch,
          null,
          null,
          null,
          created,
          true,
          target.url());
    }

    private CollectorLifecycle.AdmittedCycle admit(
        List<CollectionBackend.Target> ordinary, List<CollectionBackend.Target> conditional) {
      CollectorLifecycle.AdmittedCycle cycle = admitPeriodicControl();
      when(backend.targets(cycle.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(ordinary, 0, false, conditional));
      return cycle;
    }

    private void provideScores(boolean calendarChanged, boolean detailChanged) {
      SportingObservation.Facts facts = finalScore(3, 1);
      SportingObservation.Match match =
          new SportingObservation.Match(
              "1",
              new SportingObservation.Team("Home", "A", null, null),
              new SportingObservation.Team("Away", "B", null, null),
              facts,
              null);
      SportingObservation.Calendar rows =
          new SportingObservation.Calendar(true, List.of(match), List.of(), List.of());
      LnvAcquisition.Resource detailPage = mock(LnvAcquisition.Resource.class);
      when(lnv.read(calendar.url())).thenReturn(calendarPage);
      when(lnv.read(detail.url())).thenReturn(detailPage);
      when(calendarPage.calendar(calendar))
          .thenReturn(new LnvAcquisition.Calendar(rows, NOW, null));
      when(detailPage.detail(detail)).thenReturn(new LnvAcquisition.Detail(facts, NOW));
      when(sporting.calendar(eq(POOL), any(), eq(rows)))
          .thenReturn(
              new SportingObservation.CalendarOutcome(
                  List.of(
                      new SportingObservation.Outcome(
                          "1",
                          ObservationOutcomeEnum.ACCEPTED,
                          calendarMatch,
                          null,
                          null,
                          null,
                          false,
                          calendarChanged)),
                  1,
                  0,
                  0,
                  0,
                  true));
      when(sporting.detail(eq(detailMatch), any(), eq(facts)))
          .thenReturn(
              new SportingObservation.Outcome(
                  "2",
                  ObservationOutcomeEnum.ACCEPTED,
                  detailMatch,
                  null,
                  null,
                  null,
                  null,
                  detailChanged));
    }

    private void provideTable(LnvAcquisition.Resource resource, CollectionBackend.Target target) {
      when(resource.standings(target)).thenReturn(new ProviderObservation<>(standings, NOW));
      when(sporting.standings(eq(target.poolId()), any(), eq(standings)))
          .thenReturn(
              new SportingObservation.Outcome(
                  null, ObservationOutcomeEnum.UNCHANGED, target.poolId(), null, null, null));
    }
  }

  /** Proves independent document and detail outcomes within admitted calendars. */
  @Nested
  @DisplayName("LNV match enrichment")
  class LnvEnrichment {
    @Test
    @DisplayName("An initial pool retry integrates the calendar and standings from the same read")
    void retriesInitialPoolThroughOrdinaryStages() {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitControl(CollectionModeEnum.INITIAL_IMPORT);
      UUID home = UUID.fromString("00000000-0000-4000-8000-000000000173");
      UUID away = UUID.fromString("00000000-0000-4000-8000-000000000174");
      UUID match = UUID.fromString("00000000-0000-4000-8000-000000000175");
      URI page =
          URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902");
      CollectionBackend.Target calendarTarget =
          target(CollectionTargetKindEnum.CALENDAR).toBuilder()
              .provider(CollectionProviderEnum.LNV)
              .url(page)
              .build();
      CollectionBackend.Target standingsTarget =
          calendarTarget.toBuilder().kind(CollectionTargetKindEnum.STANDINGS).build();
      SportingObservation.Calendar calendar =
          new SportingObservation.Calendar(
              true,
              List.of(
                  new SportingObservation.Match(
                      "M1",
                      new SportingObservation.Team("Home", "100", null, null),
                      new SportingObservation.Team("Away", "101", null, null),
                      SportingObservation.Facts.builder().build(),
                      null)),
              List.of(),
              List.of());
      SportingObservation.Standings standings =
          new SportingObservation.Standings(
              StandingsPublicationStateEnum.PUBLISHED, List.of(), List.of());
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(
              new CollectionBackend.TargetPage(List.of(calendarTarget, standingsTarget), 0, false));
      LnvAcquisition.Resource resource = mock(LnvAcquisition.Resource.class);
      when(lnv.read(page)).thenReturn(resource);
      when(resource.calendar(calendarTarget))
          .thenReturn(new LnvAcquisition.Calendar(calendar, NOW, null));
      when(resource.standings(standingsTarget))
          .thenReturn(new ProviderObservation<>(standings, NOW));
      when(sporting.calendar(eq(POOL), any(), eq(calendar)))
          .thenReturn(
              new SportingObservation.CalendarOutcome(
                  List.of(
                      new SportingObservation.Outcome(
                          "M1",
                          ObservationOutcomeEnum.ACCEPTED,
                          match,
                          null,
                          home,
                          away,
                          false,
                          false)),
                  1,
                  0,
                  0,
                  0,
                  true));
      when(sporting.standings(eq(POOL), any(), eq(standings)))
          .thenReturn(
              new SportingObservation.Outcome(
                  "902", ObservationOutcomeEnum.ACCEPTED, POOL, null, null, null));

      // When
      passage.execute(admitted);

      // Then
      verify(lnv).read(page);
      verify(sporting).calendar(eq(POOL), any(), eq(calendar));
      verify(sporting).standings(eq(POOL), any(), eq(standings));
      ArgumentCaptor<CollectionBackend.Result> evidence =
          ArgumentCaptor.forClass(CollectionBackend.Result.class);
      verify(backend, times(4)).record(eq(admitted.getCycle().id()), evidence.capture());
      assertThat(evidence.getAllValues())
          .allSatisfy(
              result -> assertThat(result.outcome()).isEqualTo(CollectionOutcomeEnum.SUCCESS));
      assertThat(
              evidence.getAllValues().stream()
                  .filter(result -> result.scopeId().equals(POOL))
                  .toList())
          .extracting(CollectionBackend.Result::readOrdinal)
          .containsOnly(1L);
      verify(sporting, never()).detail(any(), any(), any());
      verifyNoInteractions(discovery);
    }

    @Test
    @DisplayName("Only newly resolved matches get their first detail during calendar collection")
    void enrichesNewMatchesWithinCalendar() {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      UUID newMatch = UUID.fromString("00000000-0000-4000-8000-000000000171");
      UUID oldMatch = UUID.fromString("00000000-0000-4000-8000-000000000172");
      UUID home = UUID.fromString("00000000-0000-4000-8000-000000000173");
      UUID away = UUID.fromString("00000000-0000-4000-8000-000000000174");
      URI page =
          URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902");
      CollectionBackend.Target target =
          target(CollectionTargetKindEnum.CALENDAR).toBuilder()
              .provider(CollectionProviderEnum.LNV)
              .url(page)
              .competitionReference("901")
              .poolReference("902")
              .groupReference("903")
              .build();
      SportingObservation.Team homeTeam = new SportingObservation.Team("Home", "01", null, null);
      SportingObservation.Team awayTeam = new SportingObservation.Team("Away", "02", null, null);
      SportingObservation.Facts facts = SportingObservation.Facts.builder().build();
      SportingObservation.Calendar calendar =
          new SportingObservation.Calendar(
              true,
              List.of(
                  new SportingObservation.Match(
                      "new",
                      homeTeam,
                      awayTeam,
                      facts,
                      page.resolve("MatchStatistics.aspx?mID=new&ID=901")),
                  new SportingObservation.Match(
                      "old",
                      homeTeam,
                      awayTeam,
                      facts,
                      page.resolve("MatchStatistics.aspx?mID=old&ID=901"))),
              List.of(),
              List.of());
      LnvAcquisition.Resource shared = mock(LnvAcquisition.Resource.class);
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));
      when(lnv.read(page)).thenReturn(shared);
      when(shared.calendar(target)).thenReturn(new LnvAcquisition.Calendar(calendar, NOW, null));
      when(sporting.calendar(eq(POOL), any(), eq(calendar)))
          .thenReturn(
              new SportingObservation.CalendarOutcome(
                  List.of(
                      new SportingObservation.Outcome(
                          "new",
                          ObservationOutcomeEnum.ACCEPTED,
                          newMatch,
                          null,
                          home,
                          away,
                          true,
                          false),
                      new SportingObservation.Outcome(
                          "old",
                          ObservationOutcomeEnum.ACCEPTED,
                          oldMatch,
                          null,
                          home,
                          away,
                          false,
                          false)),
                  2,
                  0,
                  0,
                  0,
                  true));
      LnvAcquisition.Resource detail = mock(LnvAcquisition.Resource.class);
      when(lnv.read(page.resolve("MatchStatistics.aspx?mID=new&ID=901"))).thenReturn(detail);
      when(detail.detail(any())).thenReturn(new LnvAcquisition.Detail(facts, NOW));
      when(sporting.detail(eq(newMatch), any(), eq(facts)))
          .thenReturn(
              new SportingObservation.Outcome(
                  "new", ObservationOutcomeEnum.ACCEPTED, newMatch, null, null, null));

      // When
      passage.execute(admitted);

      // Then
      verify(sporting).detail(eq(newMatch), any(), eq(facts));
      verify(sporting, never()).detail(eq(oldMatch), any(), any());
    }

    @Test
    @DisplayName(
        "One discovery page submits both admitted LNV calendars before a sibling phase fails")
    void sharesDiscoveryPage() {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      UUID cycle = admitted.getCycle().id();
      Instant readAt = NOW.minusSeconds(5);
      UUID secondPool = UUID.fromString("00000000-0000-4000-8000-000000000155");
      URI page =
          URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902");
      URI sibling = page.resolve("CompetitionMatches.aspx?ID=901&PID=905");
      CollectionBackend.Target source =
          CollectionBackend.Target.builder()
              .scopeId(CONTROL)
              .sourceBindingId(CONTROL)
              .provider(CollectionProviderEnum.LNV)
              .kind(CollectionTargetKindEnum.DISCOVERY)
              .url(page)
              .seasonLabel("2026/2027")
              .organizerReference("901")
              .build();
      CollectionBackend.Target calendar =
          target(CollectionTargetKindEnum.CALENDAR).toBuilder()
              .provider(CollectionProviderEnum.LNV)
              .sourceBindingId(CONTROL)
              .groupReference("903")
              .url(page)
              .build();
      CollectionBackend.Target secondCalendar =
          calendar.toBuilder().scopeId(secondPool).poolId(secondPool).groupReference("904").build();
      ProviderPages http = mock(ProviderPages.class);
      byte[] html =
          """
          <title>Alterna VOLSTAR 2026/2027</title>
          <a href='CompetitionMatches.aspx?ID=901&PID=902'>Regular</a>
          <a href='CompetitionMatches.aspx?ID=901&PID=905'>Playoffs</a>
          <div class=rmpView id=Content_Main_903><span id=group_lbl_title>Group A</span></div>
          <div class=rmpView id=Content_Main_904><span id=group_lbl_title>Group B</span></div>
          """
              .getBytes(StandardCharsets.UTF_8);
      ProviderResponse response = new ProviderResponse(html, page);
      doReturn(response).when(http).page(page);
      doThrow(new UncheckedIOException(new IOException("Synthetic unavailable sibling")))
          .when(http)
          .page(sibling);
      DiscoverSeasonSources realDiscovery =
          new DiscoverSeasonSources(
              http,
              http,
              new FfvbDiscovery(),
              new LnvDiscovery(),
              backend,
              lifecycle,
              Clock.fixed(readAt, ZoneOffset.UTC));
      CollectPassage sharedPassage =
          new CollectPassage(
              backend,
              sporting,
              ffvb,
              lnv,
              clubs,
              geocoder,
              realDiscovery,
              lifecycle,
              Clock.fixed(NOW, ZoneOffset.UTC),
              new CollectionStageMapperImpl(),
              meters,
              Tracer.NOOP,
              new FfvbPassageActivity());
      LnvAcquisition.Resource shared = mock(LnvAcquisition.Resource.class);
      SportingObservation.Calendar empty =
          new SportingObservation.Calendar(true, List.of(), List.of(), List.of());
      when(lnv.fromPage(any(), eq(page), eq(readAt))).thenReturn(shared);
      LnvAcquisition.Calendar calendarRead = new LnvAcquisition.Calendar(empty, readAt, null);
      when(shared.calendar(calendar)).thenReturn(calendarRead);
      when(shared.calendar(secondCalendar)).thenReturn(calendarRead);
      when(backend.targets(cycle, 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(source, calendar), 0, true));
      when(backend.targets(cycle, 1))
          .thenReturn(new CollectionBackend.TargetPage(List.of(secondCalendar), 1, false));
      when(sporting.calendar(eq(POOL), any(), eq(empty)))
          .thenReturn(new SportingObservation.CalendarOutcome(List.of(), 0, 0, 0, 0, true));
      when(sporting.calendar(eq(secondPool), any(), eq(empty)))
          .thenReturn(new SportingObservation.CalendarOutcome(List.of(), 0, 0, 0, 0, true));
      when(sporting.catalog(eq(CONTROL), any(), any()))
          .thenReturn(
              new SportingObservation.CatalogOutcome(
                  List.of(
                      new SportingObservation.Outcome(
                          "903", ObservationOutcomeEnum.UNCHANGED, POOL, null, null, null),
                      new SportingObservation.Outcome(
                          "904", ObservationOutcomeEnum.UNCHANGED, secondPool, null, null, null)),
                  false));

      // When
      sharedPassage.execute(admitted);

      // Then
      InOrder order = inOrder(backend, http, sporting);
      ArgumentCaptor<CollectionBackend.Result> results =
          ArgumentCaptor.forClass(CollectionBackend.Result.class);
      ArgumentCaptor<SportingObservation.Catalog> catalog =
          ArgumentCaptor.forClass(SportingObservation.Catalog.class);
      SportingObservation.Context pageContext =
          new SportingObservation.Context(cycle, 2, readAt, null);
      order.verify(backend).targets(cycle, 0);
      order.verify(backend).targets(cycle, 1);
      order.verify(http).page(page);
      order.verify(backend).record(eq(cycle), results.capture());
      order.verify(sporting).calendar(POOL, pageContext, empty);
      order.verify(backend, times(2)).record(eq(cycle), results.capture());
      order.verify(sporting).calendar(secondPool, pageContext, empty);
      order.verify(backend).record(eq(cycle), results.capture());
      order.verify(http).page(sibling);
      order.verify(backend).record(eq(cycle), results.capture());
      order
          .verify(sporting)
          .catalog(
              eq(CONTROL),
              eq(new SportingObservation.Context(cycle, 1, readAt, null)),
              catalog.capture());
      order.verify(backend).record(eq(cycle), results.capture());
      order.verify(backend).complete(cycle, NOW);
      assertThat(catalog.getValue().complete()).isFalse();
      assertThat(catalog.getValue().pools())
          .extracting(SportingObservation.Pool::groupReference)
          .containsExactly("903", "904");
      assertThat(results.getAllValues())
          .extracting(
              CollectionBackend.Result::scopeId,
              CollectionBackend.Result::stage,
              CollectionBackend.Result::phase,
              CollectionBackend.Result::readOrdinal,
              CollectionBackend.Result::outcome)
          .containsExactly(
              tuple(
                  POOL,
                  CollectionStageEnum.CALENDAR,
                  CollectionPhaseEnum.ACQUISITION,
                  2L,
                  CollectionOutcomeEnum.SUCCESS),
              tuple(
                  POOL,
                  CollectionStageEnum.CALENDAR,
                  CollectionPhaseEnum.INTEGRATION,
                  2L,
                  CollectionOutcomeEnum.SUCCESS),
              tuple(
                  secondPool,
                  CollectionStageEnum.CALENDAR,
                  CollectionPhaseEnum.ACQUISITION,
                  2L,
                  CollectionOutcomeEnum.SUCCESS),
              tuple(
                  secondPool,
                  CollectionStageEnum.CALENDAR,
                  CollectionPhaseEnum.INTEGRATION,
                  2L,
                  CollectionOutcomeEnum.SUCCESS),
              tuple(
                  CONTROL,
                  CollectionStageEnum.DISCOVERY,
                  CollectionPhaseEnum.ACQUISITION,
                  1L,
                  CollectionOutcomeEnum.PARTIAL),
              tuple(
                  CONTROL,
                  CollectionStageEnum.DISCOVERY,
                  CollectionPhaseEnum.INTEGRATION,
                  1L,
                  CollectionOutcomeEnum.SUCCESS));
      verify(backend, times(6)).record(eq(cycle), any());
      verify(lnv, never()).read(any());
      verifyNoMoreInteractions(http, sporting);
    }

    @Test
    @DisplayName(
        "A refused information-sheet association remains visible after a successful detail read")
    void preservesDocumentRefusal() {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      UUID match = UUID.fromString("00000000-0000-4000-8000-000000000171");
      URI page =
          URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902");
      URI detailUrl = page.resolve("MatchStatistics.aspx?ID=901&mID=990");
      CollectionBackend.Target calendarTarget =
          target(CollectionTargetKindEnum.CALENDAR).toBuilder()
              .provider(CollectionProviderEnum.LNV)
              .url(page)
              .build();
      CollectionBackend.Target detailTarget =
          calendarTarget.toBuilder()
              .kind(CollectionTargetKindEnum.DETAILS)
              .scopeId(match)
              .matchId(match)
              .url(detailUrl)
              .build();
      SportingObservation.Facts facts = SportingObservation.Facts.builder().build();
      SportingObservation.Team home = new SportingObservation.Team("Home", "01", null, null);
      SportingObservation.Team away = new SportingObservation.Team("Away", "02", null, null);
      SportingObservation.Calendar calendar =
          new SportingObservation.Calendar(
              true,
              List.of(new SportingObservation.Match("990", home, away, facts, detailUrl)),
              List.of(),
              List.of());
      LnvAcquisition.Resource calendarResource = mock(LnvAcquisition.Resource.class);
      LnvAcquisition.Resource detailResource = mock(LnvAcquisition.Resource.class);
      SportingObservation.InformationSheet sheet =
          new SportingObservation.InformationSheet("2026/2027", "AALNV", "001");
      SportingObservation.Facts documentFacts =
          SportingObservation.Facts.builder().informationSheet(JsonNullable.of(sheet)).build();
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(
              new CollectionBackend.TargetPage(List.of(calendarTarget, detailTarget), 0, false));
      when(lnv.read(page)).thenReturn(calendarResource);
      when(calendarResource.calendar(calendarTarget))
          .thenReturn(new LnvAcquisition.Calendar(calendar, NOW, "LAM"));
      when(lnv.documentIndexes(any()))
          .thenAnswer(
              call -> {
                LongSupplier nextOrdinal = call.getArgument(0);
                return (LnvAcquisition.DocumentIndexes)
                    (owner, evidence) ->
                        new LnvAcquisition.DocumentRead(
                            ProviderReadAttempt.capture(() -> Map.of("990", sheet)),
                            NOW,
                            nextOrdinal.getAsLong());
              });
      when(sporting.calendar(eq(POOL), any(), eq(calendar)))
          .thenReturn(
              new SportingObservation.CalendarOutcome(
                  List.of(
                      new SportingObservation.Outcome(
                          "990",
                          ObservationOutcomeEnum.ACCEPTED,
                          match,
                          null,
                          null,
                          null,
                          false,
                          false)),
                  1,
                  0,
                  0,
                  0,
                  true));
      when(sporting.detail(eq(match), any(), eq(documentFacts)))
          .thenReturn(
              new SportingObservation.Outcome(
                  "990",
                  ObservationOutcomeEnum.REJECTED,
                  match,
                  URI.create("urn:blockout:document-refused"),
                  null,
                  null));
      when(lnv.read(detailUrl)).thenReturn(detailResource);
      when(detailResource.detail(detailTarget)).thenReturn(new LnvAcquisition.Detail(facts, NOW));
      when(sporting.detail(eq(match), any(), eq(facts)))
          .thenReturn(
              new SportingObservation.Outcome(
                  "990", ObservationOutcomeEnum.ACCEPTED, match, null, null, null));

      // When
      passage.execute(admitted);

      // Then
      ArgumentCaptor<SportingObservation.Context> documentContext =
          ArgumentCaptor.forClass(SportingObservation.Context.class);
      verify(sporting).detail(eq(match), documentContext.capture(), eq(documentFacts));
      assertThat(documentContext.getValue().readOrdinal()).isEqualTo(3);
      ArgumentCaptor<CollectionBackend.Result> results =
          ArgumentCaptor.forClass(CollectionBackend.Result.class);
      verify(backend, atLeastOnce()).record(eq(admitted.getCycle().id()), results.capture());
      assertThat(results.getAllValues())
          .filteredOn(
              item ->
                  item.scopeId().equals(match) && item.phase() == CollectionPhaseEnum.INTEGRATION)
          .singleElement()
          .satisfies(
              last -> {
                assertThat(last.readOrdinal()).isEqualTo(documentContext.getValue().readOrdinal());
                assertThat(last.outcome()).isEqualTo(CollectionOutcomeEnum.PARTIAL);
                assertThat(last.obtainedCount()).isEqualTo(1);
                assertThat(last.rejectedCount()).isEqualTo(1);
                assertThat(last.reason())
                    .contains("Information-sheet association", "document-refused");
                assertThat(last.reasonType())
                    .isEqualTo(URI.create("urn:blockout:document-refused"));
              });
    }
  }

  /** Proves stage isolation, partial outcomes and lifecycle interruption. */
  @Nested
  @DisplayName("Calendar stage execution")
  class CalendarExecution {

    @ParameterizedTest(name = "Table evidence {0}")
    @EnumSource(
        value = CollectionBackendFailure.Kind.class,
        names = {"REJECTED", "UNCONFIRMED"})
    @NullSource
    @DisplayName("One FFVB table failure preserves both calendars and needs evidence to close")
    void isolatesConditionalStandingsInSharedExport(CollectionBackendFailure.Kind lost) {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      UUID sibling = new UUID(0, 175);
      CollectionBackend.Target changed = target(CollectionTargetKindEnum.CALENDAR);
      CollectionBackend.Target unchanged =
          changed.toBuilder().scopeId(sibling).poolId(sibling).build();
      CollectionBackend.Target table = target(CollectionTargetKindEnum.STANDINGS);
      CollectionBackend.Target otherTable =
          table.toBuilder().scopeId(sibling).poolId(sibling).build();
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(
              new CollectionBackend.TargetPage(
                  List.of(changed, unchanged), 0, false, List.of(table, otherTable)));
      when(ffvb.read(SOURCE)).thenReturn(resource);
      SportingObservation.Team home = new SportingObservation.Team("Home", "A", null, null);
      SportingObservation.Team away = new SportingObservation.Team("Away", "B", null, null);
      List<SportingObservation.Match> matches =
          List.of(
              new SportingObservation.Match("1", home, away, finalScore(3, 1), null),
              new SportingObservation.Match("2", away, home, finalScore(2, 3), null));
      SportingObservation.Calendar rows =
          new SportingObservation.Calendar(true, matches, List.of(), List.of());
      when(resource.calendar(any())).thenReturn(new ProviderObservation<>(rows, NOW));
      List<SportingObservation.Outcome> changedScores =
          List.of(acceptedScore("1", 1, true), acceptedScore("2", 2, true));
      List<SportingObservation.Outcome> otherScores =
          List.of(
              acceptedScore("1", 3, false),
              new SportingObservation.Outcome(
                  "2", ObservationOutcomeEnum.UNCHANGED, new UUID(0, 4), null, null, null));
      when(sporting.calendar(eq(POOL), any(), eq(rows)))
          .thenReturn(new SportingObservation.CalendarOutcome(changedScores, 2, 0, 0, 0, true));
      when(sporting.calendar(eq(sibling), any(), eq(rows)))
          .thenReturn(new SportingObservation.CalendarOutcome(otherScores, 1, 1, 0, 0, true));
      when(resource.standings(table)).thenThrow(new FfvbAcquisitionException("Unreadable table"));
      if (lost != null) {
        doThrow(new CollectionBackendFailure(lost, null))
            .when(backend)
            .record(
                eq(admitted.getCycle().id()),
                argThat(result -> result.stage() == CollectionStageEnum.STANDINGS));
      }

      // When / Then
      if (lost == null) {
        passage.execute(admitted);
        verify(backend).complete(admitted.getCycle().id(), NOW);
      } else {
        assertThatThrownBy(() -> passage.execute(admitted))
            .isInstanceOfSatisfying(
                CollectionBackendFailure.class,
                failure -> assertThat(failure.getKind()).isEqualTo(lost));
        verify(backend, never()).complete(any(), any());
      }
      verify(sporting).calendar(eq(sibling), any(), eq(rows));
      verify(ffvb).read(SOURCE);
      verify(resource).standings(table);
      verify(resource, never()).standings(otherTable);
      ArgumentCaptor<CollectionBackend.Result> evidence =
          ArgumentCaptor.forClass(CollectionBackend.Result.class);
      verify(backend, times(5)).record(eq(admitted.getCycle().id()), evidence.capture());
      assertThat(evidence.getAllValues())
          .filteredOn(item -> item.scopeId().equals(POOL))
          .extracting(
              CollectionBackend.Result::stage,
              CollectionBackend.Result::phase,
              CollectionBackend.Result::outcome)
          .containsExactly(
              tuple(
                  CollectionStageEnum.CALENDAR,
                  CollectionPhaseEnum.ACQUISITION,
                  CollectionOutcomeEnum.SUCCESS),
              tuple(
                  CollectionStageEnum.STANDINGS,
                  CollectionPhaseEnum.ACQUISITION,
                  CollectionOutcomeEnum.FAILED),
              tuple(
                  CollectionStageEnum.CALENDAR,
                  CollectionPhaseEnum.INTEGRATION,
                  CollectionOutcomeEnum.SUCCESS));
    }

    private SportingObservation.Outcome acceptedScore(String reference, long id, boolean changed) {
      return new SportingObservation.Outcome(
          reference,
          ObservationOutcomeEnum.ACCEPTED,
          new UUID(0, id),
          null,
          null,
          null,
          false,
          changed);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(CollectionProviderEnum.class)
    @DisplayName("Keeps independent standings when calendar acquisition fails")
    void continuesIndependentStage(CollectionProviderEnum provider) {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      URI source =
          provider == CollectionProviderEnum.FFVB
              ? SOURCE
              : URI.create(
                  "https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902");
      CollectionBackend.Target calendar =
          target(CollectionTargetKindEnum.CALENDAR).toBuilder()
              .provider(provider)
              .url(source)
              .build();
      CollectionBackend.Target table =
          calendar.toBuilder().kind(CollectionTargetKindEnum.STANDINGS).build();
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(calendar), 0, true));
      when(backend.targets(admitted.getCycle().id(), 1))
          .thenReturn(new CollectionBackend.TargetPage(List.of(table), 1, false));
      SportingObservation.Standings standings =
          new SportingObservation.Standings(
              StandingsPublicationStateEnum.PUBLISHED, List.of(), List.of());
      ProviderObservation<SportingObservation.Standings> publication =
          new ProviderObservation<>(standings, NOW.minusSeconds(1));
      switch (provider) {
        case FFVB -> {
          when(ffvb.read(source)).thenReturn(resource);
          when(resource.calendar(calendar)).thenThrow(new FfvbAcquisitionException("Wrong season"));
          when(resource.standings(table)).thenReturn(publication);
        }
        case LNV -> {
          LnvAcquisition.Resource lnvResource = mock(LnvAcquisition.Resource.class);
          when(lnv.read(source)).thenReturn(lnvResource);
          when(lnvResource.calendar(calendar))
              .thenThrow(new LnvAcquisitionException("Wrong season"));
          when(lnvResource.standings(table)).thenReturn(publication);
        }
      }
      when(sporting.standings(eq(POOL), any(), eq(standings)))
          .thenReturn(
              new SportingObservation.Outcome(
                  "TST", ObservationOutcomeEnum.ACCEPTED, POOL, null, null, null));

      // When
      passage.execute(admitted);

      // Then
      ArgumentCaptor<CollectionBackend.Result> results =
          ArgumentCaptor.forClass(CollectionBackend.Result.class);
      verify(backend, times(3)).record(eq(admitted.getCycle().id()), results.capture());
      assertThat(results.getAllValues())
          .extracting(CollectionBackend.Result::outcome)
          .containsExactly(
              CollectionOutcomeEnum.FAILED,
              CollectionOutcomeEnum.SUCCESS,
              CollectionOutcomeEnum.SUCCESS);
      assertThat(results.getAllValues())
          .extracting(CollectionBackend.Result::readOrdinal)
          .containsExactly(1L, 1L, 1L);
      assertThat(results.getAllValues().getFirst().reason()).isEqualTo("Wrong season");
      assertThat(results.getAllValues().get(1).observedAt()).isEqualTo(NOW.minusSeconds(1));
      switch (provider) {
        case FFVB -> verify(ffvb).read(source);
        case LNV -> verify(lnv).read(source);
      }
      verify(sporting, never()).calendar(any(), any(), any());
      verify(sporting).standings(eq(POOL), any(), eq(standings));
    }

    @Test
    @DisplayName(
        "Reports an uncertain sporting write without replaying it or claiming measured counts")
    void preservesUncertainIntegration() {
      // Given
      when(ffvb.read(SOURCE)).thenReturn(resource);
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      CollectionBackend.Target target = target(CollectionTargetKindEnum.CALENDAR);
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(
              new CollectionBackend.TargetPage(
                  List.of(target), 0, false, List.of(target(CollectionTargetKindEnum.STANDINGS))));
      SportingObservation.Calendar calendar =
          new SportingObservation.Calendar(true, List.of(), List.of(), List.of());
      when(resource.calendar(target)).thenReturn(new ProviderObservation<>(calendar, NOW));
      when(sporting.calendar(eq(POOL), any(), eq(calendar))).thenThrow(uncertain());

      // When
      passage.execute(admitted);

      // Then
      verify(sporting).calendar(eq(POOL), any(), eq(calendar));
      verify(resource, never()).standings(any());
      ArgumentCaptor<CollectionBackend.Result> results =
          ArgumentCaptor.forClass(CollectionBackend.Result.class);
      verify(backend, times(2)).record(eq(admitted.getCycle().id()), results.capture());
      CollectionBackend.Result integration = results.getAllValues().getLast();
      assertThat(integration.phase()).isEqualTo(CollectionPhaseEnum.INTEGRATION);
      assertThat(integration.outcome()).isEqualTo(CollectionOutcomeEnum.UNCONFIRMED);
      assertThat(integration.obtainedCount()).isNull();
      assertThat(integration.rejectedCount()).isNull();
      verify(backend).complete(admitted.getCycle().id(), NOW);
    }

    @Test
    @DisplayName("Times the full acknowledged passage with a partial integration result")
    void timesAcknowledgedPartialIntegration() {
      // Given
      when(ffvb.read(SOURCE)).thenReturn(resource);
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      CollectionBackend.Target target = target(CollectionTargetKindEnum.CALENDAR);
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenAnswer(
              call -> {
                meterClock.addSeconds(2);
                return new CollectionBackend.TargetPage(List.of(target), 0, false);
              });
      SportingObservation.Team home = new SportingObservation.Team("Home", null, "000001", null);
      SportingObservation.Team away = new SportingObservation.Team("Away", null, "000002", null);
      SportingObservation.Facts facts = SportingObservation.Facts.builder().build();
      List<SportingObservation.Match> matches =
          List.of(
              new SportingObservation.Match("accepted", home, away, facts, null),
              new SportingObservation.Match("rejected", home, away, facts, null));
      List<SportingObservation.Outcome> outcomes =
          List.of(
              new SportingObservation.Outcome(
                  "accepted", ObservationOutcomeEnum.ACCEPTED, null, null, null, null),
              new SportingObservation.Outcome(
                  "rejected", ObservationOutcomeEnum.REJECTED, null, null, null, null));
      when(resource.calendar(target))
          .thenReturn(
              new ProviderObservation<>(
                  new SportingObservation.Calendar(true, matches, List.of(), List.of()), NOW));
      when(sporting.calendar(eq(POOL), any(), any()))
          .thenAnswer(
              call -> {
                meterClock.addSeconds(3);
                return new SportingObservation.CalendarOutcome(outcomes, 1, 0, 0, 1, false);
              });
      doAnswer(
              call -> {
                meterClock.addSeconds(5);
                return null;
              })
          .when(backend)
          .complete(admitted.getCycle().id(), NOW);

      // When
      passage.execute(admitted);

      // Then
      ArgumentCaptor<CollectionBackend.Result> results =
          ArgumentCaptor.forClass(CollectionBackend.Result.class);
      verify(backend, times(2)).record(eq(admitted.getCycle().id()), results.capture());
      assertThat(results.getAllValues().getLast().outcome())
          .isEqualTo(CollectionOutcomeEnum.PARTIAL);
      assertThat(results.getAllValues().getLast().obtainedCount()).isEqualTo(1);
      assertThat(results.getAllValues().getLast().rejectedCount()).isEqualTo(1);
      Timer duration =
          meters
              .get("collection.passage.duration")
              .tags("mode", "periodic", "outcome", "completed")
              .timer();
      assertThat(duration.count()).isEqualTo(1);
      assertThat(duration.totalTime(TimeUnit.SECONDS)).isEqualTo(10);
    }

    @Test
    @DisplayName("Stops a superseded incarnation before another stage or sporting write")
    void stopsAfterContextRefusal() {
      // Given
      when(ffvb.read(SOURCE)).thenReturn(resource);
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      CollectionBackend.Target calendar = target(CollectionTargetKindEnum.CALENDAR);
      CollectionBackend.Target standings = target(CollectionTargetKindEnum.STANDINGS);
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(calendar, standings), 0, false));
      when(resource.calendar(calendar))
          .thenReturn(
              new ProviderObservation<>(
                  new SportingObservation.Calendar(true, List.of(), List.of(), List.of()), NOW));
      doThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.CONFLICT, null))
          .when(backend)
          .record(eq(admitted.getCycle().id()), any());
      when(backend.current())
          .thenReturn(
              new CollectionBackend.Runtime(
                  2, UUID.fromString("00000000-0000-4000-8000-000000000199")));

      // When
      passage.execute(admitted);

      // Then
      verifyNoInteractions(sporting);
      verify(resource, never()).standings(any());
      verify(backend, never()).complete(any(), any());
      assertThatThrownBy(admitted::nextReadOrdinal).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("An interrupted worker preserves a target refusal without another runtime read")
    void stopsBeforeConflictInspection() throws Exception {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenAnswer(
              call -> {
                Thread.currentThread().interrupt();
                throw new CollectionBackendFailure(CollectionBackendFailure.Kind.CONFLICT, null);
              });

      // When
      try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
        executor.submit(() -> passage.execute(admitted)).get(5, TimeUnit.SECONDS);
      }

      // Then
      verify(backend).current(); // Startup only.
      assertThat(lifecycle.isActive()).isTrue();
      verifyNoInteractions(sporting, ffvb, lnv, clubs, geocoder, discovery);
      verify(backend, never()).complete(any(), any());
    }

    @Test
    @DisplayName("A failed runtime inspection preserves the admitted passage refusal")
    void preservesRefusalWhenRuntimeReadFails() {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.CONFLICT, null));
      when(backend.current()).thenThrow(uncertain());

      // When
      passage.execute(admitted);

      // Then
      assertThat(lifecycle.isActive()).isTrue();
      verifyNoInteractions(sporting, ffvb, lnv, clubs, geocoder, discovery);
      verify(backend, never()).complete(any(), any());
      verify(backend, times(2)).current();
      assertThat(
              meters.get("collection.passage.duration").tag("outcome", "refused").timer().count())
          .isEqualTo(1);
    }

    @Test
    @DisplayName("An unexpected acquisition failure has no factual reason")
    void excludesUnsafeFailureMessage(CapturedOutput output) {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      CollectionBackend.Target target = target(CollectionTargetKindEnum.CALENDAR);
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));
      when(ffvb.read(SOURCE)).thenThrow(new IllegalStateException("PRIVATE_PROVIDER_PAYLOAD"));

      // When
      passage.execute(admitted);

      // Then
      ArgumentCaptor<CollectionBackend.Result> result =
          ArgumentCaptor.forClass(CollectionBackend.Result.class);
      verify(backend).record(eq(admitted.getCycle().id()), result.capture());
      assertThat(result.getValue().reason()).isNull();
      assertThat(result.getValue().outcome()).isEqualTo(CollectionOutcomeEnum.FAILED);
      assertThat(output).doesNotContain("PRIVATE_PROVIDER_PAYLOAD");
      verifyNoInteractions(sporting);
    }

    @Test
    @DisplayName("Stops before another shared-resource stage when the lifecycle becomes inactive")
    void stopsBetweenSharedStages() {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      CollectionBackend.Target calendar = target(CollectionTargetKindEnum.CALENDAR);
      CollectionBackend.Target standings = target(CollectionTargetKindEnum.STANDINGS);
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(calendar, standings), 0, false));
      when(ffvb.read(SOURCE)).thenReturn(resource);
      when(resource.calendar(calendar))
          .thenReturn(
              new ProviderObservation<>(
                  new SportingObservation.Calendar(true, List.of(), List.of(), List.of()), NOW));
      when(sporting.calendar(eq(POOL), any(), any()))
          .thenAnswer(
              call -> {
                lifecycle.stop();
                return new SportingObservation.CalendarOutcome(List.of(), 0, 0, 0, 0, true);
              });

      // When / Then
      assertThatThrownBy(() -> passage.execute(admitted)).isInstanceOf(IllegalStateException.class);
      verify(resource, never()).standings(any());
      verify(backend, times(1)).record(eq(admitted.getCycle().id()), any());
      verify(backend, never()).complete(any(), any());
      assertThat(meters.get("collection.passage.duration").tag("outcome", "failed").timer().count())
          .isEqualTo(1);
    }

    @Test
    @DisplayName("An unconfirmed closure records a duration and preserves the transport failure")
    void timesUnconfirmedClosure() {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(), 0, false));
      CollectionBackendFailure failure = uncertain();
      doThrow(failure).when(backend).complete(admitted.getCycle().id(), NOW);

      // When / Then
      assertThatThrownBy(() -> passage.execute(admitted)).isSameAs(failure);
      assertThat(
              meters
                  .get("collection.passage.duration")
                  .tag("outcome", "unconfirmed")
                  .timer()
                  .count())
          .isEqualTo(1);
      assertThat(meters.find("collection.passage.duration").tag("outcome", "completed").timer())
          .isNull();
    }

    @Test
    @DisplayName("An empty target selection creates no observation or recovery evidence")
    void leavesEmptySelectionUnobserved() {
      // Given
      CollectorLifecycle.AdmittedCycle admitted = admitPeriodicControl();
      when(backend.targets(admitted.getCycle().id(), 0))
          .thenReturn(new CollectionBackend.TargetPage(List.of(), 0, false));

      // When
      passage.execute(admitted);

      // Then
      verifyNoInteractions(ffvb, sporting);
      verify(backend, never()).record(any(), any());
      verify(backend).complete(admitted.getCycle().id(), NOW);
    }
  }

  private SportingObservation.Facts finalScore(int home, int away) {
    return SportingObservation.Facts.builder()
        .result(
            JsonNullable.of(
                new SportingObservation.Result(ResultStateEnum.FINAL, home, away, null)))
        .build();
  }

  /**
   * Supplies a synthetic selected pool for one stage.
   *
   * @param kind independently selected stage
   * @return synthetic admitted pool context
   */
  private CollectionBackend.Target target(CollectionTargetKindEnum kind) {
    return CollectionBackend.Target.builder()
        .url(SOURCE)
        .scopeId(POOL)
        .poolId(POOL)
        .provider(CollectionProviderEnum.FFVB)
        .kind(kind)
        .build();
  }

  /**
   * Models response loss without a network side effect.
   *
   * @return a response-loss classification without a real network side effect
   */
  private CollectionBackendFailure uncertain() {
    return new CollectionBackendFailure(
        CollectionBackendFailure.Kind.UNCONFIRMED, new IOException("Synthetic response loss"));
  }
}
