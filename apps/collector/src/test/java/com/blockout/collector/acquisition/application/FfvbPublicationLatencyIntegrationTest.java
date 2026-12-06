package com.blockout.collector.acquisition.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.blockout.collector.acquisition.ffvb.FfvbCalendarParser;
import com.blockout.collector.acquisition.ffvb.FfvbDiscovery;
import com.blockout.collector.acquisition.ffvb.FfvbObservationReader;
import com.blockout.collector.acquisition.ffvb.FfvbStandingsParser;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendClient;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendMapperImpl;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationClient;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationMapperImpl;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.acquisition.lnv.LnvDiscovery;
import com.blockout.collector.config.AcquisitionConfiguration;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.generated.ingestion.api.CollectionApi;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.generated.ingestion.api.SportingApi;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Controlled comparison of provider, ingestion and anonymous public reads in one periodic tick. */
@Slf4j
@EnabledIfSystemProperty(named = "blockout.qualify-collector-sporting", matches = "true")
class FfvbPublicationLatencyIntegrationTest {
  private static final UUID ROUTINE_POOL = UUID.fromString("00000000-0000-4000-8000-000000000195");
  private static final UUID FIRST_GROUP = UUID.fromString("00000000-0000-4000-8000-000000000198");
  private static final UUID SECOND_GROUP = UUID.fromString("00000000-0000-4000-8000-000000000199");
  private static final Map<UUID, String> LABELS =
      Map.of(ROUTINE_POOL, "routine", FIRST_GROUP, "group-a", SECOND_GROUP, "group-b");
  private static final String CALENDAR = "vbspo_calendrier.php";
  private static final String EXPORT = "vbspo_calendrier_export.php";
  private static final Duration HOLD = Duration.ofSeconds(3);
  private static final Duration WAIT = Duration.ofSeconds(20);

  private final Map<String, Instant> events = new ConcurrentHashMap<>();
  private final ConcurrentLinkedQueue<String> requests = new ConcurrentLinkedQueue<>();

  @Test
  void measuresPublicResultsFromIndependentAndSharedPublications() throws Exception {
    var peer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    try (var peerThreads = Executors.newVirtualThreadPerTaskExecutor()) {
      peer.setExecutor(peerThreads);
      peer.createContext("/", this::reply);
      peer.start();
      try {
        runTick(URI.create("http://127.0.0.1:" + peer.getAddress().getPort()));
      } finally {
        peer.stop(0);
      }
    }
  }

  private void runTick(URI origin) throws Exception {
    List<String> origins = List.of(origin.toString());
    var limits =
        new AcquisitionProperties(
            origins, origins, origins, WAIT, 16384, 0, 2, 1, null, null, WAIT, List.of());
    var activity = new FfvbPassageActivity();
    var meters = new SimpleMeterRegistry();
    try (var runtime = new CollectorSportingRuntime();
        var http = new AcquisitionConfiguration(meters).ffvbProviderClient(limits, activity);
        var transport = runtime.connect(timedIngestion());
        var passages = Executors.newVirtualThreadPerTaskExecutor()) {
      transport.factory().setReadTimeout(WAIT);
      seed(runtime, origin);
      var api = transport.api();
      var backend =
          new CollectionBackendClient(
              new CollectorOperationsApi(api),
              new CollectionApi(api),
              new CollectionBackendMapperImpl());
      var sporting =
          new SportingObservationClient(new SportingApi(api), new SportingObservationMapperImpl());
      var lifecycle = new CollectorLifecycle(backend);
      lifecycle.start();
      Runnable tick =
          competitionTick(passages, http, backend, sporting, lifecycle, meters, activity);
      var factory = new JdkClientHttpRequestFactory();
      factory.setReadTimeout(Duration.ofSeconds(3));
      var reads = RestClient.builder().baseUrl(runtime.baseUrl()).requestFactory(factory).build();
      var json = api.getJsonMapper();
      for (UUID pool : LABELS.keySet()) {
        assertThat(list(reads, json, pool)).isEmpty();
      }

      mark("due tick");
      tick.run();
      await()
          .pollInSameThread()
          .pollInterval(Duration.ofMillis(100))
          .atMost(WAIT)
          .until(
              () -> {
                sample(reads, json, ROUTINE_POOL);
                sample(reads, json, FIRST_GROUP);
                sample(reads, json, SECOND_GROUP);
                return events.containsKey("passage completed")
                    && LABELS.values().stream()
                        .allMatch(label -> events.containsKey(label + " public sets"));
              });

      assertThat(requests)
          .containsExactlyInAnyOrder(
              "GET /catalogue",
              "GET /routine/" + CALENDAR,
              "POST /routine/" + EXPORT,
              "GET /shared/" + CALENDAR,
              "POST /shared/" + EXPORT);
      assertThat(
              meters
                  .find("collection.provider.exchange")
                  .tag("provider", "ffvb")
                  .counters()
                  .stream()
                  .mapToDouble(Counter::count)
                  .sum())
          .isEqualTo(requests.size());
      assertThat(events.get("group-a supplier observed")).isNotNull();
      assertThat(events.get("group-a supplier observed"))
          .isEqualTo(events.get("group-b supplier observed"));
      assertThat(events.get("admission acknowledged"))
          .isBeforeOrEqualTo(events.get("routine held"));
      for (String label : LABELS.values()) {
        assertThat(events.get(label + " supplier observed"))
            .isBeforeOrEqualTo(events.get(label + " sporting sent"));
        assertThat(events.get(label + " sporting acknowledged"))
            .isAfterOrEqualTo(events.get(label + " sporting sent"));
      }

      Instant start = events.get("due tick");
      events.entrySet().stream()
          .sorted(Map.Entry.comparingByValue())
          .forEach(
              event ->
                  log.info(
                      "FFVB baseline +{} ms {}",
                      Duration.between(start, event.getValue()).toMillis(),
                      event.getKey()));
      Instant release = events.get("routine released");
      for (String label : List.of("group-a", "group-b")) {
        log.info(
            "FFVB baseline {} before release: total={}, sets={}",
            label,
            events.get(label + " public result").isBefore(release),
            events.get(label + " public sets").isBefore(release));
      }
      log.info("FFVB baseline physical exchanges {}", requests.size());
    } finally {
      meters.close();
    }
  }

  private static Runnable competitionTick(
      Executor passages,
      ProviderHttpClient http,
      CollectionBackend backend,
      SportingBackend sporting,
      CollectorLifecycle lifecycle,
      SimpleMeterRegistry meters,
      FfvbPassageActivity activity) {
    Clock clock = Clock.systemUTC();
    var discovery =
        new DiscoverSeasonSources(
            http, http, new FfvbDiscovery(), new LnvDiscovery(), backend, lifecycle, clock);
    var reader =
        new FfvbObservationReader(http, new FfvbCalendarParser(), new FfvbStandingsParser(), clock);
    var collect =
        new CollectPassage(
            backend,
            sporting,
            reader,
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
    var scheduler = mock(TaskScheduler.class);
    new AcquisitionScheduler(
            scheduler, passages::execute, lifecycle, discovery, collect, mock(QualifySource.class))
        .start();
    var callback = ArgumentCaptor.forClass(Runnable.class);
    verify(scheduler)
        .schedule(
            callback.capture(),
            argThat(
                (Trigger candidate) ->
                    candidate instanceof CronTrigger cron
                        && "0 */5 * * * *".equals(cron.getExpression())));
    return callback.getValue();
  }

  private ClientHttpRequestInterceptor timedIngestion() {
    return (request, body, execution) -> {
      String path = request.getURI().getPath();
      String operation = null;
      if (path.equals("/ingestion/collection-cycles")) {
        operation = "admission";
      } else {
        for (var scope : LABELS.entrySet()) {
          if (path.equals("/ingestion/pools/" + scope.getKey() + "/calendar-observations")) {
            operation = scope.getValue() + " sporting";
            break;
          }
        }
      }
      if (operation != null) {
        mark(operation + " sent");
      }
      var response = execution.execute(request, body);
      if (response.getStatusCode().is2xxSuccessful()) {
        if (operation != null) {
          mark(operation + " acknowledged");
        }
        if (path.endsWith("/completion")) {
          mark("passage completed");
        }
      }
      return response;
    };
  }

  private void sample(RestClient reads, JsonMapper json, UUID pool) {
    String label = LABELS.get(pool);
    if (events.containsKey(label + " public sets")) {
      return;
    }
    JsonNode matches = list(reads, json, pool);
    if (matches.isEmpty()) {
      return;
    }
    Instant listed = Instant.now();
    assertThat(matches.size()).isOne();
    JsonNode summary = matches.get(0);
    JsonNode result = summary.path("result");
    if (!result.path("state").asString().equals("final")) {
      return;
    }
    assertThat(result.path("homeSets").isIntegralNumber()).isTrue();
    assertThat(result.path("awaySets").isIntegralNumber()).isTrue();
    assertThat(result.get("homeSets").asInt()).isEqualTo(pool.equals(SECOND_GROUP) ? 0 : 3);
    assertThat(result.get("awaySets").asInt()).isEqualTo(pool.equals(SECOND_GROUP) ? 3 : 0);
    events.putIfAbsent(
        label + " supplier observed", Instant.parse(result.get("observedAt").asString()));
    events.putIfAbsent(label + " public result", listed);

    String body =
        reads
            .get()
            .uri("/matches/{id}", summary.get("id").asString())
            .retrieve()
            .body(String.class);
    JsonNode match = json.readTree(body);
    Instant sampled = Instant.now();
    JsonNode sets = match.at("/sets/items");
    if (!sets.isMissingNode()) {
      assertThat(
              sets.valueStream()
                  .map(set -> set.get("home").asInt() + "-" + set.get("away").asInt())
                  .toList())
          .containsExactlyElementsOf(
              pool.equals(SECOND_GROUP)
                  ? List.of("22-25", "18-25", "16-25")
                  : List.of("25-22", "25-18", "25-16"));
      events.putIfAbsent(label + " public sets", sampled);
    }
  }

  private static JsonNode list(RestClient reads, JsonMapper json, UUID pool) {
    String body =
        reads
            .get()
            .uri("/matches?poolId={pool}&category=completed&timeZone=Europe/Paris", pool)
            .retrieve()
            .body(String.class);
    return json.readTree(body).at("/days/0/pools/0/matches");
  }

  private void reply(HttpExchange exchange) throws IOException {
    try (exchange) {
      exchange.getRequestBody().readAllBytes();
      String request = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
      requests.add(request);
      mark(request);
      String text =
          switch (request) {
            case "GET /catalogue" ->
                """
            <div id="menu">Compétitions
              <input name="saison" value="2026/2027">
              <a href="/candidate/vbspo_calendrier.php?saison=2026/2027&amp;codent=ABCCS&amp;poule=BAD">Pool BAD</a>
            </div>
            """;
            case "GET /routine/" + CALENDAR -> {
              mark("routine held");
              try {
                Thread.sleep(HOLD);
              } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("Controlled provider interrupted", stopped);
              }
              mark("routine released");
              yield fixture("calendar.html");
            }
            case "POST /routine/" + EXPORT -> fixture("calendar.csv");
            case "GET /shared/" + CALENDAR -> fixture("latency-round.html");
            case "POST /shared/" + EXPORT -> fixture("latency-round.csv");
            default -> throw new IOException("Unexpected controlled FFVB request");
          };
      byte[] body = text.getBytes(StandardCharsets.ISO_8859_1);
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
    }
  }

  private void mark(String event) {
    events.putIfAbsent(event, Instant.now());
  }

  private static void seed(CollectorSportingRuntime runtime, URI origin) throws Exception {
    try (var migration =
        DriverManager.getConnection(
            System.getProperty("qualification.database-url"),
            System.getProperty("qualification.migration-user"),
            System.getProperty("qualification.migration-password"))) {
      ScriptUtils.executeSqlScript(migration, new ClassPathResource("collector-sporting.sql"));
    }
    runtime.sql.update(
        "UPDATE collection_source_binding SET organizer_reference='ABCCS', accepted_url=?",
        origin.resolve("/catalogue").toString());
    runtime.sql.update("UPDATE sporting_pack SET organizer_reference='ABCCS'");
    runtime.sql.update(
        """
        UPDATE sporting_pool SET organizer_reference='ABCCS', reference='TST', calendar_url=?
        """,
        origin.resolve("/routine/" + CALENDAR + "?calend=COMPLET").toString());
    for (UUID group : List.of(FIRST_GROUP, SECOND_GROUP)) {
      String reference = group.equals(FIRST_GROUP) ? "A" : "B";
      runtime.sql.update(
          """
          INSERT INTO sporting_pool (
            id, season_id, pack_id, provider, organizer_reference, competition_reference, reference,
            tour_reference, group_reference, source_name, division_id, format, gender,
            setting_division_id, setting_format, setting_gender, calendar_url
          )
          SELECT ?, season_id, pack_id, provider, organizer_reference, 'TEST', ?, '02', ?,
            'Synthetic round group', division_id, format, gender, setting_division_id,
            setting_format, setting_gender, ?
          FROM sporting_pool WHERE id=?
          """,
          group,
          reference,
          reference,
          origin.resolve("/shared/" + CALENDAR + "?calend=COMPLET").toString(),
          ROUTINE_POOL);
    }
  }

  private static String fixture(String name) throws IOException {
    return new ClassPathResource("acquisition/ffvb/" + name)
        .getContentAsString(StandardCharsets.UTF_8);
  }
}
