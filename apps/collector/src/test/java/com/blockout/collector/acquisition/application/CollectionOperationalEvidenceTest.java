package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.CollectionCycleFixture.runningControl;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.lnv.LnvAcquisition;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.GeocodingOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.StandingsPublicationStateEnum;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.apache.hc.client5.http.HttpResponseException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Real lifecycle-issued capability with controlled provider/HTTP owners; no live provider access.
 */
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Collection passage operational categories")
class CollectionOperationalEvidenceTest {
  private static final Instant NOW = Instant.parse("2026-10-25T00:00:00Z");
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000202");
  private static final UUID CLUB = UUID.fromString("00000000-0000-4000-8000-000000000203");
  private final CollectionBackend backend = mock(CollectionBackend.class);
  private final SportingBackend sporting = mock(SportingBackend.class);
  private final ClubGeocoder geocoder = mock(ClubGeocoder.class);
  private final LnvAcquisition reader = mock(LnvAcquisition.class);
  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final CollectorLifecycle lifecycle = new CollectorLifecycle(backend);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final CollectPassage passage =
      new CollectPassage(
          backend,
          sporting,
          CompetitionSourceFixture.sources(mock(ProviderPages.class), reader, lifecycle, clock),
          geocoder,
          lifecycle,
          clock,
          new CollectionStageMapperImpl(),
          meters,
          Tracer.NOOP);

  private CollectorLifecycle.AdmittedCycle cycle;

  @BeforeEach
  void admitPeriodicControl() {
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    lifecycle.start();
    when(backend.admit(any())).thenAnswer(call -> runningControl(call.getArgument(0)));
    cycle = lifecycle.admit(CONTROL, null, 0, null);
  }

  @ParameterizedTest
  @MethodSource("acquisitionFailures")
  @DisplayName("Reports structural and technical seasonless failures with fixed categories")
  void categorizesAcquisitionFailure(
      RuntimeException failure, String category, String reason, CapturedOutput output) {
    // Given
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .scopeId(CLUB)
            .clubId(CLUB)
            .kind(CollectionTargetKindEnum.GEOCODING)
            .municipality("Synthetic municipality")
            .localityRevision("9")
            .build();
    when(backend.targets(cycle.getCycle().id(), 0))
        .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));
    when(geocoder.read(null, "Synthetic municipality", null, "9")).thenThrow(failure);

    // When
    passage.execute(cycle);

    // Then
    ArgumentCaptor<CollectionBackend.Result> result =
        ArgumentCaptor.forClass(CollectionBackend.Result.class);
    verify(backend).record(eq(cycle.getCycle().id()), result.capture());
    assertThat(result.getValue().reasonType())
        .isEqualTo(URI.create("urn:blockout:acquisition:" + category));
    assertThat(result.getValue().outcome()).isEqualTo(CollectionOutcomeEnum.FAILED);
    assertThat(result.getValue().reason()).isEqualTo(reason);
    assertThat(result.getValue().scopeId()).isEqualTo(CLUB);

    verifyNoInteractions(sporting);
    verify(geocoder).read(null, "Synthetic municipality", null, "9");
    assertThat(output.getAll()).doesNotContain("private-provider-body");
  }

  @ParameterizedTest
  @EnumSource(
      value = GeocodingOutcomeEnum.class,
      names = {"EMPTY", "AMBIGUOUS"})
  @DisplayName("Valid unresolved municipality acquisition stays successful when integration fails")
  void separatesNormalAcquisition(GeocodingOutcomeEnum outcome) {
    // Given
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .scopeId(CLUB)
            .clubId(CLUB)
            .kind(CollectionTargetKindEnum.GEOCODING)
            .municipality("Synthetic municipality")
            .localityRevision("9")
            .build();
    SportingObservation.Locality point = new SportingObservation.Locality("9", outcome, null, null);
    when(backend.targets(cycle.getCycle().id(), 0))
        .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));
    when(geocoder.read(null, "Synthetic municipality", null, "9")).thenReturn(point);
    when(sporting.locality(eq(CLUB), any(), eq(point)))
        .thenReturn(
            new SportingObservation.Outcome(
                null, ObservationOutcomeEnum.REJECTED, CLUB, null, null, null));

    // When
    passage.execute(cycle);

    // Then
    ArgumentCaptor<CollectionBackend.Result> results =
        ArgumentCaptor.forClass(CollectionBackend.Result.class);
    verify(backend, times(2)).record(eq(cycle.getCycle().id()), results.capture());
    assertThat(results.getAllValues().getFirst().phase())
        .isEqualTo(CollectionPhaseEnum.ACQUISITION);
    assertThat(results.getAllValues().getFirst().outcome())
        .isEqualTo(CollectionOutcomeEnum.SUCCESS);
    assertThat(results.getAllValues().getLast().phase()).isEqualTo(CollectionPhaseEnum.INTEGRATION);
    assertThat(results.getAllValues().getLast().outcome()).isEqualTo(CollectionOutcomeEnum.FAILED);
    verify(sporting).locality(eq(CLUB), any(), eq(point));
  }

  @ParameterizedTest
  @EnumSource(ObservationOutcomeEnum.class)
  @DisplayName("Only a confirmed table handoff measures receipt to F02 acknowledgement")
  void measuresAcceptedTable(ObservationOutcomeEnum outcome) {
    // Given
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .scopeId(CLUB)
            .poolId(CLUB)
            .provider(CollectionProviderEnum.FFVB)
            .kind(CollectionTargetKindEnum.STANDINGS)
            .build();
    SportingObservation.Standings table =
        new SportingObservation.Standings(
            StandingsPublicationStateEnum.PUBLISHED, List.of(), List.of());
    when(sporting.standings(eq(CLUB), any(), eq(table)))
        .thenReturn(
            new SportingObservation.Outcome("group", outcome, CLUB, null, null, null, null, false));

    // When
    passage
        .observations(cycle)
        .collectStandings(
            target, 1, ignored -> new ProviderObservation<>(table, NOW.minusSeconds(7)));

    // Then
    Timer timer =
        meters
            .find("collection.integration.delay")
            .tags("provider", "ffvb", "role", "standings")
            .timer();
    if (outcome == ObservationOutcomeEnum.ACCEPTED || outcome == ObservationOutcomeEnum.UNCHANGED) {
      assertThat(timer).isNotNull();
      assertThat(timer.count()).isOne();
      assertThat(timer.totalTime(TimeUnit.SECONDS)).isEqualTo(7);
    } else {
      assertThat(timer).isNull();
    }
  }

  @Test
  @DisplayName("A lost acquisition acknowledgement cannot establish a shared publication")
  void requiresConfirmedAcquisition() {
    // Given
    PassageObservations observations = passage.observations(cycle);
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .scopeId(CLUB)
            .poolId(CLUB)
            .kind(CollectionTargetKindEnum.CALENDAR)
            .provider(CollectionProviderEnum.FFVB)
            .build();
    SportingObservation.Calendar complete =
        new SportingObservation.Calendar(true, List.of(), List.of(), List.of());
    doThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null))
        .doNothing()
        .when(backend)
        .record(any(), any());
    when(sporting.calendar(eq(CLUB), any(), eq(complete)))
        .thenReturn(new SportingObservation.CalendarOutcome(List.of(), 0, 0, 0, 0, true));
    CollectionBackend.Publication proof =
        new CollectionBackend.Publication(
            CLUB,
            URI.create("https://example.test/a"),
            URI.create("https://example.test/b"),
            true,
            null);

    // When
    observations.submitCalendar(target, 1, complete, NOW, () -> {}, null, proof);

    // Then
    ArgumentCaptor<CollectionBackend.Result> evidence = ArgumentCaptor.captor();
    verify(backend, times(2)).record(any(), evidence.capture());
    assertThat(evidence.getValue().phase()).isEqualTo(CollectionPhaseEnum.INTEGRATION);
    assertThat(evidence.getValue().sharedPublications()).isNull();
    verify(sporting).calendar(eq(CLUB), any(), eq(complete));
  }

  @Test
  @DisplayName("A failed export reports the transport cause and preserves the HTML handoff")
  void separatesSupplementFailure(CapturedOutput output) {
    // Given
    PassageObservations observations = passage.observations(cycle);
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .scopeId(CLUB)
            .poolId(CLUB)
            .kind(CollectionTargetKindEnum.CALENDAR)
            .provider(CollectionProviderEnum.FFVB)
            .build();
    SportingObservation.Calendar partial =
        new SportingObservation.Calendar(
            false,
            List.of(),
            List.of(),
            List.of(
                new SportingObservation.Failure(
                    "M1", URI.create("urn:blockout:acquisition:missing-match"))));
    when(sporting.calendar(eq(CLUB), any(), eq(partial)))
        .thenReturn(new SportingObservation.CalendarOutcome(List.of(), 0, 0, 0, 0, false));
    RuntimeException refused =
        new UncheckedIOException(new HttpResponseException(429, "private-provider-body"));

    // When
    observations.submitCalendar(target, 1, partial, NOW, () -> {}, refused, null);

    // Then
    ArgumentCaptor<CollectionBackend.Result> evidence = ArgumentCaptor.captor();
    verify(backend, times(2)).record(eq(cycle.getCycle().id()), evidence.capture());
    CollectionBackend.Result acquisition = evidence.getAllValues().getFirst();
    assertThat(acquisition.outcome()).isEqualTo(CollectionOutcomeEnum.PARTIAL);
    assertThat(acquisition.reasonType())
        .isEqualTo(URI.create("urn:blockout:acquisition:technical"));
    assertThat(acquisition.reason()).isEqualTo("Provider HTTP 429");
    assertThat(acquisition.rejectedCount()).isOne();
    assertThat(evidence.getValue().phase()).isEqualTo(CollectionPhaseEnum.INTEGRATION);
    verify(sporting).calendar(eq(CLUB), any(), eq(partial));
    assertThat(meters.find("collection.integration.delay").timer()).isNull();
    assertThat(output.getAll()).doesNotContain("private-provider-body");
  }

  @Test
  @DisplayName("A cancelled read stops the passage without reporting an outage or a success")
  void propagatesCancellation() {
    // Given
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .scopeId(CLUB)
            .clubId(CLUB)
            .kind(CollectionTargetKindEnum.GEOCODING)
            .municipality("Synthetic municipality")
            .localityRevision("9")
            .build();
    when(backend.targets(cycle.getCycle().id(), 0))
        .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));
    CancellationException stopped = new CancellationException();
    when(geocoder.read(null, "Synthetic municipality", null, "9")).thenThrow(stopped);

    // When / Then
    assertThatThrownBy(() -> passage.execute(cycle)).isSameAs(stopped);
    verify(backend, never()).record(any(), any());
    verify(backend, never()).complete(any(), any());
    verifyNoInteractions(sporting);
    assertThat(
            meters.get("collection.passage.duration").tag("outcome", "cancelled").timer().count())
        .isOne();
  }

  @Test
  @DisplayName("A wrapped LNV HTTP failure remains a transport problem")
  void reportsWrappedTransportFailure(CapturedOutput output) {
    // Given
    URI source = URI.create("https://example.invalid/calendar");
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .scopeId(CLUB)
            .poolId(CLUB)
            .provider(CollectionProviderEnum.LNV)
            .kind(CollectionTargetKindEnum.CALENDAR)
            .url(source)
            .build();
    when(backend.targets(cycle.getCycle().id(), 0))
        .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));
    doThrow(new UncheckedIOException(new HttpResponseException(503, "private-provider-body")))
        .when(reader)
        .read(source);

    // When
    passage.execute(cycle);

    // Then
    ArgumentCaptor<CollectionBackend.Result> result =
        ArgumentCaptor.forClass(CollectionBackend.Result.class);
    verify(backend).record(eq(cycle.getCycle().id()), result.capture());
    assertThat(result.getValue().reasonType())
        .isEqualTo(URI.create("urn:blockout:acquisition:technical"));
    assertThat(result.getValue().reason()).isEqualTo("Provider HTTP 503");
    verify(reader).read(source);
    verifyNoInteractions(sporting);
    assertThat(output.getAll()).doesNotContain("private-provider-body");
  }

  /**
   * Supplies actual failure types without depending on raw exception messages for classification.
   *
   * @return independently created exceptions and their fixed expected acquisition category
   */
  private static Stream<Arguments> acquisitionFailures() {
    return Stream.of(
        Arguments.of(new IllegalArgumentException("private-provider-body"), "structure", null),
        Arguments.of(new IllegalStateException("private-provider-body"), "technical", null),
        Arguments.of(
            new ProviderException.PermitUnavailable(
                new IllegalStateException("private-provider-body")),
            "technical",
            "Provider request permit unavailable"),
        Arguments.of(
            new UncheckedIOException(new HttpResponseException(503, "private-provider-body")),
            "technical",
            "Provider HTTP 503"),
        Arguments.of(
            new UncheckedIOException(new SocketTimeoutException("private-provider-body")),
            "technical",
            "Provider read timed out"));
  }
}
