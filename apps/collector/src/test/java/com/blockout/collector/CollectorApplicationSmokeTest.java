package com.blockout.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.collector.acquisition.application.CompetitionSource;
import com.blockout.collector.acquisition.infrastructure.CollectorStartup;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Verifies collector wiring with registration replaced; the lifecycle suite proves its HTTP
 * protocol.
 */
@SpringBootTest(properties = "spring.main.keep-alive=false")
@DisplayName("Collector application startup")
class CollectorApplicationSmokeTest {
  @MockitoBean private CollectorStartup startup;

  @Test
  @DisplayName("By default all competition providers are registered in contract order")
  void wiresCompetitionSources(@Autowired Map<CollectionProviderEnum, CompetitionSource> sources) {
    // Given
    CollectionProviderEnum[] providers = CollectionProviderEnum.values();

    // When / Then
    assertThat(sources.keySet()).containsExactly(providers);
    assertThatThrownBy(sources::clear).isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  @DisplayName("Starts with bounded passage workers and no queue for missed work")
  void startsWithBoundedPassageWorkers(
      @Autowired AcquisitionProperties properties,
      @Autowired ThreadPoolTaskExecutor acquisitionExecutor) {
    // Given
    CompletableFuture<Void> release = new CompletableFuture<>();
    try {
      for (int i = 0; i < 3 * properties.ordinaryConcurrency(); i++) {
        acquisitionExecutor.execute(release::join);
      }

      // When / Then
      assertThatThrownBy(() -> acquisitionExecutor.execute(() -> {}))
          .isInstanceOf(TaskRejectedException.class);
    } finally {
      release.complete(null);
    }
  }
}
