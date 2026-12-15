package com.blockout.collector.acquisition.lnv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.config.AcquisitionConfiguration;
import com.blockout.collector.config.AcquisitionProperties;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Verifies fresh page reads and the offset cookie against a loopback HTTP origin. */
@DisplayName("LNV page transport")
class LnvPageFreshnessIntegrationTest {
  @Test
  @DisplayName("Ordinary pages are never cached and pin the explicit offset-zero convention")
  void readsPagesWithoutCache() throws Exception {
    // Given
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    AtomicInteger reads = new AtomicInteger();
    AtomicReference<String> cookie = new AtomicReference<>();
    server.createContext(
        "/page",
        exchange -> {
          cookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
          reads.incrementAndGet();
          exchange.getResponseHeaders().add("Cache-Control", "public, max-age=7200");
          exchange.sendResponseHeaders(200, 2);
          exchange.getResponseBody().write(new byte[] {1, 2});
          exchange.close();
        });
    server.start();
    URI origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    AcquisitionProperties properties =
        new AcquisitionProperties(
            List.of(origin.toString()),
            List.of(origin.toString()),
            List.of(origin.toString()),
            Duration.ofSeconds(3),
            1024,
            1,
            1,
            10,
            Duration.ofSeconds(1),
            Duration.ofSeconds(1),
            Duration.ZERO,
            null,
            null,
            null,
            List.of());
    try (ProviderHttpClient http =
        new AcquisitionConfiguration(new SimpleMeterRegistry())
            .lnvProviderClient(properties, mock(CollectorLifecycle.class))) {
      // When
      http.page(origin.resolve("/page"));
      http.page(origin.resolve("/page"));

      // Then
      assertThat(reads).hasValue(2);
      assertThat(cookie).hasValue("timezoneoffset=0");
    } finally {
      server.stop(0);
    }
  }
}
