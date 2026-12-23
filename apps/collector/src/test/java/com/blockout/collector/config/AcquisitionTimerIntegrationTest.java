package com.blockout.collector.config;

import static com.blockout.collector.config.AcquisitionFixture.acquisitionConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.AcquisitionScheduler;
import com.blockout.collector.acquisition.application.CollectPassage;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.CompetitionSourceFixture;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources;
import com.blockout.collector.acquisition.application.ProviderPages;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.QualifySource;
import com.blockout.collector.acquisition.lnv.LnvSourceDiscovery;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Exercises independent discovery and control ticks on the production timer. */
@DisplayName("Independent acquisition timer triggers")
class AcquisitionTimerIntegrationTest {
  @Test
  @DisplayName("LNV reaches its official entry while both work polls are held")
  void isolatesEntryReadsAndWorkPolls() throws InterruptedException {
    // Given all three production cron triggers fire one nanosecond after registration.
    Clock clock = Clock.fixed(Instant.parse("2026-10-24T09:59:59.999999999Z"), ZoneOffset.UTC);
    ThreadPoolTaskScheduler timer =
        acquisitionConfiguration(mock(MeterRegistry.class)).acquisitionTimer(clock);
    CountDownLatch entered = new CountDownLatch(3);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch completed = new CountDownLatch(3);
    timer.setTaskDecorator(
        tick ->
            () -> {
              tick.run();
              completed.countDown();
            });
    ProviderPages lnv = mock(ProviderPages.class);
    when(lnv.page(any()))
        .thenAnswer(
            call -> {
              entered.countDown();
              release.await();
              return new ProviderResponse(new byte[0], call.getArgument(0));
            });
    CollectorLifecycle lifecycle = mock(CollectorLifecycle.class);
    when(lifecycle.isActive()).thenReturn(true);
    when(lifecycle.work())
        .thenAnswer(
            call -> {
              entered.countDown();
              release.await();
              return new CollectionBackend.Work(List.of(), List.of());
            });
    DiscoverSeasonSources discovery =
        CompetitionSourceFixture.discovery(lnv, mock(CollectionBackend.class), lifecycle, clock);

    timer.initialize();
    try {
      // When
      new AcquisitionScheduler(
              timer,
              Runnable::run,
              lifecycle,
              discovery,
              mock(CollectPassage.class),
              mock(QualifySource.class))
          .start();

      // Then
      assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
      verify(lnv).page(LnvSourceDiscovery.ENTRIES.getFirst().url());
      verify(lifecycle, times(2)).work();
    } finally {
      release.countDown();
      try {
        assertThat(completed.await(10, TimeUnit.SECONDS)).isTrue();
      } finally {
        timer.shutdown();
      }
    }
  }
}
