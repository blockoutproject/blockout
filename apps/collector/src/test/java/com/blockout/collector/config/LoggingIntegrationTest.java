package com.blockout.collector.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.AcquisitionScheduler;
import com.blockout.collector.acquisition.application.CollectPassage;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.CollectionStageMapperImpl;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources;
import com.blockout.collector.acquisition.application.FfvbAcquisition;
import com.blockout.collector.acquisition.application.FfvbPassageActivity;
import com.blockout.collector.acquisition.application.LnvAcquisition;
import com.blockout.collector.acquisition.application.QualifySource;
import com.blockout.collector.acquisition.application.SportingBackend;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendClient;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendMapperImpl;
import com.blockout.collector.acquisition.lnv.LnvAcquisitionException;
import com.blockout.collector.generated.ingestion.api.CollectionApi;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.generated.ingestion.model.CollectionCycleInternalResponse;
import com.blockout.collector.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.CollectionWorkInternalResponse;
import com.blockout.collector.generated.ingestion.model.CollectorRuntimeInternalResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Qualifies native collector diagnostics from controlled failures without network calls. */
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Collector telemetry context and privacy")
class LoggingIntegrationTest {
  private static final Logger LOG = LoggerFactory.getLogger(LoggingIntegrationTest.class);
  @AutoClose private ConfigurableApplicationContext context;
  private Path logFile;

  @BeforeEach
  void startLogging(@TempDir Path directory) {
    logFile = directory.resolve("application.log");
    // A cached Spring context can leave Boot logging initialized in this test JVM.
    LoggingSystem.get(getClass().getClassLoader()).cleanUp();
    context =
        TestPropertyValues.of("LOG_FILE=")
            .applyToSystemProperties(
                () ->
                    SpringApplication.run(
                        LoggingConfiguration.class,
                        "--spring.main.banner-mode=off",
                        "--spring.main.log-startup-info=false",
                        "--spring.main.keep-alive=false",
                        "--logging.file.name=" + logFile));
  }

  @Test
  @DisplayName("Reports an unexpected scheduler failure once with its safe exception type")
  void reportsSchedulerFailure(CapturedOutput output) throws IOException {
    // Given
    CollectorLifecycle lifecycle = mock(CollectorLifecycle.class);
    when(lifecycle.isActive()).thenReturn(true);
    when(lifecycle.work()).thenThrow(new IllegalStateException("private-provider-body"));
    Runnable tick = minuteTick(lifecycle);

    // When
    tick.run();

    // Then
    assertThat(output.getAll()).doesNotContain("private-provider-body");
    JsonNode event = singleEvent(output);
    assertThat(event.path("operation").asText()).isEqualTo("collection_schedule");
    assertThat(event.path("outcome").asText()).isEqualTo("failed");
    assertThat(event.path("error").path("type").asText())
        .isEqualTo(IllegalStateException.class.getName());
  }

  @Test
  @DisplayName("An uncertain interruption identifies the exchange and its original cycle once")
  void reportsUnconfirmedInterruption(CapturedOutput output) throws IOException {
    // Given
    UUID cycle = UUID.fromString("00000000-0000-4000-8000-000000000156");
    CollectorOperationsApi api = mock(CollectorOperationsApi.class);
    CollectionBackend backend =
        new CollectionBackendClient(
            api, mock(CollectionApi.class), new CollectionBackendMapperImpl());
    CollectorLifecycle lifecycle = new CollectorLifecycle(backend);
    UUID incarnation = lifecycle.getIncarnationId();
    when(api.getCollectorRuntime()).thenReturn(new CollectorRuntimeInternalResponse().revision(0L));
    when(api.registerCollectorRuntime(any()))
        .thenReturn(new CollectorRuntimeInternalResponse().revision(1L).incarnationId(incarnation));
    lifecycle.start();
    when(api.getCollectionWork(incarnation))
        .thenReturn(
            new CollectionWorkInternalResponse()
                .controls(List.of())
                .validations(List.of())
                .runningValidationCycleIds(List.of(cycle)));
    when(api.getCollectionCycle(cycle))
        .thenReturn(
            new CollectionCycleInternalResponse()
                .id(cycle)
                .incarnationId(incarnation)
                .state(CollectionCycleStateEnum.RUNNING)
                .startedAt(OffsetDateTime.parse("2026-10-21T07:00:00Z")));
    when(api.interruptCollectionCycle(eq(cycle), any()))
        .thenThrow(new RestClientException("private-provider-body"));
    Runnable tick = minuteTick(lifecycle);

    // When
    tick.run();

    // Then
    verify(api).interruptCollectionCycle(eq(cycle), any());
    assertThat(output.getAll()).doesNotContain("private-provider-body");
    JsonNode event = singleEvent(output);
    assertThat(event.path("operation").asText()).isEqualTo("collection_schedule");
    assertThat(event.path("stage").asText()).isEqualTo("interrupt");
    assertThat(event.path("cycleId").asText()).isEqualTo(cycle.toString());
    assertThat(event.path("outcome").asText()).isEqualTo("UNCONFIRMED");
  }

  /** Captures the real minute poll without running discovery or waiting for the timer. */
  private Runnable minuteTick(CollectorLifecycle lifecycle) {
    TaskScheduler timer = mock(TaskScheduler.class);
    when(timer.getClock())
        .thenReturn(Clock.fixed(Instant.parse("2026-10-21T08:00:00Z"), ZoneOffset.UTC));
    new AcquisitionScheduler(
            timer,
            Runnable::run,
            lifecycle,
            mock(DiscoverSeasonSources.class),
            mock(CollectPassage.class),
            mock(QualifySource.class))
        .start();
    ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
    verify(timer).schedule(tick.capture(), eq(CronTrigger.forLenientExecution("0 * * * * *")));
    return tick.getValue();
  }

  @ParameterizedTest(name = "{0} evidence write for {2}")
  @CsvSource({
    "REJECTED, rejected, FFVB, calendar, IllegalStateException",
    "UNCONFIRMED, unconfirmed, FFVB, calendar, IllegalStateException",
    "UNCONFIRMED, unconfirmed, LNV, details, structure"
  })
  @DisplayName("Reports the evidence write failure once with the original safe acquisition reason")
  void reportsEvidenceWriteFailure(
      CollectionBackendFailure.Kind kind,
      String outcome,
      CollectionProviderEnum provider,
      String stage,
      String reason,
      CapturedOutput output)
      throws IOException {
    // Given
    Instant now = Instant.parse("2026-10-21T08:00:00Z");
    UUID control = UUID.fromString("00000000-0000-4000-8000-000000000153");
    UUID scope = UUID.fromString("00000000-0000-4000-8000-000000000154");
    CollectionBackend backend = mock(CollectionBackend.class);
    CollectorLifecycle lifecycle = new CollectorLifecycle(backend);
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    when(backend.admit(any()))
        .thenAnswer(
            call -> {
              CollectionBackend.StartCycle command = call.getArgument(0);
              return new CollectionBackend.Cycle(
                  command.cycleId(),
                  command.incarnationId(),
                  command.controlId(),
                  null,
                  1,
                  CollectionModeEnum.PERIODIC,
                  CollectionCycleStateEnum.RUNNING,
                  null);
            });
    lifecycle.start();
    CollectorLifecycle.AdmittedCycle admitted = lifecycle.admit(control, null, 0, null);
    FfvbAcquisition ffvb = mock(FfvbAcquisition.class);
    LnvAcquisition lnv = mock(LnvAcquisition.class);
    CollectionBackend.Target target;
    if (provider == CollectionProviderEnum.FFVB) {
      URI source =
          URI.create("https://provider.example.invalid/vbspo_calendrier.php?calend=COMPLET");
      target =
          CollectionBackend.Target.builder()
              .url(source)
              .scopeId(scope)
              .poolId(scope)
              .provider(provider)
              .kind(CollectionTargetKindEnum.CALENDAR)
              .build();
      when(ffvb.read(source)).thenThrow(new IllegalStateException("private-provider-body"));
    } else {
      URI source = URI.create("https://provider.example.invalid/details");
      target =
          CollectionBackend.Target.builder()
              .url(source)
              .scopeId(scope)
              .matchId(scope)
              .provider(provider)
              .kind(CollectionTargetKindEnum.DETAILS)
              .build();
      when(lnv.read(source)).thenThrow(new LnvAcquisitionException("private-provider-body"));
    }
    when(backend.targets(admitted.getCycle().id(), 0))
        .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));
    CollectionBackendFailure resultFailure =
        new CollectionBackendFailure(kind, new IllegalStateException("harmless-secret"));
    doThrow(resultFailure).when(backend).record(eq(admitted.getCycle().id()), any());

    CollectPassage passage =
        new CollectPassage(
            backend,
            mock(SportingBackend.class),
            ffvb,
            lnv,
            mock(com.blockout.collector.acquisition.application.ClubSheets.class),
            mock(com.blockout.collector.acquisition.application.ClubGeocoder.class),
            mock(DiscoverSeasonSources.class),
            lifecycle,
            Clock.fixed(now, ZoneOffset.UTC),
            new CollectionStageMapperImpl(),
            new SimpleMeterRegistry(),
            Tracer.NOOP,
            new FfvbPassageActivity());

    // When
    passage.execute(admitted);

    // Then
    verify(backend).record(eq(admitted.getCycle().id()), any());
    verify(backend).complete(admitted.getCycle().id(), now);
    assertThat(output.getAll()).doesNotContain("private-provider-body", "harmless-secret");
    JsonNode event = singleEvent(output);
    assertThat(event.path("operation").asText()).isEqualTo("collection_result");
    assertThat(event.path("cycleId").asText()).isEqualTo(admitted.getCycle().id().toString());
    assertThat(event.path("collection_control").asText()).isEqualTo(control.toString());
    assertThat(event.path("scope").asText()).isEqualTo(scope.toString());
    assertThat(event.path("stage").asText()).isEqualTo(stage);
    assertThat(event.path("phase").asText()).isEqualTo("acquisition");
    assertThat(event.path("collection_read_ordinal").asLong()).isEqualTo(1);
    assertThat(event.path("collection_observed_at").asText()).isEqualTo(now.toString());
    assertThat(event.path("outcome").asText()).isEqualTo(outcome);
    assertThat(event.path("reason").asText()).isEqualTo(reason);
    if (provider == CollectionProviderEnum.LNV) {
      assertThat(event.path("affected_count").asLong(-1)).isZero();
      assertThat(event.path("partial_count").asLong()).isEqualTo(1);
    }
  }

  @Test
  @DisplayName(
      "Preserves scheduling attribution without credentials, payloads or personal references")
  void excludesSensitiveContext(CapturedOutput output) throws IOException {
    // Given
    IllegalStateException failure =
        new IllegalStateException("harmless-secret", new RuntimeException("private-provider-body"));
    try (MDC.MDCCloseable ignored = MDC.putCloseable("email", "private@example.invalid")) {
      // When
      LOG.atError()
          .addKeyValue("operation", "collection_schedule")
          .addKeyValue("collection_season", "00000000-0000-4000-8000-000000000183")
          .addKeyValue("collection_tick", "competition")
          .addKeyValue("collection_slot", 6)
          .addKeyValue("collection_deferred_count", 2)
          .addKeyValue("outcome", "saturated")
          .addKeyValue("provider", "ffvb")
          .addKeyValue("authorization", "Bearer harmless-secret")
          .addKeyValue("payload", "private-provider-body")
          .addKeyValue("account_cleanup.original_account_id", "unapproved-personal-reference")
          .setCause(failure)
          .log("https://example.invalid/private?token=harmless-secret");
    }

    // Then
    assertThat(output.getAll())
        .doesNotContain(
            "harmless-secret",
            "private-provider-body",
            "private@example.invalid",
            "unapproved-personal-reference",
            "example.invalid/private");
    JsonNode event = singleEvent(output);
    assertThat(event.path("service").path("name").asText()).isEqualTo("blockout-collector");
    assertThat(event.path("operation").asText()).isEqualTo("collection_schedule");
    assertThat(event.path("collection_season").asText())
        .isEqualTo("00000000-0000-4000-8000-000000000183");
    assertThat(event.path("collection_tick").asText()).isEqualTo("competition");
    assertThat(event.path("collection_slot").asInt()).isEqualTo(6);
    assertThat(event.path("collection_deferred_count").asInt()).isEqualTo(2);
    assertThat(event.path("outcome").asText()).isEqualTo("saturated");
    assertThat(event.path("provider").asText()).isEqualTo("ffvb");
    assertThat(event.path("error").path("type").asText())
        .isEqualTo(IllegalStateException.class.getName());
    assertThat(event.has("account_cleanup")).isFalse();
  }

  /** Both native destinations must receive exactly one copy of the same filtered event. */
  private JsonNode singleEvent(CapturedOutput output) throws IOException {
    String event = output.getOut().strip();
    assertThat(Files.readAllLines(logFile)).containsExactly(event);
    return JsonMapper.builder().build().readTree(event);
  }

  /** Supplies only a configuration source; no source adapter or generated client is initialized. */
  @Configuration(proxyBeanMethods = false)
  static class LoggingConfiguration {}
}
