package com.blockout.collector.config;

import static com.blockout.collector.acquisition.application.CollectionCycleFixture.poll;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.AcquisitionScheduler;
import com.blockout.collector.acquisition.application.CollectPassage;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.ControlWork;
import com.blockout.collector.acquisition.application.CollectionBackend.Work;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.CollectionStageMapperImpl;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.CompetitionSourceFixture;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources;
import com.blockout.collector.acquisition.application.ProviderPages;
import com.blockout.collector.acquisition.application.QualifySource;
import com.blockout.collector.acquisition.application.SportingBackend;
import com.blockout.collector.acquisition.ffvb.FfvbAcquisition;
import com.blockout.collector.acquisition.ffvb.FfvbPassageActivity;
import com.blockout.collector.acquisition.lnv.LnvAcquisition;
import com.blockout.collector.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.TaskScheduler;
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
  @DisplayName("Successful competition polls report backend demand even with no local providers")
  void reportsActiveControls(CapturedOutput output) throws IOException {
    // Given
    TaskScheduler timer = mock(TaskScheduler.class);
    when(timer.getClock()).thenReturn(Clock.systemUTC());
    CollectorLifecycle lifecycle = mock(CollectorLifecycle.class);
    when(lifecycle.isActive()).thenReturn(true);
    CollectionSeasonStateEnum active = CollectionSeasonStateEnum.ACTIVE;
    ControlWork busy = control(CollectionFamilyEnum.FFVB, active, true, null, UUID.randomUUID());
    ControlWork manual = control(CollectionFamilyEnum.FFVB, active, true, UUID.randomUUID(), null);
    ControlWork paused = control(CollectionFamilyEnum.LNV, active, false, null, null);
    ControlWork preparing =
        control(CollectionFamilyEnum.LNV, CollectionSeasonStateEnum.PREPARING, true, null, null);
    ControlWork enabled = control(CollectionFamilyEnum.LNV, active, true, null, null);
    when(lifecycle.work())
        .thenReturn(
            new Work(List.of(), List.of()),
            new Work(List.of(busy, manual, paused, preparing), List.of()),
            new Work(List.of(enabled), List.of()))
        .thenThrow(new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null));
    CollectionBackend backend = mock(CollectionBackend.class);
    new AcquisitionScheduler(
            timer,
            mock(TaskExecutor.class),
            lifecycle,
            new DiscoverSeasonSources(Map.of(), backend, lifecycle, Clock.systemUTC()),
            mock(CollectPassage.class),
            mock(QualifySource.class))
        .start();
    Runnable competition = poll(timer, "0 */5 * * * *");

    // When
    poll(timer, "0 * * * * *").run();
    competition.run();
    competition.run();
    competition.run();

    // Then
    verify(lifecycle, times(4)).work();
    verifyNoInteractions(backend);
    List<String> lines = output.getOut().lines().toList();
    assertThat(Files.readAllLines(logFile)).isEqualTo(lines);
    JsonMapper json = JsonMapper.builder().build();
    assertThat(lines.stream().map(json::readTree))
        .filteredOn(event -> event.path("outcome").asText().equals("observed"))
        .allSatisfy(
            event -> {
              assertThat(event.path("operation").asText()).isEqualTo("collection_schedule");
              assertThat(event.propertyNames())
                  .doesNotContain("scope", "cycleId", "collection_control", "collection_season");
            })
        .extracting(
            event -> event.path("provider").asText(),
            event -> event.path("affected_count").asInt(-1))
        .containsExactlyInAnyOrder(
            tuple("ffvb", 2), tuple("lnv", 0), tuple("ffvb", 0), tuple("lnv", 1));
  }

  private ControlWork control(
      CollectionFamilyEnum family,
      CollectionSeasonStateEnum state,
      boolean enabled,
      UUID manual,
      UUID running) {
    UUID id = UUID.randomUUID();
    UUID season = UUID.randomUUID();
    CollectionModeEnum mode = manual == null ? null : CollectionModeEnum.MANUAL;
    return new ControlWork(id, family, season, 0, enabled, state, manual, mode, running, null);
  }

  @ParameterizedTest(name = "{0} evidence write")
  @CsvSource({"REJECTED, rejected", "UNCONFIRMED, unconfirmed"})
  @DisplayName("Reports the evidence write failure once with the original safe acquisition reason")
  void reportsEvidenceWriteFailure(
      CollectionBackendFailure.Kind kind, String outcome, CapturedOutput output)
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
    URI source = URI.create("https://provider.example.invalid/vbspo_calendrier.php?calend=COMPLET");
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .url(source)
            .scopeId(scope)
            .poolId(scope)
            .provider(CollectionProviderEnum.FFVB)
            .kind(CollectionTargetKindEnum.CALENDAR)
            .build();
    when(backend.targets(admitted.getCycle().id(), 0))
        .thenReturn(new CollectionBackend.TargetPage(List.of(target), 0, false));
    FfvbAcquisition ffvb = mock(FfvbAcquisition.class);
    when(ffvb.read(source)).thenThrow(new IllegalStateException("private-provider-body"));
    CollectionBackendFailure resultFailure =
        new CollectionBackendFailure(kind, new IllegalStateException("harmless-secret"));
    doThrow(resultFailure).when(backend).record(eq(admitted.getCycle().id()), any());

    CollectPassage passage =
        new CollectPassage(
            backend,
            mock(SportingBackend.class),
            CompetitionSourceFixture.sources(
                mock(ProviderPages.class),
                ffvb,
                mock(LnvAcquisition.class),
                lifecycle,
                Clock.fixed(now, ZoneOffset.UTC),
                new FfvbPassageActivity()),
            mock(com.blockout.collector.acquisition.application.ClubSheets.class),
            mock(com.blockout.collector.acquisition.application.ClubGeocoder.class),
            lifecycle,
            Clock.fixed(now, ZoneOffset.UTC),
            new CollectionStageMapperImpl(),
            new SimpleMeterRegistry(),
            Tracer.NOOP);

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
    assertThat(event.path("stage").asText()).isEqualTo("calendar");
    assertThat(event.path("phase").asText()).isEqualTo("acquisition");
    assertThat(event.path("outcome").asText()).isEqualTo(outcome);
    assertThat(event.path("reason").asText()).isEqualTo("IllegalStateException");
    assertThat(event.propertyNames())
        .doesNotContain(
            "collection_read_ordinal", "collection_observed_at", "affected_count", "partial_count");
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
    assertThat(event.path("error").propertyNames()).containsExactly("type");
    assertThat(event.propertyNames())
        .doesNotContain("account_cleanup", "message", "authorization", "payload", "email");
  }

  /** Both native destinations must receive exactly one copy of the same filtered event. */
  private JsonNode singleEvent(CapturedOutput output) throws IOException {
    String line = output.getOut().strip();
    assertThat(Files.readAllLines(logFile)).containsExactly(line);
    JsonNode event = JsonMapper.builder().build().readTree(line);
    assertThat(event.path("service").path("name").asText()).isEqualTo("blockout-collector");
    assertThat(event.path("log").path("level").asText()).isEqualTo("ERROR");
    return event;
  }

  /** Supplies only a configuration source; no source adapter or generated client is initialized. */
  @Configuration(proxyBeanMethods = false)
  static class LoggingConfiguration {}
}
