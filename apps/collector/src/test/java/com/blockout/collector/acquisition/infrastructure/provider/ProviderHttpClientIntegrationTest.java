package com.blockout.collector.acquisition.infrastructure.provider;

import static com.blockout.collector.config.AcquisitionFixture.acquisitionConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;

import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.ffvb.FfvbAcquisitionException;
import com.blockout.collector.acquisition.ffvb.FfvbPassageActivity;
import com.blockout.collector.config.AcquisitionConfiguration;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.config.AcquisitionProperties.PermitSettings;
import com.blockout.collector.config.SportsUserAgentProperties;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.ingestion.IngestionTestClient;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MockClock;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;
import org.apache.hc.client5.http.HttpResponseException;
import org.apache.hc.client5.http.RedirectException;
import org.apache.hc.core5.http.ConnectionRequestTimeoutException;
import org.apache.hc.core5.http.message.BasicHeader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Exercises native transport limits against isolated peers, never live source providers. */
@DisplayName("Bounded provider HTTP reads")
class ProviderHttpClientIntegrationTest {
  private static final String FETCH_DURATION = "collection.provider.fetch.duration";
  private static final String EXCHANGE = "collection.provider.exchange";
  private static final String CONNECTION_FAILURES = "collection.provider.connection.failures";

  private final CollectorLifecycle lifecycle = mock(CollectorLifecycle.class);
  private final FfvbPassageActivity activity = new FfvbPassageActivity();
  private final MockClock meterClock = new MockClock();
  private final SimpleMeterRegistry meters =
      new SimpleMeterRegistry(SimpleConfig.DEFAULT, meterClock);
  private final AcquisitionConfiguration configuration = acquisitionConfiguration(meters);
  private HttpServer server;
  private URI origin;
  private ExecutorService peers;

  /** Starts an isolated origin that can accept four simultaneous connections. */
  @BeforeEach
  void startPeer() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    peers = Executors.newFixedThreadPool(4);
    server.setExecutor(peers);
    server.start();
    origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
  }

  /** Releases the test-owned listener and workers after each transport scenario. */
  @AfterEach
  void stopPeer() {
    server.stop(0);
    peers.shutdownNow();
  }

  @Test
  @DisplayName("LNV pages use offset zero and read the provider even for cacheable responses")
  void readsFreshLnvPages() throws Exception {
    // Given
    List<String> cookies = new CopyOnWriteArrayList<>();
    server.createContext(
        "/page",
        exchange -> {
          try (exchange) {
            cookies.add(exchange.getRequestHeaders().getFirst("Cookie"));
            exchange.getResponseHeaders().add("Cache-Control", "public, max-age=7200");
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write(new byte[] {1, 2});
          }
        });
    AcquisitionProperties limits = providerLimits(Duration.ofSeconds(1), null, null, null);
    try (ProviderHttpClient lnv = configuration.lnvProviderClient(limits, lifecycle)) {
      // When
      lnv.page(origin.resolve("/page"));
      lnv.page(origin.resolve("/page"));

      // Then
      assertThat(cookies).containsExactly("timezoneoffset=0", "timezoneoffset=0");
    }
  }

  @ParameterizedTest(name = "{index}")
  @CsvSource({"blockout, ''", "ffvb-test/1.0 (collector), lnv-test/2.0"})
  @DisplayName("Scopes sports identities to each client's GET and POST requests")
  void scopesUserAgents(String ffvbAgent, String lnvAgent) throws Exception {
    // Given
    Map<String, Headers> requests = new ConcurrentHashMap<>();
    server.createContext(
        "/",
        exchange -> {
          try (exchange) {
            String request = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
            requests.put(request, exchange.getRequestHeaders());
            exchange.sendResponseHeaders(200, -1);
          }
        });
    AcquisitionProperties limits = providerLimits(Duration.ofNanos(1), null, null, null);
    AcquisitionConfiguration configuredClients =
        new AcquisitionConfiguration(meters, new SportsUserAgentProperties(ffvbAgent, lnvAgent));
    try (ProviderHttpClient ffvb =
            configuredClients.ffvbProviderClient(limits, activity, lifecycle);
        ProviderHttpClient lnv = configuredClients.lnvProviderClient(limits, lifecycle);
        ProviderHttpClient ign = configuredClients.ignProviderClient(limits, lifecycle);
        IngestionTestClient ingestion = IngestionTestClient.connect(origin.toString())) {
      // When
      ffvb.currentEntryPage(origin.resolve("/menu"));
      ffvb.page(origin.resolve("/calendar"));
      ffvb.post(origin.resolve("/export"), List.of(), StandardCharsets.UTF_8);
      lnv.page(origin.resolve("/match"));
      lnv.postPage(origin.resolve("/match"), List.of(), StandardCharsets.UTF_8);
      ign.readStatus(origin.resolve("/city"), List.of(), Set.of(200));
      new CollectorOperationsApi(ingestion.api())
          .getCollectorRuntimeWithResponseSpec()
          .toBodilessEntity();

      // Then
      assertThat(requests.get("GET /menu").get("User-Agent")).containsExactly(ffvbAgent);
      Headers calendar = requests.get("GET /calendar");
      assertThat(calendar.get("User-Agent")).containsExactly(ffvbAgent);
      assertThat(calendar.getFirst("Cookie")).isEqualTo("timezoneoffset=0");
      assertThat(calendar.getFirst("Cache-Control")).isEqualTo("no-store");
      Headers export = requests.get("POST /export");
      assertThat(export.get("User-Agent")).containsExactly(ffvbAgent);
      assertThat(export).doesNotContainKeys("Cookie", "Cache-Control");

      for (String request : List.of("GET /city", "GET /ingestion/collector-runtime")) {
        Headers headers = requests.get(request);
        assertThat(headers).as(request).doesNotContainKey("Cookie");
        assertThat(headers.get("User-Agent"))
            .as(request)
            .singleElement()
            .satisfies(agent -> assertThat(agent).isNotBlank().isNotIn(ffvbAgent, lnvAgent));
      }
      List<String> expectedLnv =
          lnvAgent.isEmpty() ? requests.get("GET /city").get("User-Agent") : List.of(lnvAgent);
      assertThat(requests.get("GET /match").get("User-Agent")).isEqualTo(expectedLnv);
      assertThat(requests.get("POST /match").get("User-Agent")).isEqualTo(expectedLnv);
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {302, 503})
  @DisplayName("Native retries and redirects dispose of intermediate bodies before the final page")
  void disposesIntermediateResponses(int status) throws Exception {
    // Given
    AtomicInteger requests = new AtomicInteger();
    server.createContext(
        "/source",
        exchange -> {
          meterClock.add(Duration.ofMillis(50));
          int attempt = requests.incrementAndGet();
          if (attempt == 1) {
            exchange.getResponseHeaders().add("Location", "/source");
            exchange.getResponseHeaders().add("Retry-After", "1");
            exchange.sendResponseHeaders(status, 33);
            exchange.getResponseBody().write(new byte[33]);
          } else {
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write("ok".getBytes(StandardCharsets.UTF_8));
          }
          exchange.close();
        });
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), 10)) {
      // When
      ProviderResponse result = client.currentEntryPage(origin.resolve("/source?round=42"));

      // Then
      assertThat(result.body()).isEqualTo("ok".getBytes(StandardCharsets.UTF_8));
      assertThat(requests).hasValue(2);
      Timer duration = meters.get(FETCH_DURATION).timer();
      assertThat(duration.count()).isEqualTo(1);
      assertThat(duration.totalTime(TimeUnit.MILLISECONDS)).isEqualTo(100);
      assertThat(duration.getId().getTags())
          .containsExactlyInAnyOrder(Tag.of("provider", "ffvb"), Tag.of("outcome", "success"));
      assertThat(meters.find(EXCHANGE).counters()).hasSize(2);
      assertThat(
              meters
                  .get(EXCHANGE)
                  .tags("operation", "current_entry", "status", "200")
                  .counter()
                  .count())
          .isEqualTo(1);
      Counter first = meters.get(EXCHANGE).tag("status", Integer.toString(status)).counter();
      assertThat(first.count()).isEqualTo(1);
      assertThat(first.getId().getTags())
          .containsExactlyInAnyOrder(
              Tag.of("provider", "ffvb"),
              Tag.of("operation", "current_entry"),
              Tag.of("method", "GET"),
              Tag.of("status", Integer.toString(status)));
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {302, 503})
  @DisplayName("Requires a new provider permit for each retry or redirect exchange")
  void budgetsEveryActualExchange(int status) throws Exception {
    // Given
    AtomicInteger requests = new AtomicInteger();
    server.createContext(
        "/source",
        exchange -> {
          requests.incrementAndGet();
          exchange.getResponseHeaders().add("Location", "/source");
          exchange.getResponseHeaders().add("Retry-After", "1");
          exchange.sendResponseHeaders(status, -1);
          exchange.close();
        });
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), 1)) {
      // When / Then
      assertThatThrownBy(() -> client.page(origin.resolve("/source")))
          .isInstanceOf(FfvbAcquisitionException.class);
      assertThat(requests).hasValue(1);
      assertThat(meters.get(FETCH_DURATION).tag("outcome", "failed").timer().count()).isEqualTo(1);
      assertThat(meters.find(EXCHANGE).counters()).hasSize(1);
      assertThat(
              meters
                  .get(EXCHANGE)
                  .tags("operation", "ordinary", "status", Integer.toString(status))
                  .counter()
                  .count())
          .isEqualTo(1);
    }
  }

  @Test
  @DisplayName("Returns complete decoded bytes at the configured boundary")
  void readsCompleteDecodedBody() throws Exception {
    // Given
    byte[] content = "a".repeat(32).getBytes(StandardCharsets.UTF_8);
    serveGzip(content);
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), 10)) {
      // When
      byte[] actual = client.page(origin.resolve("/source")).body();

      // Then
      assertThat(actual).isEqualTo(content);
    }
  }

  @Test
  @DisplayName("Rejects decompressed overflow instead of returning truncated content")
  void refusesDecodedOverflow() throws Exception {
    // Given
    serveGzip("a".repeat(33).getBytes(StandardCharsets.UTF_8));
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), 10)) {
      // When / Then
      assertThatThrownBy(() -> client.page(origin.resolve("/source")))
          .hasRootCauseMessage("Provider response exceeds the configured byte limit");
    }
  }

  @Test
  @DisplayName("Refuses an origin outside this provider before any request")
  void refusesUnknownOrigin() throws Exception {
    // Given
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), 10)) {
      // When / Then
      assertThatThrownBy(
              () -> client.page(URI.create("http://localhost:" + server.getAddress().getPort())))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  @DisplayName("Refuses a redirect to an origin outside the provider")
  void refusesForeignRedirect() throws Exception {
    // Given
    AtomicInteger followed = new AtomicInteger();
    server.createContext(
        "/source",
        exchange -> {
          exchange
              .getResponseHeaders()
              .add("Location", "http://localhost:" + server.getAddress().getPort() + "/foreign");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    server.createContext(
        "/foreign",
        exchange -> {
          followed.incrementAndGet();
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), 10)) {
      // When / Then
      assertThatThrownBy(() -> client.page(origin.resolve("/source")))
          .isInstanceOf(IllegalArgumentException.class);
      assertThat(followed).hasValue(0);
    }
  }

  @Test
  @DisplayName("FFVB reads keep the shared peak budget until the last overlapping passage exits")
  void adaptsTheSharedFfvbBudget() throws Exception {
    // Given
    AtomicInteger reads = new AtomicInteger();
    server.createContext(
        "/source",
        exchange -> {
          reads.incrementAndGet();
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    URI page = origin.resolve("/source");
    try (ProviderHttpClient client = client(32, Duration.ofMinutes(1), 1, Duration.ofNanos(1))) {
      Gauge peak = meters.get("collection.ffvb.peak.active").gauge();
      assertThat(peak.value()).isZero();
      client.page(page);
      assertThatThrownBy(() -> client.currentEntryPage(page))
          .isInstanceOf(FfvbAcquisitionException.class);

      // When
      activity.beginFastPassage();
      client.page(page);
      activity.beginFastPassage();
      activity.endFastPassage();
      assertThat(peak.value()).isEqualTo(1);
      client.currentEntryPage(page);
      activity.endFastPassage();

      // Then
      assertThat(peak.value()).isZero();
      assertThatThrownBy(() -> client.page(page)).isInstanceOf(FfvbAcquisitionException.class);
      assertThat(reads).hasValue(3);
    }
  }

  @Test
  @DisplayName("The FFVB ordinary override leaves peak, LNV and IGN exchanges available")
  void isolatesTheOrdinaryFfvbBudget() throws Exception {
    // Given
    AtomicInteger reads = countSuccessfulReads();
    URI page = origin.resolve("/source");
    PermitSettings limited = new PermitSettings(Duration.ofDays(1), Duration.ZERO);
    AcquisitionProperties limits = providerLimits(Duration.ofNanos(1), limited, null, null);

    try (ProviderHttpClient ffvb = configuration.ffvbProviderClient(limits, activity, lifecycle);
        ProviderHttpClient lnv = configuration.lnvProviderClient(limits, lifecycle);
        ProviderHttpClient ign = configuration.ignProviderClient(limits, lifecycle)) {
      // When / Then
      ffvb.page(page);
      assertThatThrownBy(() -> ffvb.currentEntryPage(page))
          .isInstanceOf(FfvbAcquisitionException.class);
      activity.beginFastPassage();
      ffvb.page(page);
      activity.endFastPassage();
      lnv.page(page);
      lnv.page(page);
      ign.page(page);
      ign.page(page);
      assertThat(reads).hasValue(6);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("Both FFVB cadences use the FFVB-specific permit wait")
  void appliesFfvbPermitWait(boolean peak) throws Exception {
    // Given
    AtomicInteger reads = countSuccessfulReads();
    URI page = origin.resolve("/source");
    Duration period = Duration.ofSeconds(3);
    PermitSettings limited = new PermitSettings(period, Duration.ZERO);
    AcquisitionProperties limits = providerLimits(period, limited, null, null);

    try (ProviderHttpClient ffvb = configuration.ffvbProviderClient(limits, activity, lifecycle)) {
      // When / Then
      if (peak) {
        activity.beginFastPassage();
      }
      ffvb.page(page);
      assertThatThrownBy(() -> ffvb.page(page))
          .isInstanceOf(FfvbAcquisitionException.class)
          .hasMessageContaining("FFVB");
      if (peak) {
        activity.endFastPassage();
      }
      assertThat(reads).hasValue(1);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("LNV and IGN each use their own permit settings")
  void isolatesTheLnvAndIgnBudgets(boolean limitLnv) throws IOException {
    // Given
    AtomicInteger reads = countSuccessfulReads();
    URI page = origin.resolve("/source");
    PermitSettings limited = new PermitSettings(Duration.ofSeconds(3), Duration.ZERO);
    AcquisitionProperties limits =
        providerLimits(
            Duration.ofNanos(1), null, limitLnv ? limited : null, limitLnv ? null : limited);

    try (ProviderHttpClient ffvb = configuration.ffvbProviderClient(limits, activity, lifecycle);
        ProviderHttpClient lnv = configuration.lnvProviderClient(limits, lifecycle);
        ProviderHttpClient ign = configuration.ignProviderClient(limits, lifecycle)) {
      // When / Then
      ProviderHttpClient limitedClient = limitLnv ? lnv : ign;
      ProviderHttpClient inheritedClient = limitLnv ? ign : lnv;
      limitedClient.page(page);
      assertThatThrownBy(() -> limitedClient.page(page))
          .isInstanceOf(RequestNotPermitted.class)
          .hasMessageContaining(limitLnv ? "'lnv'" : "'ign'");
      inheritedClient.page(page);
      inheritedClient.page(page);
      ffvb.page(page);
      ffvb.page(page);
      assertThat(reads).hasValue(5);
    }
  }

  @Test
  @DisplayName("Three FFVB starts overlap but finishing an export cannot grant a fourth start")
  void sharesSavedStartsAcrossPagesAndExports() throws Exception {
    // Given
    CountDownLatch started = new CountDownLatch(3);
    CountDownLatch release = new CountDownLatch(1);
    List<String> methods = new CopyOnWriteArrayList<>();
    server.createContext(
        "/source",
        exchange -> {
          try (exchange) {
            methods.add(exchange.getRequestMethod());
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            exchange.sendResponseHeaders(200, -1);
          } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
          }
        });
    Duration period = Duration.ofMillis(3350);
    AcquisitionProperties limits =
        providerLimits(period, new PermitSettings(period, Duration.ZERO), null, null, 18);
    URI page = origin.resolve("/source");
    try (ProviderHttpClient ffvb = configuration.ffvbProviderClient(limits, activity, lifecycle);
        ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor()) {
      // When
      Future<?> first = callers.submit(() -> ffvb.page(page));
      Future<?> second = callers.submit(() -> ffvb.currentEntryPage(page));
      Future<?> export = callers.submit(() -> ffvb.post(page, List.of(), StandardCharsets.UTF_8));
      try {
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
      } finally {
        release.countDown();
      }
      first.get(3, TimeUnit.SECONDS);
      second.get(3, TimeUnit.SECONDS);
      export.get(3, TimeUnit.SECONDS);

      // Then
      assertThatThrownBy(() -> ffvb.page(page)).isInstanceOf(FfvbAcquisitionException.class);
      assertThat(methods).containsExactlyInAnyOrder("GET", "GET", "POST");
    }
  }

  @Test
  @DisplayName("Four active FFVB exchanges occupy the provider pool until a connection is released")
  void boundsActiveAndPendingWork() throws Exception {
    // Given
    CountDownLatch entered = new CountDownLatch(4);
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger requests = new AtomicInteger();
    server.createContext(
        "/source",
        exchange -> {
          requests.incrementAndGet();
          exchange.sendResponseHeaders(200, 0);
          entered.countDown();
          try {
            // Progress keeps the leased response alive while a different caller exhausts its lease
            // wait.
            while (!release.await(25, TimeUnit.MILLISECONDS)) {
              exchange.getResponseBody().write('x');
              exchange.getResponseBody().flush();
            }
          } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
          } finally {
            exchange.close();
          }
        });
    try (ExecutorService callers = Executors.newFixedThreadPool(4);
        ProviderHttpClient client = client(1024, Duration.ofMillis(250), 10)) {
      List<Future<ProviderResponse>> downloads = new ArrayList<>();
      for (int i = 0; i < 4; i++) {
        downloads.add(callers.submit(() -> client.page(origin.resolve("/source"))));
      }
      assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
      try {
        // When / Then
        assertThatThrownBy(() -> client.page(origin.resolve("/source")))
            .isInstanceOf(UncheckedIOException.class)
            .hasCauseInstanceOf(ConnectionRequestTimeoutException.class);
        assertThat(requests).hasValue(4);
        assertThat(
                meters
                    .get(CONNECTION_FAILURES)
                    .tags(
                        "provider",
                        "ffvb",
                        "route",
                        "direct",
                        "reason",
                        "pool_timeout",
                        "status",
                        "no_response")
                    .counter()
                    .count())
            .isEqualTo(1);
      } finally {
        release.countDown();
      }
      for (Future<ProviderResponse> download : downloads) {
        assertThat(download.get(5, TimeUnit.SECONDS)).isNotNull();
      }
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "120"})
  @DisplayName("A long or unspecified 429 releases all FFVB readers and leaves LNV independent")
  void defersOnlyTheLimitedProvider(String delay) throws Exception {
    // Given
    AtomicInteger starts = new AtomicInteger();
    CountDownLatch exportStarted = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    server.createContext(
        "/source",
        exchange -> {
          try (exchange) {
            if (starts.incrementAndGet() == 1) {
              exportStarted.countDown();
              release.await(5, TimeUnit.SECONDS);
              if (!delay.isEmpty()) {
                exchange.getResponseHeaders().add("Retry-After", delay);
              }
              exchange.sendResponseHeaders(429, -1);
            } else {
              exchange.sendResponseHeaders(200, -1);
            }
          } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
          }
        });
    URI page = origin.resolve("/source");
    Duration period = Duration.ofMillis(3334);
    AcquisitionProperties limits =
        providerLimits(period, new PermitSettings(period, Duration.ofSeconds(45)), null, null);
    ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor();
    try (ProviderHttpClient ffvb = configuration.ffvbProviderClient(limits, activity, lifecycle);
        ProviderHttpClient lnv = configuration.lnvProviderClient(limits, lifecycle)) {
      Future<byte[]> export =
          callers.submit(() -> ffvb.post(page, List.of(), StandardCharsets.UTF_8));
      assertThat(exportStarted.await(2, TimeUnit.SECONDS)).isTrue();
      List<Future<ProviderResponse>> pages = new ArrayList<>();
      for (int i = 0; i < 3; i++) {
        pages.add(callers.submit(() -> ffvb.currentEntryPage(page)));
      }

      // When
      release.countDown();

      // Then
      assertThatThrownBy(() -> export.get(2, TimeUnit.SECONDS))
          .hasRootCauseInstanceOf(HttpResponseException.class);
      for (Future<ProviderResponse> reader : pages) {
        assertThatThrownBy(() -> reader.get(2, TimeUnit.SECONDS))
            .hasRootCauseInstanceOf(FfvbAcquisitionException.class);
      }
      assertThatThrownBy(() -> ffvb.currentEntryPage(page))
          .isInstanceOf(FfvbAcquisitionException.class);
      assertThat(lnv.page(page)).isNotNull();
      assertThat(starts).hasValue(2);
      assertThat(meters.get(EXCHANGE).tags("provider", "ffvb", "status", "429").counter().count())
          .isEqualTo(1);
    } finally {
      release.countDown();
      callers.shutdownNow();
    }
  }

  @Test
  @DisplayName("A refused response pauses the provider before Apache decodes its body")
  void defersOnRefusalHeaders() throws Exception {
    // Given
    AtomicInteger starts = new AtomicInteger();
    server.createContext(
        "/source",
        exchange -> {
          try (exchange) {
            starts.incrementAndGet();
            exchange.getResponseHeaders().add("Retry-After", "30");
            exchange.getResponseHeaders().add("Content-Encoding", "unsupported");
            exchange.sendResponseHeaders(429, 1);
            exchange.getResponseBody().write('x');
          }
        });
    Duration interval = Duration.ofMillis(3350);
    AcquisitionProperties limits =
        providerLimits(interval, new PermitSettings(interval, Duration.ZERO), null, null, 18);
    URI page = origin.resolve("/source");
    try (ProviderHttpClient ffvb = configuration.ffvbProviderClient(limits, activity, lifecycle)) {
      // When / Then
      assertThatThrownBy(() -> ffvb.page(page)).isInstanceOf(UncheckedIOException.class);
      assertThatThrownBy(() -> ffvb.currentEntryPage(page))
          .isInstanceOf(FfvbAcquisitionException.class);
      assertThat(starts).hasValue(1);
    }
  }

  @Test
  @DisplayName("A delayed export retry and a waiting FFVB entry resume together on one budget")
  void sharesRetryAfterWithConcurrentReaders() throws Exception {
    // Given
    List<Long> starts = new CopyOnWriteArrayList<>();
    AtomicReference<Long> refusedAt = new AtomicReference<>();
    server.createContext(
        "/source",
        exchange -> {
          try (exchange) {
            starts.add(System.nanoTime());
            if (starts.size() == 1) {
              exchange.getResponseHeaders().add("Retry-After", "1");
              refusedAt.set(System.nanoTime());
              exchange.sendResponseHeaders(429, -1);
            } else {
              exchange.sendResponseHeaders(200, -1);
            }
          }
        });
    URI page = origin.resolve("/source");
    Duration period = Duration.ofMillis(200);
    AcquisitionProperties limits =
        providerLimits(period, new PermitSettings(period, Duration.ofSeconds(3)), null, null);
    try (ProviderHttpClient ffvb = configuration.ffvbProviderClient(limits, activity, lifecycle);
        ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor()) {
      // When
      Future<byte[]> export =
          callers.submit(() -> ffvb.post(page, List.of(), StandardCharsets.UTF_8));
      await()
          .atMost(Duration.ofSeconds(3))
          .until(() -> meters.find(EXCHANGE).tag("status", "429").counter() != null);
      assertThat(ffvb.currentEntryPage(page)).isNotNull();
      assertThat(export.get(3, TimeUnit.SECONDS)).isEmpty();

      // Then
      assertThat(starts).hasSize(3);
      assertThat(starts.get(1) - refusedAt.get())
          .isGreaterThanOrEqualTo(Duration.ofSeconds(1).toNanos());
      assertThat(starts.get(2) - starts.get(1))
          .isGreaterThanOrEqualTo(Duration.ofMillis(150).toNanos());
      assertThat(
              meters
                  .get(EXCHANGE)
                  .tags("operation", "current_entry", "status", "200")
                  .counter()
                  .count())
          .isEqualTo(1);
      assertThat(meters.get(EXCHANGE).tags("method", "POST", "status", "200").counter().count())
          .isEqualTo(1);
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {429, 503})
  @DisplayName("Uses at most two additional native status attempts for a repeatable form POST")
  void boundsStatusRetries(int status) throws Exception {
    // Given
    AtomicInteger requests = new AtomicInteger();
    server.createContext(
        "/source",
        exchange -> {
          requests.incrementAndGet();
          exchange.getResponseHeaders().add("Retry-After", "1");
          exchange.sendResponseHeaders(status, -1);
          exchange.close();
        });
    AcquisitionProperties limits = providerLimits(Duration.ofNanos(1), null, null, null);
    try (ProviderHttpClient client =
        configuration.ffvbProviderClient(limits, activity, lifecycle)) {
      // When / Then
      assertThatThrownBy(
              () -> client.post(origin.resolve("/source"), List.of(), StandardCharsets.UTF_8))
          .hasRootCauseInstanceOf(HttpResponseException.class);
      assertThat(requests).hasValue(3);
      assertThat(meters.get(FETCH_DURATION).tag("outcome", "http_error").timer().count())
          .isEqualTo(1);
    }
  }

  @ParameterizedTest
  @CsvSource({"false, 3", "true, 1"})
  @DisplayName("Retains native GET I/O retries without replaying a read-only POST")
  void preservesNativeMethodRetries(boolean post, int attempts) throws Exception {
    // Given
    AtomicInteger requests = new AtomicInteger();
    server.createContext(
        "/source",
        exchange -> {
          requests.incrementAndGet();
          exchange.close();
        });
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), 10)) {
      // When / Then
      assertThatThrownBy(
              () -> {
                if (post) {
                  client.post(origin.resolve("/source"), List.of(), StandardCharsets.UTF_8);
                } else {
                  client.page(origin.resolve("/source"));
                }
              })
          .hasRootCauseInstanceOf(IOException.class);
      assertThat(requests).hasValue(attempts);
      assertThat(meters.find(CONNECTION_FAILURES).counters()).isEmpty();
      assertThat(meters.get(FETCH_DURATION).tag("outcome", "io_error").timer().count())
          .isEqualTo(1);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("A socket timeout before a page or within an export never triggers a replay")
  void boundsReadTimeout(boolean export) throws Exception {
    // Given
    AtomicInteger requests = new AtomicInteger();
    CountDownLatch release = new CountDownLatch(1);
    server.createContext(
        "/source",
        exchange -> {
          requests.incrementAndGet();
          if (export) {
            exchange.sendResponseHeaders(200, 8);
            exchange.getResponseBody().write(1);
            exchange.getResponseBody().flush();
          }
          try {
            release.await(5, TimeUnit.SECONDS);
          } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
          }
          exchange.close();
        });
    try (ProviderHttpClient client = client(32, Duration.ofMillis(100), 10)) {
      // When / Then
      URI source = origin.resolve("/source");
      assertThatThrownBy(
              () -> {
                if (export) {
                  client.post(source, List.of(), StandardCharsets.UTF_8);
                } else {
                  client.page(source);
                }
              })
          .hasRootCauseInstanceOf(SocketTimeoutException.class);
      assertThat(requests).hasValue(1);
      assertThat(
              meters.get(EXCHANGE).tag("status", export ? "200" : "no_response").counter().count())
          .isEqualTo(1);
    } finally {
      release.countDown();
    }
  }

  @Test
  @DisplayName("Stops following allowed redirects at the configured native limit")
  void boundsRedirectCount() throws Exception {
    // Given
    AtomicInteger requests = new AtomicInteger();
    server.createContext(
        "/",
        exchange -> {
          int index = requests.incrementAndGet();
          exchange.getResponseHeaders().add("Location", "/step-" + index);
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), 10)) {
      // When / Then
      assertThatThrownBy(() -> client.page(origin.resolve("/source")))
          .hasRootCauseInstanceOf(RedirectException.class);
      assertThat(requests).hasValue(2);
    }
  }

  @Test
  @DisplayName("Aborts overflow without draining an unbounded response to reuse its connection")
  void abortsOverflowImmediately() throws Exception {
    // Given
    CountDownLatch release = new CountDownLatch(1);
    server.createContext(
        "/source",
        exchange -> {
          try (exchange) {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(new byte[33]);
            exchange.getResponseBody().flush();
            try {
              release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
              Thread.currentThread().interrupt();
            }
          }
        });
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), 10)) {
      // When / Then
      assertThatThrownBy(() -> client.page(origin.resolve("/source")))
          .hasRootCauseMessage("Provider response exceeds the configured byte limit");
    } finally {
      release.countDown();
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"application/pdf", "Application/Octet-Stream; charset=UTF-8"})
  @DisplayName("Refuses declared binary content on page form reads")
  void refusesBinaryPageForm(String contentType) throws Exception {
    // Given
    server.createContext(
        "/source",
        exchange -> {
          try (exchange) {
            exchange.getResponseHeaders().set("Content-Type", contentType);
            exchange.sendResponseHeaders(200, 1);
            exchange.getResponseBody().write(1);
          }
        });
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), 10)) {
      URI url = origin.resolve("/source");

      // When / Then
      assertThatThrownBy(() -> client.postPage(url, List.of(), StandardCharsets.UTF_8))
          .hasRootCauseMessage("Binary document bodies are not collection pages");
      assertThat(client.post(url, List.of(), StandardCharsets.UTF_8)).containsExactly(1);
    }
  }

  @Test
  @DisplayName("Returns a complete HTTP 400 body at the configured byte boundary")
  void returnsBoundedBadRequestBody() throws Exception {
    // Given
    AtomicReference<String> accept = new AtomicReference<>();
    server.createContext(
        "/source",
        exchange -> {
          accept.set(exchange.getRequestHeaders().getFirst("Accept"));
          exchange.sendResponseHeaders(400, 32);
          exchange.getResponseBody().write(new byte[32]);
          exchange.close();
        });
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), 10)) {
      // When
      ProviderHttpClient.StatusResponse response =
          client.readStatus(
              origin.resolve("/source"),
              List.of(new BasicHeader("Accept", "application/json")),
              Set.of(200, 400));

      // Then
      assertThat(accept).hasValue("application/json");
      assertThat(response.status()).isEqualTo(400);
      assertThat(response.body()).hasSize(32);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"http://demo@%s/source", "http://%s/source#fragment", "//%s/source"})
  @DisplayName("Status reads refuse an unqualified original URI before network I/O")
  void refusesUnqualifiedStatusRead(String rawUrl) throws Exception {
    // Given
    AtomicInteger requests = new AtomicInteger();
    server.createContext(
        "/source",
        exchange -> {
          try (exchange) {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
          }
        });
    URI url = URI.create(rawUrl.formatted(origin.getRawAuthority()));
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), 10)) {
      // When / Then
      assertThatThrownBy(() -> client.readStatus(url, List.of(), Set.of(200, 400)))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Unsupported provider origin");
      assertThat(requests).hasValue(0);
    }
  }

  @Test
  @DisplayName("Rejects an HTTP 400 body exceeding the configured byte boundary")
  void rejectsOversizedBadRequestBody() throws Exception {
    // Given
    server.createContext(
        "/source",
        exchange -> {
          exchange.sendResponseHeaders(400, 33);
          exchange.getResponseBody().write(new byte[33]);
          exchange.close();
        });
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), 10)) {
      // When / Then
      assertThatThrownBy(
              () -> client.readStatus(origin.resolve("/source"), List.of(), Set.of(200, 400)))
          .hasRootCauseMessage("Provider response exceeds the configured byte limit");
    }
  }

  private AtomicInteger countSuccessfulReads() {
    AtomicInteger reads = new AtomicInteger();
    server.createContext(
        "/source",
        exchange -> {
          reads.incrementAndGet();
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    return reads;
  }

  private AcquisitionProperties providerLimits(
      Duration ffvbPeak, PermitSettings ffvb, PermitSettings lnv, PermitSettings ign) {
    return providerLimits(ffvbPeak, ffvb, lnv, ign, null);
  }

  private AcquisitionProperties providerLimits(
      Duration ffvbPeak,
      PermitSettings ffvb,
      PermitSettings lnv,
      PermitSettings ign,
      Integer ffvbStartsPerMinute) {
    List<String> origins = List.of(origin.toString());
    return new AcquisitionProperties(
        origins,
        origins,
        origins,
        Duration.ofSeconds(3),
        32,
        0,
        null,
        1,
        Duration.ofNanos(1),
        ffvbPeak,
        Duration.ofSeconds(4),
        ffvb,
        lnv,
        ign,
        List.of(),
        null,
        null,
        null,
        ffvbStartsPerMinute);
  }

  /**
   * Builds the bounded FFVB client with finite lease waiting against the isolated peer.
   *
   * @param bytes maximum decoded response size
   * @param timeout native connection and response timeout
   * @param permits maximum requests in the test period
   * @return independently closable provider budget
   */
  private ProviderHttpClient client(int bytes, Duration timeout, int permits) {
    return client(bytes, timeout, permits, Duration.ofMinutes(1));
  }

  private ProviderHttpClient client(int bytes, Duration timeout, int permits, Duration fastPeriod) {
    AcquisitionProperties properties =
        new AcquisitionProperties(
            List.of(origin.toString()),
            List.of(origin.toString()),
            List.of(origin.toString()),
            timeout,
            bytes,
            1,
            null,
            permits,
            Duration.ofMinutes(1),
            fastPeriod,
            Duration.ZERO,
            null,
            null,
            null,
            List.of(),
            null,
            null,
            null,
            null);
    return configuration.ffvbProviderClient(properties, activity, lifecycle);
  }

  /**
   * Serves compressed bytes so limits exercise the actual decompression boundary.
   *
   * @param content complete decoded synthetic response
   * @throws Exception if compression or the local fixture cannot be prepared
   */
  private void serveGzip(byte[] content) throws Exception {
    ByteArrayOutputStream compressed = new ByteArrayOutputStream();
    try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
      gzip.write(content);
    }
    byte[] bytes = compressed.toByteArray();
    server.createContext(
        "/source",
        exchange -> {
          try (exchange) {
            exchange.getResponseHeaders().add("Content-Encoding", "gzip");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
          }
        });
  }
}
