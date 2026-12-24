package com.blockout.collector.acquisition.infrastructure.provider;

import static com.blockout.collector.acquisition.ffvb.FfvbBudgetFixture.budget;
import static com.blockout.collector.config.AcquisitionFixture.acquisitionConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.AcquisitionFailure;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.ReportExchange;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.ffvb.FfvbBudgetFixture;
import com.blockout.collector.config.AcquisitionConfiguration;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.config.AcquisitionProperties.PermitSettings;
import com.blockout.collector.config.SportsUserAgentProperties;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.generated.ingestion.model.ExchangeHoldEnum;
import com.blockout.collector.ingestion.IngestionTestClient;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.Counter;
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
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.zip.GZIPOutputStream;
import org.apache.hc.client5.http.HttpResponseException;
import org.apache.hc.client5.http.RedirectException;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.utils.DateUtils;
import org.apache.hc.core5.http.ConnectionRequestTimeoutException;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.message.BasicHeader;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

/** Exercises native transport limits against isolated peers, never live source providers. */
@DisplayName("Bounded provider HTTP reads")
class ProviderHttpClientIntegrationTest {
  private static final String FETCH_DURATION = "collection.provider.fetch.duration";
  private static final String EXCHANGE = "collection.provider.exchange";
  private static final String CONNECTION_FAILURES = "collection.provider.connection.failures";

  private final CollectionBackend backend = mock(CollectionBackend.class);
  private final CollectorLifecycle lifecycle = new CollectorLifecycle(backend);
  private final MockClock meterClock = new MockClock();
  private final SimpleMeterRegistry meters =
      new SimpleMeterRegistry(SimpleConfig.DEFAULT, meterClock);
  private final AcquisitionConfiguration configuration = acquisitionConfiguration(meters);
  private HttpServer server;
  private URI origin;
  private ExecutorService peers;

  /** Starts an isolated origin that can accept two simultaneous connections. */
  @BeforeEach
  void startPeer() throws Exception {
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    lifecycle.start();
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    peers = Executors.newFixedThreadPool(2);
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

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("FFVB receipt time and HTTP outcome exclude the acknowledgement from the backend")
  void separatesReportingFromTransport(boolean loseReply) throws Exception {
    // Given
    Clock clock = mock(Clock.class);
    when(clock.instant()).thenAnswer(_ -> Instant.ofEpochMilli(meterClock.wallTime()));
    Instant received = clock.instant().plusSeconds(1);
    server.createContext(
        "/source",
        exchange -> {
          try (exchange) {
            meterClock.add(Duration.ofSeconds(1));
            exchange.sendResponseHeaders(204, -1);
          }
        });
    CollectionBackendFailure unconfirmed =
        new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null);
    doAnswer(
            _ -> {
              meterClock.add(Duration.ofSeconds(9));
              if (loseReply) {
                throw unconfirmed;
              }
              return null;
            })
        .when(backend)
        .report(any());
    FfvbBudgetFixture grants = new FfvbBudgetFixture(clock, meters, backend);
    try (ProviderHttpClient client =
        configuration.ffvbProviderClient(providerLimits(null, null), lifecycle, grants)) {
      // When / Then
      Supplier<PageRead> read =
          () ->
              PageRead.read(
                  client,
                  origin.resolve("/source"),
                  () -> 1L,
                  clock,
                  (body, url) -> new Document(url.toString()));
      if (loseReply) {
        assertThatThrownBy(read::get).isSameAs(unconfirmed);
      } else {
        assertThat(read.get().observedAt()).isEqualTo(received);
      }
      verify(backend).report(any());
      Timer transport = meters.get(FETCH_DURATION).tag("provider", "ffvb").timer();
      assertThat(transport.getId().getTag("outcome")).isEqualTo("success");
      assertThat(transport.totalTime(TimeUnit.SECONDS)).isEqualTo(1);
    }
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
    AcquisitionProperties limits = providerLimits(null, null);
    try (ProviderHttpClient lnv = configuration.lnvProviderClient(limits, lifecycle)) {
      // When
      lnv.page(origin.resolve("/page"));
      lnv.page(origin.resolve("/page"));

      // Then
      assertThat(cookies).containsExactly("timezoneoffset=0", "timezoneoffset=0");
    }
  }

  @ParameterizedTest(name = "{index}")
  @ValueSource(strings = {"", "lnv-test/2.0"})
  @DisplayName(
      "Scopes sport identification to each provider across pages, exports and document requests")
  void scopesUserAgent(String lnvAgent) throws Exception {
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
    AcquisitionProperties limits = providerLimits(null, null);
    AcquisitionConfiguration configuredClients =
        new AcquisitionConfiguration(meters, new SportsUserAgentProperties("blockout", lnvAgent));
    try (ProviderHttpClient ffvb =
            configuredClients.ffvbProviderClient(limits, lifecycle, budget(meters));
        ProviderHttpClient lnv = configuredClients.lnvProviderClient(limits, lifecycle);
        ProviderHttpClient ign = configuredClients.ignProviderClient(limits, lifecycle);
        IngestionTestClient ingestion = IngestionTestClient.connect(origin.toString())) {
      // When
      ffvb.currentEntryPage(origin.resolve("/entry"));
      ffvb.postExport(origin.resolve("/export"), List.of(), StandardCharsets.UTF_8);
      lnv.page(origin.resolve("/match"));
      lnv.postPage(origin.resolve("/match"), List.of(), StandardCharsets.UTF_8);
      ign.readStatus(origin.resolve("/city"), List.of(), Set.of(200));
      new CollectorOperationsApi(ingestion.api())
          .getCollectorRuntimeWithResponseSpec()
          .toBodilessEntity();

      // Then
      for (String request : List.of("GET /city", "GET /ingestion/collector-runtime")) {
        Headers headers = requests.get(request);
        assertThat(headers).as(request).doesNotContainKey("Cookie");
        assertThat(headers.get("User-Agent"))
            .as(request)
            .singleElement()
            .satisfies(agent -> assertThat(agent).isNotBlank().isNotEqualTo(lnvAgent));
      }
      for (String request : List.of("GET /entry", "POST /export")) {
        assertThat(requests.get(request).getFirst("User-Agent")).isEqualTo("blockout");
        assertThat(requests.get(request)).doesNotContainKey("Cookie");
      }
      List<String> expectedLnv =
          lnvAgent.isEmpty() ? requests.get("GET /city").get("User-Agent") : List.of(lnvAgent);
      for (String request : List.of("GET /match", "POST /match")) {
        Headers headers = requests.get(request);
        assertThat(headers.get("User-Agent")).isEqualTo(expectedLnv);
        assertThat(headers.getFirst("Cookie")).isEqualTo("timezoneoffset=0");
        assertThat(headers.getFirst("Cache-Control")).isEqualTo("no-store");
      }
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
      ProviderResponse result = client.page(origin.resolve("/source?round=42"));

      // Then
      assertThat(result.body()).isEqualTo("ok".getBytes(StandardCharsets.UTF_8));
      assertThat(requests).hasValue(2);
      Timer duration = meters.get(FETCH_DURATION).timer();
      assertThat(duration.count()).isEqualTo(1);
      assertThat(duration.totalTime(TimeUnit.MILLISECONDS)).isEqualTo(100);
      assertThat(duration.getId().getTags())
          .containsExactlyInAnyOrder(Tag.of("provider", "lnv"), Tag.of("outcome", "success"));
      assertThat(meters.find(EXCHANGE).counters()).hasSize(2);
      assertThat(
              meters.get(EXCHANGE).tags("operation", "ordinary", "status", "200").counter().count())
          .isEqualTo(1);
      Counter first = meters.get(EXCHANGE).tag("status", Integer.toString(status)).counter();
      assertThat(first.count()).isEqualTo(1);
      assertThat(first.getId().getTags())
          .containsExactlyInAnyOrder(
              Tag.of("provider", "lnv"),
              Tag.of("operation", "ordinary"),
              Tag.of("method", "GET"),
              Tag.of("status", Integer.toString(status)));
    }
  }

  @ParameterizedTest
  @CsvSource({"302, 1, false", "503, 1, false", "302, 2, true", "503, 1, true"})
  @DisplayName("Retries and redirects require a live collector and a fresh permit")
  void budgetsEveryActualExchange(int status, int permits, boolean stop) throws Exception {
    // Given
    AtomicInteger requests = new AtomicInteger();
    server.createContext(
        "/source",
        exchange -> {
          requests.incrementAndGet();
          if (stop) {
            lifecycle.stop();
          }
          exchange.getResponseHeaders().add("Location", "/source");
          exchange.getResponseHeaders().add("Retry-After", "1");
          exchange.sendResponseHeaders(status, -1);
          exchange.close();
        });
    try (ProviderHttpClient client = client(32, Duration.ofSeconds(3), permits)) {
      // When / Then
      assertThatThrownBy(() -> client.page(origin.resolve("/source")))
          .isInstanceOf(stop ? CancellationException.class : PermitUnavailable.class);
      assertThat(requests).hasValue(1);
      assertThat(
              meters
                  .get(FETCH_DURATION)
                  .tag("outcome", stop ? "cancelled" : "permit_refused")
                  .timer()
                  .count())
          .isEqualTo(1);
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

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("LNV and IGN each use their own permit settings")
  void isolatesTheLnvAndIgnBudgets(boolean limitLnv) throws IOException {
    // Given
    AtomicInteger reads = countSuccessfulReads();
    URI page = origin.resolve("/source");
    PermitSettings limited = new PermitSettings(Duration.ofSeconds(3), Duration.ZERO);
    AcquisitionProperties limits =
        providerLimits(limitLnv ? limited : null, limitLnv ? null : limited);

    try (ProviderHttpClient lnv = configuration.lnvProviderClient(limits, lifecycle);
        ProviderHttpClient ign = configuration.ignProviderClient(limits, lifecycle)) {
      // When / Then
      ProviderHttpClient limitedClient = limitLnv ? lnv : ign;
      ProviderHttpClient inheritedClient = limitLnv ? ign : lnv;
      limitedClient.page(page);
      assertThatThrownBy(
              limitLnv ? () -> lnv.page(page) : () -> ign.readStatus(page, List.of(), Set.of(200)))
          .isInstanceOfSatisfying(
              PermitUnavailable.class,
              refused -> {
                assertLocalRefusal(refused);
                assertThat(refused.isExchangeStarted()).isFalse();
              });
      assertThat(
              meters
                  .get(FETCH_DURATION)
                  .tags("provider", limitLnv ? "lnv" : "ign", "outcome", "permit_refused")
                  .timer()
                  .count())
          .isOne();
      inheritedClient.page(page);
      inheritedClient.page(page);
      assertThat(reads).hasValue(3);
    }
  }

  private void assertLocalRefusal(RuntimeException failure) {
    assertThat(AcquisitionFailure.reasonType(failure))
        .isEqualTo(URI.create("urn:blockout:acquisition:technical"));
    assertThat(AcquisitionFailure.reason(failure)).isEqualTo("Provider request permit unavailable");
  }

  @Test
  @DisplayName("Active reads bound the pool and limit how long another request can wait")
  void boundsActiveAndPendingWork() throws Exception {
    // Given
    CountDownLatch entered = new CountDownLatch(2);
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
    try (ExecutorService callers = Executors.newFixedThreadPool(2);
        ProviderHttpClient client = client(1024, Duration.ofMillis(250), 10)) {
      List<Future<ProviderResponse>> downloads = new ArrayList<>();
      for (int i = 0; i < 2; i++) {
        downloads.add(callers.submit(() -> client.page(origin.resolve("/source"))));
      }
      assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
      try {
        // When / Then
        assertThatThrownBy(() -> client.page(origin.resolve("/source")))
            .isInstanceOf(UncheckedIOException.class)
            .hasCauseInstanceOf(ConnectionRequestTimeoutException.class);
        assertThat(requests).hasValue(2);
        assertThat(
                meters
                    .get(CONNECTION_FAILURES)
                    .tags(
                        "provider",
                        "lnv",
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
  @ValueSource(strings = {"120", "invalid", "absent"})
  @DisplayName("An FFVB export refusal pauses all FFVB readers without holding LNV")
  void pausesOnlyFfvb(String delay) throws Exception {
    // Given
    List<String> requests = new CopyOnWriteArrayList<>();
    server.createContext(
        "/",
        exchange -> {
          try (exchange) {
            String path = exchange.getRequestURI().getPath();
            requests.add(path);
            if (!delay.equals("absent")) {
              exchange.getResponseHeaders().add("Retry-After", delay);
            }
            exchange.sendResponseHeaders(path.equals("/export") ? 429 : 200, -1);
          }
        });
    AcquisitionProperties limits = providerLimits(null, null);
    try (ProviderHttpClient ffvb =
            configuration.ffvbProviderClient(limits, lifecycle, budget(meters));
        ProviderHttpClient lnv = configuration.lnvProviderClient(limits, lifecycle)) {
      // When
      assertThatThrownBy(
              () -> ffvb.postExport(origin.resolve("/export"), List.of(), StandardCharsets.UTF_8))
          .hasRootCauseInstanceOf(HttpResponseException.class);
      assertThatThrownBy(() -> ffvb.currentEntryPage(origin.resolve("/entry")))
          .isInstanceOfSatisfying(PermitUnavailable.class, this::assertLocalRefusal);
      assertThatThrownBy(
              () -> ffvb.postPage(origin.resolve("/club"), List.of(), StandardCharsets.UTF_8))
          .isInstanceOfSatisfying(PermitUnavailable.class, this::assertLocalRefusal);
      lnv.page(origin.resolve("/match"));

      // Then
      assertThat(requests).containsExactly("/export", "/match");
      assertThat(
              meters
                  .get(FETCH_DURATION)
                  .tags("provider", "ffvb", "outcome", "permit_refused")
                  .timer()
                  .count())
          .isEqualTo(2);
      assertThat(meters.get("collection.ffvb.throttled").counter().count()).isEqualTo(1);
      assertThat(
              meters.get("collection.ffvb.permit.wait").tag("outcome", "refused").timer().count())
          .isEqualTo(2);
      assertThat(
              meters
                  .get(EXCHANGE)
                  .tags("provider", "ffvb", "status", "429", "operation", "export")
                  .counter()
                  .count())
          .isEqualTo(1);
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {401, 403, 503, 302})
  @DisplayName("An access refusal or unexpected redirect suspends every FFVB read")
  void suspendsUntilReviewed(int status) throws Exception {
    // Given
    AtomicInteger starts = new AtomicInteger();
    server.createContext(
        "/",
        exchange -> {
          try (exchange) {
            starts.incrementAndGet();
            if (status == 302) {
              exchange.getResponseHeaders().add("Location", "https://foreign.invalid/calendar");
            }
            exchange.sendResponseHeaders(status, -1);
          }
        });
    AcquisitionProperties limits = providerLimits(null, null);
    try (ProviderHttpClient ffvb =
        configuration.ffvbProviderClient(limits, lifecycle, budget(meters))) {
      // When / Then
      assertThatThrownBy(() -> ffvb.page(origin.resolve("/calendar")))
          .isInstanceOf(UncheckedIOException.class);
      assertThatThrownBy(() -> ffvb.currentEntryPage(origin.resolve("/entry")))
          .isInstanceOf(PermitUnavailable.class);
      assertThat(starts).hasValue(1);
    }
  }

  @Test
  @DisplayName("A failed exchange counter cannot hide an FFVB retry instruction")
  void preservesRefusalWhenMeasurementFails() throws Exception {
    // Given
    Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
    FfvbBudgetFixture grants = new FfvbBudgetFixture(clock, meters, backend);
    // Micrometer rejects the physical counter when a timer already occupies this identity.
    meters.timer(
        EXCHANGE, "provider", "ffvb", "operation", "ordinary", "method", "GET", "status", "429");
    AtomicInteger starts = new AtomicInteger();
    server.createContext(
        "/calendar",
        exchange -> {
          try (exchange) {
            starts.incrementAndGet();
            exchange.getResponseHeaders().add("Retry-After", "120");
            exchange.sendResponseHeaders(429, -1);
          }
        });
    try (ProviderHttpClient ffvb =
        configuration.ffvbProviderClient(providerLimits(null, null), lifecycle, grants)) {
      // When
      Throwable failure = catchThrowable(() -> ffvb.page(origin.resolve("/calendar")));

      // Then
      ArgumentCaptor<ReportExchange> report = ArgumentCaptor.captor();
      verify(backend).report(report.capture());
      assertThat(report.getValue().hold()).isEqualTo(ExchangeHoldEnum.TEMPORARY);
      assertThat(report.getValue().retryAfter()).isEqualTo(clock.instant().plusSeconds(120));
      assertThat(failure).hasRootCauseInstanceOf(HttpResponseException.class);
      assertThat(starts).hasValue(1);
    }
  }

  @Test
  @DisplayName("FFVB takes the latest wait instruction before an unfinished refusal body")
  void appliesAllWaitInstructionsAtHeaders() throws Exception {
    // Given
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger starts = new AtomicInteger();
    server.createContext(
        "/",
        exchange -> {
          try (exchange) {
            starts.incrementAndGet();
            exchange.getResponseHeaders().add("Retry-After", "1");
            exchange
                .getResponseHeaders()
                .add("Retry-After", DateUtils.formatStandardDate(Instant.now().plusSeconds(120)));
            exchange.sendResponseHeaders(429, 8);
            exchange.getResponseBody().flush();
            release.await();
          } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
          }
        });
    AcquisitionProperties limits = providerLimits(null, null);
    try (ProviderHttpClient ffvb =
            configuration.ffvbProviderClient(limits, lifecycle, budget(meters));
        ExecutorService worker = Executors.newSingleThreadExecutor()) {
      // When
      Future<?> export =
          worker.submit(
              () -> ffvb.postExport(origin.resolve("/export"), List.of(), StandardCharsets.UTF_8));
      try {
        // Then
        assertThatThrownBy(() -> export.get(2, TimeUnit.SECONDS))
            .hasRootCauseInstanceOf(HttpResponseException.class);
        assertThatThrownBy(() -> ffvb.page(origin.resolve("/calendar")))
            .isInstanceOf(PermitUnavailable.class);
        assertThat(starts).hasValue(1);
      } finally {
        release.countDown();
      }
    }
  }

  @ParameterizedTest
  @CsvSource({"429, seconds", "429, date", "503, seconds"})
  @DisplayName("A short Retry-After never authorizes a second FFVB export")
  void returnsFirstFfvbRefusal(int status, String delay) throws Exception {
    // Given
    AtomicInteger starts = new AtomicInteger();
    server.createContext(
        "/export",
        exchange -> {
          try (exchange) {
            starts.incrementAndGet();
            String retryAfter =
                delay.equals("date")
                    ? DateUtils.formatStandardDate(Instant.now().plusSeconds(2))
                    : "1";
            exchange.getResponseHeaders().add("Retry-After", retryAfter);
            exchange.sendResponseHeaders(status, -1);
          }
        });
    AcquisitionProperties limits = providerLimits(null, null);
    try (ProviderHttpClient ffvb =
        configuration.ffvbProviderClient(limits, lifecycle, budget(meters))) {
      // When / Then
      assertThatThrownBy(
              () -> ffvb.postExport(origin.resolve("/export"), List.of(), StandardCharsets.UTF_8))
          .hasRootCauseInstanceOf(HttpResponseException.class);
      assertThat(starts).hasValue(1);
      assertThat(
              meters
                  .get(EXCHANGE)
                  .tags("provider", "ffvb", "status", Integer.toString(status))
                  .counter()
                  .count())
          .isOne();
    }
  }

  @Test
  @DisplayName("A broken FFVB GET returns to selection without a native retry")
  void returnsFailedFfvbGet() throws Exception {
    // Given
    AtomicInteger starts = new AtomicInteger();
    server.createContext(
        "/calendar",
        exchange -> {
          starts.incrementAndGet();
          exchange.close();
        });
    AcquisitionProperties limits = providerLimits(null, null);
    try (ProviderHttpClient ffvb =
        configuration.ffvbProviderClient(limits, lifecycle, budget(meters))) {
      // When / Then
      assertThatThrownBy(() -> ffvb.page(origin.resolve("/calendar")))
          .hasRootCauseInstanceOf(IOException.class);
      assertThat(starts).hasValue(1);
    }
  }

  @ParameterizedTest
  @CsvSource({"302, REVIEW, 2, 0", "429, TEMPORARY, 1, 1"})
  @DisplayName("A redirect followed by a refusal costs two turns and fails one logical read")
  void boundsFfvbRedirects(int finalStatus, ExchangeHoldEnum hold, int redirects, int throttled)
      throws Exception {
    // Given
    List<String> requests = new CopyOnWriteArrayList<>();
    server.createContext(
        "/",
        exchange -> {
          try (exchange) {
            String path = exchange.getRequestURI().getPath();
            requests.add(path);
            int status = path.equals("/source") ? 302 : finalStatus;
            if (status == 302) {
              exchange.getResponseHeaders().add("Location", path + "/next");
            } else {
              exchange.getResponseHeaders().add("Retry-After", "90");
            }
            exchange.sendResponseHeaders(status, -1);
          }
        });
    AcquisitionProperties limits = providerLimits(null, null);
    FfvbBudgetFixture grants = new FfvbBudgetFixture(Clock.systemUTC(), meters, backend);
    try (ProviderHttpClient ffvb = configuration.ffvbProviderClient(limits, lifecycle, grants)) {
      // When / Then
      assertThatThrownBy(() -> ffvb.currentEntryPage(origin.resolve("/source")))
          .hasRootCauseInstanceOf(HttpResponseException.class);
      assertThatThrownBy(() -> ffvb.page(origin.resolve("/calendar")))
          .isInstanceOf(PermitUnavailable.class);
    }
    assertThat(requests).containsExactly("/source", "/source/next");
    ArgumentCaptor<ReportExchange> reports = ArgumentCaptor.forClass(ReportExchange.class);
    verify(backend, times(2)).report(reports.capture());
    assertThat(reports.getAllValues()).extracting(ReportExchange::startedAt).doesNotContainNull();
    assertThat(reports.getAllValues())
        .extracting(ReportExchange::redirected)
        .containsExactly(true, false);
    assertThat(reports.getValue().hold()).isEqualTo(hold);
    assertThat(meters.find(EXCHANGE).counters().stream().mapToDouble(Counter::count).sum())
        .isEqualTo(2);
    assertThat(meters.get(EXCHANGE).tag("status", "302").counter().count()).isEqualTo(redirects);
    assertThat(
            meters.find("collection.ffvb.throttled").counters().stream()
                .mapToDouble(Counter::count)
                .sum())
        .isEqualTo(throttled);
    String status = Integer.toString(finalStatus);
    assertThat(meters.get(EXCHANGE).tag("status", status).counter().getId().getTags())
        .containsExactlyInAnyOrder(
            Tag.of("provider", "ffvb"),
            Tag.of("operation", "current_entry"),
            Tag.of("method", "GET"),
            Tag.of("status", status));
    assertThat(meters.find(FETCH_DURATION).timers()).hasSize(2);
    for (String outcome : List.of("http_error", "permit_refused")) {
      assertThat(
              meters
                  .get(FETCH_DURATION)
                  .tags("provider", "ffvb", "outcome", outcome)
                  .timer()
                  .count())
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
    AcquisitionProperties limits = providerLimits(null, null);
    try (ProviderHttpClient client = configuration.lnvProviderClient(limits, lifecycle)) {
      // When / Then
      assertThatThrownBy(
              () -> client.postPage(origin.resolve("/source"), List.of(), StandardCharsets.UTF_8))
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
                  client.postPage(origin.resolve("/source"), List.of(), StandardCharsets.UTF_8);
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
  @DisplayName("A socket timeout before a page or within a document never triggers a replay")
  void boundsReadTimeout(boolean document) throws Exception {
    // Given
    AtomicInteger requests = new AtomicInteger();
    CountDownLatch release = new CountDownLatch(1);
    server.createContext(
        "/source",
        exchange -> {
          requests.incrementAndGet();
          if (document) {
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
                if (document) {
                  client.postPage(source, List.of(), StandardCharsets.UTF_8);
                } else {
                  client.page(source);
                }
              })
          .hasRootCauseInstanceOf(SocketTimeoutException.class);
      assertThat(requests).hasValue(1);
      assertThat(
              meters
                  .get(EXCHANGE)
                  .tag("status", document ? "200" : "no_response")
                  .counter()
                  .count())
          .isEqualTo(1);
    } finally {
      release.countDown();
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("The overall deadline frees the only connection slot before or during a body")
  void confirmsCancellationBeforeReuse(boolean body) throws Exception {
    // Given
    CountDownLatch opened = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    server.createContext(
        "/stalled",
        exchange -> {
          try (exchange) {
            if (body) {
              exchange.sendResponseHeaders(200, 8);
              exchange.getResponseBody().write(1);
              exchange.getResponseBody().flush();
            }
            opened.countDown();
            release.await();
          } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
          }
        });
    server.createContext(
        "/complete",
        exchange -> {
          try (exchange) {
            exchange.sendResponseHeaders(200, -1);
          }
        });
    try (ProviderHttpClient client =
            new ProviderHttpClient(
                HttpClients.custom()
                    .setConnectionManager(
                        PoolingHttpClientConnectionManagerBuilder.create()
                            .setMaxConnTotal(1)
                            .build())
                    .build(),
                Set.of(HttpHost.create(origin)),
                32,
                List.of(),
                "ffvb",
                meters,
                attempt -> attempt.send(Duration.ofMillis(500), response -> false));
        ExecutorService worker = Executors.newSingleThreadExecutor()) {
      // When
      Future<?> stalled = worker.submit(() -> client.page(origin.resolve("/stalled")));
      try {
        // Then
        assertThat(opened.await(2, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> stalled.get(2, TimeUnit.SECONDS))
            .cause()
            .isInstanceOf(UncheckedIOException.class)
            .hasCauseInstanceOf(SocketTimeoutException.class);
        Future<ProviderResponse> next =
            worker.submit(() -> client.page(origin.resolve("/complete")));
        assertThat(next.get(2, TimeUnit.SECONDS).body()).isEmpty();
      } finally {
        release.countDown();
      }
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
      if (contentType.equals("application/pdf")) {
        assertThatThrownBy(() -> client.postExport(url, List.of(), StandardCharsets.UTF_8))
            .hasRootCauseMessage("Binary document bodies are not collection pages");
      } else {
        assertThat(client.postExport(url, List.of(), StandardCharsets.UTF_8).body())
            .containsExactly(1);
      }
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

  private AcquisitionProperties providerLimits(PermitSettings lnv, PermitSettings ign) {
    List<String> origins = List.of(origin.toString());
    return new AcquisitionProperties(
        origins,
        origins,
        origins,
        Duration.ofSeconds(3),
        32,
        1,
        null,
        1,
        Duration.ofNanos(1),
        Duration.ofSeconds(4),
        lnv,
        ign,
        List.of(),
        null,
        null,
        null);
  }

  private ProviderHttpClient client(int bytes, Duration timeout, int permits) {
    List<String> origins = List.of(origin.toString());
    AcquisitionProperties properties =
        new AcquisitionProperties(
            origins,
            origins,
            origins,
            timeout,
            bytes,
            1,
            null,
            permits,
            Duration.ofMinutes(1),
            Duration.ZERO,
            null,
            null,
            List.of(),
            null,
            null,
            null);
    return configuration.lnvProviderClient(properties, lifecycle);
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
