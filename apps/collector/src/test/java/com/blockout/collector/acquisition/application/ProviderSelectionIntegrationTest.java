package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.CollectionCycleFixture.poll;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.blockout.collector.CollectorApplication;
import com.blockout.collector.acquisition.application.CollectionBackend.ControlWork;
import com.blockout.collector.acquisition.application.CollectionBackend.ValidationWork;
import com.blockout.collector.acquisition.ffvb.FfvbPilotProperties;
import com.blockout.collector.acquisition.ffvb.FfvbRequestBudget;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSeasonStateEnum;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.support.SimpleTriggerContext;

@DisplayName("Provider selection at startup and before admission")
class ProviderSelectionIntegrationTest {
  @Test
  @DisplayName("Only a complete pilot with a gateway can start the bounded reader")
  void requiresExplicitPilot() {
    // Given
    ApplicationContextRunner pilot =
        new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(CollectorApplication.class)
            .withPropertyValues(
                "spring.profiles.active=ffvb-pilot",
                "blockout.ffvb-pilot.revision=2",
                "blockout.ffvb-pilot.starts=0",
                "blockout.ffvb-pilot.limit=9",
                "blockout.ffvb-pilot.expires-at=2026-10-24T16:05:00Z",
                "blockout.ffvb-pilot.control-id=" + new UUID(0, 1),
                "blockout.ffvb-pilot.pools.national=" + new UUID(0, 2),
                "blockout.ffvb-pilot.pools.regional=" + new UUID(0, 3),
                "blockout.ffvb-pilot.pools.departmental=" + new UUID(0, 4));
    // When
    pilot.run(
        context ->
            assertThat(context.getStartupFailure())
                .hasRootCauseMessage("FFVB qualification requires a configured gateway"));
    ApplicationContextRunner routed =
        pilot.withPropertyValues("BLOCKOUT_ACQUISITION_FFVB_PROXY=http://gateway.test:8888");
    // Then
    routed.run(
        context ->
            assertThat(context)
                .hasSingleBean(FfvbRequestBudget.class)
                .hasSingleBean(FfvbPilotProperties.class));
    routed
        .withPropertyValues("blockout.ffvb-pilot.limit=0")
        .run(
            context ->
                assertThat(context.getStartupFailure())
                    .hasStackTraceContaining("ffvb-pilot.limit"));
  }

  @ParameterizedTest
  @CsvSource({
    "true,true,true", "true,true,false", "true,false,true", "true,false,false",
    "false,true,true", "false,true,false", "false,false,true", "false,false,false"
  })
  @DisplayName("The ordinary timer admits enabled readers without duplicating provider-owned work")
  void selectsProviders(boolean ffvb, boolean lnv, boolean ign) {
    // Given
    ApplicationContextRunner collector =
        new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(CollectorApplication.class)
            .withPropertyValues(
                "BLOCKOUT_ACQUISITION_FFVB_ENABLED=" + ffvb,
                "BLOCKOUT_ACQUISITION_LNV_ENABLED=" + lnv,
                "BLOCKOUT_ACQUISITION_IGN_ENABLED=" + ign);
    ControlWork calendar = control(CollectionFamilyEnum.FFVB, true, false);
    ControlWork manual = control(CollectionFamilyEnum.LNV, true, true);
    ControlWork clubs = control(CollectionFamilyEnum.CLUB_SHEETS, false, false);
    ControlWork locations = control(CollectionFamilyEnum.GEOCODING, false, false);
    ValidationWork ffvbValidation =
        new ValidationWork(new UUID(0, 5), 1, CollectionProviderEnum.FFVB);
    ValidationWork lnvValidation =
        new ValidationWork(new UUID(0, 6), 2, CollectionProviderEnum.LNV);
    UUID orphan = new UUID(0, 7);
    CollectorLifecycle lifecycle = mock(CollectorLifecycle.class);
    when(lifecycle.isActive()).thenReturn(true);
    when(lifecycle.work())
        .thenReturn(
            new CollectionBackend.Work(
                List.of(calendar, manual, clubs, locations),
                List.of(ffvbValidation, lnvValidation),
                List.of(orphan)));
    TaskScheduler timer = mock(TaskScheduler.class);
    Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
    when(timer.getClock()).thenReturn(clock);

    collector.run(
        context -> {
          // When
          DiscoverSeasonSources discovery = context.getBean(DiscoverSeasonSources.class);
          new AcquisitionScheduler(
                  timer,
                  new SyncTaskExecutor(),
                  lifecycle,
                  discovery,
                  context.getBean(CollectPassage.class),
                  context.getBean(QualifySource.class))
              .start();
          poll(timer, "0 */5 * * * *").run();
          poll(timer, "0 * * * * *").run();

          // Then
          assertThat(context.getBeansOfType(ProviderHttpClient.class))
              .hasSize((ffvb ? 1 : 0) + (lnv ? 1 : 0) + (ign ? 1 : 0));
          assertThat(discovery.getSources().containsKey(CollectionProviderEnum.FFVB))
              .isEqualTo(ffvb);
          assertThat(discovery.getSources().containsKey(CollectionProviderEnum.LNV)).isEqualTo(lnv);
          MeterRegistry meters = context.getBean(MeterRegistry.class);
          assertEnabled(meters, CollectionFamilyEnum.FFVB, ffvb);
          assertEnabled(meters, CollectionFamilyEnum.CLUB_SHEETS, ffvb);
          assertEnabled(meters, CollectionFamilyEnum.LNV, lnv);
          assertEnabled(meters, CollectionFamilyEnum.GEOCODING, ign);
          verify(lifecycle).runningCycleStartedAt(orphan);
          ArgumentCaptor<Trigger> triggers = ArgumentCaptor.captor();
          verify(timer, times(lnv ? 3 : 2)).schedule(any(Runnable.class), triggers.capture());
          SimpleTriggerContext start = new SimpleTriggerContext(clock);
          assertThat(triggers.getAllValues())
              .noneMatch(trigger -> Instant.EPOCH.equals(trigger.nextExecution(start)));
          verify(lifecycle, never()).runCycle(eq(calendar.id()), any(), anyLong(), any(), any());
          verify(lifecycle, never()).runCycle(eq(clubs.id()), any(), anyLong(), any(), any());
          verify(lifecycle, times(ign ? 1 : 0))
              .runCycle(eq(locations.id()), any(), anyLong(), any(), any());
          verify(lifecycle, times(lnv ? 1 : 0))
              .runCycle(eq(manual.id()), any(), anyLong(), any(), any());
          verify(lifecycle, never())
              .runCycle(any(), eq(ffvbValidation.sourceBindingId()), anyLong(), any(), any());
          verify(lifecycle, times(lnv ? 1 : 0))
              .runCycle(any(), eq(lnvValidation.sourceBindingId()), anyLong(), any(), any());
        });
  }

  private static void assertEnabled(
      MeterRegistry meters, CollectionFamilyEnum family, boolean enabled) {
    assertThat(
            meters
                .get("collection.family.enabled")
                .tag("family", family.getValue())
                .gauge()
                .value())
        .isEqualTo(enabled ? 1 : 0);
  }

  private static ControlWork control(
      CollectionFamilyEnum family, boolean seasonal, boolean manual) {
    return new ControlWork(
        new UUID(1, family.ordinal()),
        family,
        seasonal ? new UUID(2, 1) : null,
        1,
        true,
        seasonal ? CollectionSeasonStateEnum.ACTIVE : null,
        manual ? new UUID(3, 1) : null,
        manual ? CollectionModeEnum.MANUAL : null,
        null,
        null);
  }
}
