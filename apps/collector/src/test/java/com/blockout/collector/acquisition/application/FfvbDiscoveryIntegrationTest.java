package com.blockout.collector.acquisition.application;

import static com.blockout.collector.config.AcquisitionFixture.acquisitionConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.ffvb.FfvbAcquisition;
import com.blockout.collector.acquisition.ffvb.FfvbDiscovery;
import com.blockout.collector.acquisition.ffvb.FfvbPassageActivity;
import com.blockout.collector.acquisition.ffvb.FfvbSourceDiscovery;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.Charset;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Checks physical reads at a controlled FFVB peer. */
@DisplayName("FFVB discovery supplier exchanges")
class FfvbDiscoveryIntegrationTest {
  private static final String ROOT_PATH = "/ffvbapp/resu/entry.php";
  private static final String MENU_PATH = "/ffvbapp/resu/menu.php";
  private static final String ALIAS_PATH = "/ffvbapp/resu/alias.php";
  private static final String SEASON = "2026/2027";
  private static final String ORGANIZER = "ABCCS";
  private static final URI OFFICIAL = URI.create("https://www.ffvbbeach.org");
  private static final String MENU =
      """
      <ul id=menu><li><a>Compétitions</a><ul><li><a>Regional</a><ul>
      <li><a href='vbspo_calendrier.php?saison=2026/2027&codent=ABCCS&poule=TST'>Pool</a></li>
      </ul></li></ul></li></ul>
      """;
  private static final Charset FFVB_CHARSET = Charset.forName("windows-1252");
  private static final UUID SOURCE = UUID.fromString("00000000-0000-4000-8000-000000000241");

  private final CollectionBackend backend = mock(CollectionBackend.class);
  private final CollectorLifecycle lifecycle = new CollectorLifecycle(backend);
  private final Clock clock = Clock.systemUTC();
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final FfvbPassageActivity activity = new FfvbPassageActivity();
  private final List<String> exchanges = new CopyOnWriteArrayList<>();
  private HttpServer server;
  private ProviderHttpClient client;
  private URI loopback;

  @BeforeEach
  void startPeer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", exchange -> reply(exchange, 200, "<html></html>"));
    server.start();
    loopback = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    lifecycle.start();
  }

  @AfterEach
  void stopPeer() throws IOException {
    try {
      if (client != null) {
        client.close();
      }
    } finally {
      if (server != null) {
        server.stop(0);
      }
      meters.close();
    }
  }

  @ParameterizedTest
  @CsvSource({"complete,1,1", "partial,2,2", "failed,2,1"})
  @DisplayName("Bound discovery reuses only complete context for an exact resolved menu")
  void reusesCompleteRedirect(String outcome, int menuReads, int successfulCallbacks) {
    // Given
    openClient(20);
    server.createContext(
        ROOT_PATH,
        exchange ->
            reply(
                exchange,
                200,
                "<a href='alias.php'>Alias</a><a href='menu.php'>Canonical menu</a>"));
    server.createContext(
        ALIAS_PATH,
        exchange -> {
          exchange.getResponseHeaders().set("Location", MENU_PATH);
          reply(exchange, 302, "");
        });
    AtomicBoolean refresh = new AtomicBoolean();
    server.createContext(
        MENU_PATH,
        exchange -> {
          boolean firstMenu = count("GET", MENU_PATH) == 0;
          if (refresh.get()) {
            reply(
                exchange,
                200,
                "<input name=saison value='2026/2027'><div id=menu>Compétitions</div>");
          } else if (firstMenu && "failed".equals(outcome)) {
            reply(exchange, 404, "");
          } else if ("partial".equals(outcome)) {
            String menu =
                firstMenu
                    ? MENU.replace(
                        "</ul></li></ul></li></ul>",
                        "<li><a href='vbspo_calendrier.php?saison=2026/2027&codent=ABCCS'>Incomplete</a></li></ul></li></ul></li></ul>")
                    : MENU.replace("poule=TST", "poule=NEXT");
            reply(exchange, 200, menu);
          } else {
            reply(exchange, 200, MENU);
          }
        });
    AtomicLong ordinals = new AtomicLong();
    List<URI> callbacks = new ArrayList<>();
    CompetitionSource discovery = discovery();

    // When
    DiscoverSeasonSources.Read read =
        discovery.catalog(
            source(), false, ordinals::incrementAndGet, page -> callbacks.add(page.url()));

    // Then
    assertThat(read.catalog().complete()).isEqualTo("complete".equals(outcome));
    assertThat(read.catalog().pools())
        .extracting(SportingObservation.Pool::poolReference)
        .containsExactly(
            "partial".equals(outcome) ? new String[] {"TST", "NEXT"} : new String[] {"TST"});
    assertThat(count("GET", ROOT_PATH)).isEqualTo(1);
    assertThat(count("GET", ALIAS_PATH)).isEqualTo(1);
    assertThat(count("GET", MENU_PATH)).isEqualTo(menuReads);
    assertThat(ordinals.get()).isEqualTo(menuReads + 1L);
    assertThat(callbacks.stream().filter(OFFICIAL.resolve(MENU_PATH)::equals))
        .hasSize(successfulCallbacks);
    assertThat(read.reason() == null).isEqualTo(read.catalog().complete());

    if (read.catalog().complete()) {
      refresh.set(true);
      DiscoverSeasonSources.Read next =
          discovery.catalog(source(), false, ordinals::incrementAndGet, ignored -> {});
      assertThat(next.catalog().complete()).isTrue();
      assertThat(next.catalog().pools()).isEmpty();
      assertThat(count("GET", MENU_PATH)).isEqualTo(2);
    }
  }

  @ParameterizedTest(name = "The initial request returns HTTP {0}")
  @ValueSource(ints = {302, 503})
  @DisplayName("A stopped collector neither follows a redirect nor retries an in-flight read")
  void stopsBeforeNextExchange(int status) {
    // Given
    openClient(20);
    server.createContext(
        ROOT_PATH,
        exchange -> {
          lifecycle.stop();
          exchange.getResponseHeaders().set("Location", MENU_PATH);
          reply(exchange, status, "");
        });

    // When / Then
    assertThatThrownBy(() -> client.currentEntryPage(loopback.resolve(ROOT_PATH)))
        .isInstanceOf(CancellationException.class);
    assertThat(exchanges).containsExactly("GET " + ROOT_PATH);
    assertOnlyExchange("current_entry", status);
    assertThat(meters.find("collection.provider.fetch.duration").timers())
        .extracting(timer -> timer.getId().getTag("outcome"), Timer::count)
        .containsExactly(tuple("failed", 1L));
  }

  @ParameterizedTest(name = "Interrupt only the waiting worker - {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("Stopping during a permit wait cancels one logical read without another exchange")
  void stopsDuringPermitWait(boolean workerOnly) {
    // Given
    openClient(1);
    client.page(loopback.resolve(MENU_PATH));
    FutureTask<ProviderResponse> pending =
        new FutureTask<>(() -> client.currentEntryPage(loopback.resolve(ROOT_PATH)));
    Thread worker = Thread.ofPlatform().start(pending);
    try {
      // The first request consumed the only ordinary permit, before connection leasing.
      await()
          .atMost(Duration.ofSeconds(3))
          .until(() -> worker.getState() == Thread.State.TIMED_WAITING);

      // When
      if (workerOnly) {
        worker.interrupt();
      } else {
        lifecycle.stop();
      }

      // Then
      assertThatThrownBy(() -> pending.get(5, TimeUnit.SECONDS))
          .hasCauseInstanceOf(CancellationException.class);
      assertThat(lifecycle.isActive()).isEqualTo(workerOnly);
      assertThat(exchanges).containsExactly("GET " + MENU_PATH);
      assertOnlyExchange("ordinary", 200);
      assertThat(meters.find("collection.provider.fetch.duration").timers())
          .extracting(timer -> timer.getId().getTag("outcome"), Timer::count)
          .containsExactlyInAnyOrder(tuple("success", 1L), tuple("failed", 1L));
    } finally {
      pending.cancel(true);
    }
  }

  private void assertOnlyExchange(String operation, int status) {
    assertThat(meters.find("collection.provider.exchange").counters()).hasSize(1);
    assertThat(
            meters
                .get("collection.provider.exchange")
                .tags("operation", operation, "status", Integer.toString(status))
                .counter()
                .count())
        .isOne();
  }

  private void openClient(int permits) {
    List<String> origins = List.of(loopback.toString());
    AcquisitionProperties properties =
        new AcquisitionProperties(
            origins,
            origins,
            origins,
            Duration.ofSeconds(8),
            16384,
            1,
            4,
            permits,
            Duration.ofSeconds(2),
            Duration.ofMillis(200),
            Duration.ofSeconds(3),
            null,
            null,
            null,
            List.of(),
            null,
            null,
            null,
            null);
    client = acquisitionConfiguration(meters).ffvbProviderClient(properties, activity, lifecycle);
  }

  private CompetitionSource discovery() {
    // Route the fixture to loopback while preserving the original HTTPS context for the parser.
    ProviderPages ffvb = mock(ProviderPages.class);
    when(ffvb.page(any())).thenAnswer(call -> route(call.getArgument(0)));
    return new FfvbSourceDiscovery(
        ffvb, new FfvbDiscovery(), clock, lifecycle, mock(FfvbAcquisition.class), activity);
  }

  private ProviderResponse route(URI uri) {
    ProviderResponse response = client.page(loopback.resolve(pathAndQuery(uri)));
    return new ProviderResponse(response.body(), uri.resolve(pathAndQuery(response.url())));
  }

  private CollectionBackend.Target source() {
    return CollectionBackend.Target.builder()
        .scopeId(SOURCE)
        .sourceBindingId(SOURCE)
        .url(OFFICIAL.resolve(ROOT_PATH))
        .seasonLabel(SEASON)
        .organizerReference(ORGANIZER)
        .provider(CollectionProviderEnum.FFVB)
        .kind(CollectionTargetKindEnum.DISCOVERY)
        .build();
  }

  private static String pathAndQuery(URI uri) {
    String query = uri.getRawQuery();
    return uri.getRawPath() + (query == null ? "" : "?" + query);
  }

  private long count(String method, String path) {
    return exchanges.stream().filter(exchange -> exchange.equals(method + " " + path)).count();
  }

  private void reply(HttpExchange exchange, int status, String body) throws IOException {
    exchanges.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
    try (exchange) {
      exchange.getRequestBody().readAllBytes();
      byte[] bytes = body.getBytes(FFVB_CHARSET);
      exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
      exchange.getResponseBody().write(bytes);
    }
  }
}
