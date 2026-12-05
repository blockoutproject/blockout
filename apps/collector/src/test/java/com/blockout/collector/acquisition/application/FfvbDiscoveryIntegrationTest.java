package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.CollectionCycleFixture.runningControl;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.ffvb.FfvbCalendarParser;
import com.blockout.collector.acquisition.ffvb.FfvbDiscovery;
import com.blockout.collector.acquisition.ffvb.FfvbObservationReader;
import com.blockout.collector.acquisition.ffvb.FfvbStandingsParser;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.acquisition.lnv.LnvDiscovery;
import com.blockout.collector.config.AcquisitionConfiguration;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.ObservationOutcomeEnum;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;

/** Counts physical FFVB reads at a synthetic peer and measures controlled contention. */
@DisplayName("FFVB discovery supplier exchanges")
class FfvbDiscoveryIntegrationTest {
  private static final String ROOT_PATH = "/ffvbapp/resu/entry.php";
  private static final String MENU_PATH = "/ffvbapp/resu/menu.php";
  private static final String ALIAS_PATH = "/ffvbapp/resu/alias.php";
  private static final String CALENDAR_PATH = "/ffvbapp/resu/vbspo_calendrier.php";
  private static final String EXPORT_PATH = "/ffvbapp/resu/vbspo_calendrier_export.php";
  private static final String NATIONAL_PATH = "/119-37-1-Championnats-Nationaux";
  private static final String SEASON = "2026/2027";
  private static final String ORGANIZER = "ABCCS";
  private static final URI OFFICIAL = URI.create("https://www.ffvbbeach.org");
  private static final URI NATIONAL = URI.create("https://www.ffvb.org" + NATIONAL_PATH);
  private static final String MENU =
      """
      <ul id=menu><li><a>Compétitions</a><ul><li><a>Regional</a><ul>
      <li><a href='vbspo_calendrier.php?saison=2026/2027&codent=ABCCS&poule=TST'>Pool</a></li>
      </ul></li></ul></li></ul>
      """;
  private static final Charset FFVB_CHARSET = Charset.forName("windows-1252");
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000240");
  private static final UUID SOURCE = UUID.fromString("00000000-0000-4000-8000-000000000241");
  private static final UUID POOL = UUID.fromString("00000000-0000-4000-8000-000000000242");
  private static final long HOLD_MILLIS = 250;

  private final CollectionBackend backend = mock(CollectionBackend.class);
  private final SportingBackend sporting = mock(SportingBackend.class);
  private final CollectorLifecycle lifecycle = new CollectorLifecycle(backend);
  private final Clock clock = Clock.systemUTC();
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final FfvbPassageActivity activity = new FfvbPassageActivity();
  private final List<String> exchanges = new CopyOnWriteArrayList<>();
  private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
  private HttpServer server;
  private ProviderHttpClient client;
  private URI loopback;

  @BeforeEach
  void startPeer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.setExecutor(workers);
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
      workers.close();
      meters.close();
    }
  }

  @ParameterizedTest
  @CsvSource({"complete,1,1", "partial,2,2", "failed,2,1"})
  @DisplayName("Bound discovery reuses only complete context for an exact resolved menu")
  void profilesBoundRedirect(String outcome, int menuReads, int successfulCallbacks) {
    // Given
    openClient(4);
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
    DiscoverSeasonSources discovery = discovery();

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
    System.out.printf(
        "FFVB profile outcome=%s menu-reads=%d physical-exchanges=%d%n",
        outcome, count("GET", MENU_PATH), exchanges.size());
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

  @ParameterizedTest
  @CsvSource({"false,1", "false,4", "true,4"})
  @DisplayName("Distinguishes in-passage discovery order from a shared connection lease")
  void profilesCollectionWait(boolean bound, int connectionLimit) throws Exception {
    // Given
    openClient(connectionLimit);
    CountDownLatch discoveryStarted = new CountDownLatch(1);
    CountDownLatch releaseDiscovery = new CountDownLatch(1);
    CountDownLatch selection = new CountDownLatch(1);
    CountDownLatch calendarAccepted = new CountDownLatch(1);
    server.createContext(
        NATIONAL_PATH,
        exchange -> reply(exchange, 200, "<a href='" + OFFICIAL.resolve(ROOT_PATH) + "'>Menu</a>"));
    server.createContext(
        ROOT_PATH,
        exchange -> {
          discoveryStarted.countDown();
          reply(exchange, awaitRelease(releaseDiscovery) ? 200 : 408, MENU);
        });
    String calendar = fixture("calendar.html");
    server.createContext(CALENDAR_PATH, exchange -> reply(exchange, 200, calendar));
    String csv = fixture("calendar.csv");
    server.createContext(EXPORT_PATH, exchange -> reply(exchange, 200, csv));
    when(backend.admit(any())).thenAnswer(call -> runningControl(call.getArgument(0)));
    CollectorLifecycle.AdmittedCycle admitted = lifecycle.admit(CONTROL, null, 0, null);
    CollectionBackend.Target known =
        source().toBuilder()
            .scopeId(POOL)
            .poolId(POOL)
            .poolReference("TST")
            .kind(CollectionTargetKindEnum.CALENDAR)
            .url(loopback.resolve(CALENDAR_PATH))
            .build();
    when(backend.targets(admitted.getCycle().id(), 0))
        .thenAnswer(
            call -> {
              selection.countDown();
              return new CollectionBackend.TargetPage(
                  bound ? List.of(source(), known) : List.of(known), 0, false);
            });
    when(sporting.catalog(eq(SOURCE), any(), any()))
        .thenReturn(
            new SportingObservation.CatalogOutcome(
                List.of(
                    new SportingObservation.Outcome(
                        "TST", ObservationOutcomeEnum.ACCEPTED, POOL, null, null, null)),
                true));
    AtomicLong acceptedNanos = new AtomicLong();
    when(sporting.calendar(eq(POOL), any(), any()))
        .thenAnswer(
            call -> {
              acceptedNanos.set(System.nanoTime());
              calendarAccepted.countDown();
              return new SportingObservation.CalendarOutcome(List.of(), 0, 0, 0, 0, true);
            });
    DiscoverSeasonSources discovery = discovery();
    CollectPassage passage =
        new CollectPassage(
            backend,
            sporting,
            new FfvbObservationReader(
                client, new FfvbCalendarParser(), new FfvbStandingsParser(), clock),
            mock(LnvAcquisition.class),
            mock(ClubSheets.class),
            mock(ClubGeocoder.class),
            discovery,
            lifecycle,
            clock,
            new CollectionStageMapperImpl(),
            meters,
            Tracer.NOOP,
            activity);

    // When
    Future<?> currentEntry = bound ? null : workers.submit(discovery::currentEntries);
    long started = System.nanoTime();
    Future<?> collection;
    boolean acceptedBeforeRelease;
    try {
      if (!bound) {
        assertThat(discoveryStarted.await(5, TimeUnit.SECONDS)).isTrue();
        started = System.nanoTime();
      }
      collection = workers.submit(() -> passage.execute(admitted));
      assertThat(selection.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(discoveryStarted.await(5, TimeUnit.SECONDS)).isTrue();
      boolean hasSpareConnection = connectionLimit > 1;
      long hold = bound || !hasSpareConnection ? HOLD_MILLIS : 5000;
      acceptedBeforeRelease = calendarAccepted.await(hold, TimeUnit.MILLISECONDS);
      if (!bound) {
        assertThat(acceptedBeforeRelease).isEqualTo(hasSpareConnection);
        assertThat(count("GET", CALENDAR_PATH)).isEqualTo(hasSpareConnection ? 1 : 0);
      }
    } finally {
      releaseDiscovery.countDown();
    }
    collection.get(5, TimeUnit.SECONDS);
    if (currentEntry != null) {
      currentEntry.get(5, TimeUnit.SECONDS);
      verify(backend)
          .observeSource(
              argThat(
                  proposal ->
                      proposal.evidenceUrl().equals(NATIONAL)
                          && proposal.candidateUrl().equals(OFFICIAL.resolve(ROOT_PATH))
                          && proposal.organizerReference().equals(ORGANIZER)));
    } else {
      verify(sporting)
          .catalog(
              eq(SOURCE),
              any(),
              argThat(
                  catalog ->
                      catalog.complete()
                          && catalog.pools().stream()
                              .map(SportingObservation.Pool::poolReference)
                              .toList()
                              .equals(List.of("TST"))));
    }

    // Then
    verify(sporting).calendar(eq(POOL), any(), any());
    assertThat(count("GET", ROOT_PATH)).isEqualTo(1);
    assertThat(count("GET", CALENDAR_PATH)).isEqualTo(1);
    assertThat(count("POST", EXPORT_PATH)).isEqualTo(1);
    System.out.printf(
        "FFVB profile bound=%s connections=%d exchanges=%d accepted-before-release=%s passage-to-calendar=%d ms%n",
        bound,
        connectionLimit,
        exchanges.size(),
        acceptedBeforeRelease,
        TimeUnit.NANOSECONDS.toMillis(acceptedNanos.get() - started));
  }

  private void openClient(int connectionLimit) {
    List<String> origins = List.of(loopback.toString());
    AcquisitionProperties properties =
        new AcquisitionProperties(
            origins,
            origins,
            origins,
            Duration.ofSeconds(8),
            16384,
            1,
            connectionLimit,
            20,
            Duration.ofSeconds(1),
            Duration.ofMillis(200),
            Duration.ofSeconds(3),
            List.of());
    client = new AcquisitionConfiguration(meters).ffvbProviderClient(properties, activity);
  }

  private DiscoverSeasonSources discovery() {
    // Route the fixture to loopback while preserving the original HTTPS context for the parser.
    ProviderPages ffvb = mock(ProviderPages.class);
    when(ffvb.page(any())).thenAnswer(call -> route(call.getArgument(0), client::page));
    when(ffvb.currentEntryPage(any()))
        .thenAnswer(call -> route(call.getArgument(0), client::currentEntryPage));
    ProviderPages lnv = mock(ProviderPages.class);
    when(lnv.page(any()))
        .thenAnswer(call -> new ProviderResponse(new byte[0], call.getArgument(0), true));
    return new DiscoverSeasonSources(
        ffvb, lnv, new FfvbDiscovery(), new LnvDiscovery(), backend, lifecycle, clock);
  }

  private ProviderResponse route(URI uri, Function<URI, ProviderResponse> read) {
    ProviderResponse response = read.apply(loopback.resolve(pathAndQuery(uri)));
    return new ProviderResponse(
        response.body(), uri.resolve(pathAndQuery(response.url())), response.supplierRead());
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

  private static String fixture(String name) throws IOException {
    return new ClassPathResource("acquisition/ffvb/" + name)
        .getContentAsString(StandardCharsets.UTF_8);
  }

  private static boolean awaitRelease(CountDownLatch latch) {
    try {
      return latch.await(6, TimeUnit.SECONDS);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      return false;
    }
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
