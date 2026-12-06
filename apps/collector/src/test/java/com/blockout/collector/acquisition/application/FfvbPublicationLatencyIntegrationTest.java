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
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openapitools.jackson.nullable.JsonNullable;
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
  private static final UUID SHARES_HELD = UUID.fromString("00000000-0000-4000-8000-000000000200");
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000197");
  private static final Map<UUID, String> LABELS =
      Map.of(ROUTINE_POOL, "routine", FIRST_GROUP, "group-a", SECOND_GROUP, "group-b");
  private static final String CALENDAR = "vbspo_calendrier.php";
  private static final String EXPORT = "vbspo_calendrier_export.php";
  private static final Duration HOLD = Duration.ofSeconds(3);
  private static final Duration WAIT = Duration.ofSeconds(20);

  private final Map<String, Instant> events = new ConcurrentHashMap<>();
  private final ConcurrentLinkedQueue<String> requests = new ConcurrentLinkedQueue<>();
  private final CountDownLatch routineHeld = new CountDownLatch(1);
  private final ZonedDateTime kickoff = reliableKickoff();
  private final int seasonYear = kickoff.getYear() - (kickoff.getMonthValue() < 7 ? 1 : 0);
  private final String season = seasonYear + "/" + (seasonYear + 1);

  @ParameterizedTest(name = "held publication has a fast calendar: {0}")
  @ValueSource(booleans = {false, true})
  void publishesIndependentResultsWhileAnotherPublicationIsHeld(boolean heldIsFast)
      throws Exception {
    runWithPeer(heldIsFast, false);
  }

  @Test
  void admitsNewlyEligibleGroupsInTheNextPeriodicTick() throws Exception {
    runWithPeer(false, true);
  }

  private void runWithPeer(boolean heldIsFast, boolean nextTick) throws Exception {
    var peer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    try (var peerThreads = Executors.newVirtualThreadPerTaskExecutor()) {
      peer.setExecutor(peerThreads);
      peer.createContext("/", exchange -> reply(exchange, nextTick));
      peer.start();
      try {
        runTick(
            URI.create("http://127.0.0.1:" + peer.getAddress().getPort()), heldIsFast, nextTick);
      } finally {
        peer.stop(0);
      }
    }
  }

  private void runTick(URI origin, boolean heldIsFast, boolean nextTick) throws Exception {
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
      if (nextTick) {
        seedLateScopes(runtime);
      }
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
      if (heldIsFast) {
        seedReliableStart(lifecycle, sporting);
        events.clear();
      }
      Runnable tick =
          competitionTick(passages, http, backend, sporting, lifecycle, meters, activity);
      var factory = new JdkClientHttpRequestFactory();
      factory.setReadTimeout(Duration.ofSeconds(3));
      var reads = RestClient.builder().baseUrl(runtime.baseUrl()).requestFactory(factory).build();
      var json = api.getJsonMapper();
      for (UUID pool : nextTick ? List.of(ROUTINE_POOL) : LABELS.keySet()) {
        assertThat(list(reads, json, pool)).isEmpty();
      }

      mark("due tick");
      tick.run();
      if (nextTick) {
        assertThat(routineHeld.await(WAIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        assertThat(
                runtime.sql.queryForList(
                    """
                    SELECT target.scope_id FROM collection_control AS control
                    JOIN collection_target AS target ON target.cycle_id=control.current_cycle_id
                    WHERE control.id=? AND target.kind='CALENDAR'
                    """,
                    UUID.class,
                    CONTROL))
            .containsExactly(ROUTINE_POOL);
        runtime.sql.update(
            "UPDATE sporting_pool SET catalog_eligible=TRUE WHERE id IN (?,?,?)",
            FIRST_GROUP,
            SECOND_GROUP,
            SHARES_HELD);
        mark("next tick");
        tick.run();
        await()
            .pollInterval(Duration.ofMillis(100))
            .atMost(WAIT)
            .until(
                () -> {
                  sample(reads, json, FIRST_GROUP);
                  sample(reads, json, SECOND_GROUP);
                  return events.containsKey("routine released") || bothGroupsHavePoints();
                });
        assertThat(bothGroupsHavePoints())
            .as(
                "The next callback collected both newly eligible groups while A was held, requests %s",
                requests)
            .isTrue();
        assertThat(
                runtime.sql.queryForList(
                    """
                    SELECT target.scope_id FROM collection_control AS control
                    JOIN collection_target AS target ON target.cycle_id=control.current_fast_cycle_id
                    WHERE control.id=? AND target.kind='CALENDAR'
                    """,
                    UUID.class,
                    CONTROL))
            .containsExactlyInAnyOrder(FIRST_GROUP, SECOND_GROUP);
      }
      await()
          .pollInSameThread()
          .pollInterval(Duration.ofMillis(100))
          .atMost(WAIT)
          .until(
              () -> {
                sample(reads, json, ROUTINE_POOL);
                sample(reads, json, FIRST_GROUP);
                sample(reads, json, SECOND_GROUP);
                return (nextTick
                        ? primaryCompleted(runtime)
                        : events.containsKey("passage completed"))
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
      assertThat(
              runtime.sql.queryForObject(
                  """
                  SELECT target.fast_window_ends_at IS NOT NULL
                  FROM collection_target AS target
                  JOIN collection_control AS control ON target.cycle_id = control.current_cycle_id
                  WHERE control.id=? AND target.kind='CALENDAR' AND target.scope_id=?
                  """,
                  Boolean.class,
                  CONTROL,
                  ROUTINE_POOL))
          .isEqualTo(heldIsFast);
      assertThat(
              runtime.sql.queryForList(
                  """
                  SELECT read_ordinal FROM collection_result
                  WHERE scope_id IN (?, ?) AND stage='CALENDAR' AND phase='ACQUISITION'
                  GROUP BY cycle_order, read_ordinal HAVING count(*)=2
                  """,
                  Long.class,
                  FIRST_GROUP,
                  SECOND_GROUP))
          .hasSize(1);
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
                      "FFVB qualification +{} ms {}",
                      Duration.between(start, event.getValue()).toMillis(),
                      event.getKey()));
      Instant release = events.get("routine released");
      for (String label : List.of("group-a", "group-b")) {
        log.info(
            "FFVB qualification {} before release: total={}, sets={}",
            label,
            events.get(label + " public result").isBefore(release),
            events.get(label + " public sets").isBefore(release));
      }
      log.info(
          "FFVB qualification held fast={}, physical exchanges={}", heldIsFast, requests.size());
      if (!nextTick) {
        assertThat(events.get("passage completed")).isAfter(release);
      }
      for (String label : List.of("group-a", "group-b")) {
        assertThat(events.get(label + " public result"))
            .as("%s public result while the independent response is held", label)
            .isAfterOrEqualTo(events.get("routine held"))
            .isBefore(release);
        assertThat(events.get(label + " public sets"))
            .as("%s public points while the independent response is held", label)
            .isAfterOrEqualTo(events.get("routine held"))
            .isBefore(release);
      }
    } finally {
      meters.close();
    }
  }

  private boolean bothGroupsHavePoints() {
    return events.containsKey("group-a public sets") && events.containsKey("group-b public sets");
  }

  private boolean primaryCompleted(CollectorSportingRuntime runtime) {
    return Boolean.TRUE.equals(
        runtime.sql.queryForObject(
            """
            SELECT cycle.completed_at IS NOT NULL AND cycle.interruption_reason IS NULL
            FROM collection_control AS control
            JOIN collection_cycle AS cycle ON cycle.id=control.current_cycle_id
            WHERE control.id=?
            """,
            Boolean.class,
            CONTROL));
  }

  private static ZonedDateTime reliableKickoff() {
    ZoneId zone = ZoneId.of("Europe/Paris");
    ZonedDateTime start =
        ZonedDateTime.now(zone).minusHours(2).truncatedTo(ChronoUnit.HOURS).plusMinutes(15);
    return zone.getRules().getValidOffsets(start.toLocalDateTime()).size() == 1
        ? start
        : start.toLocalDateTime().plusHours(1).atZone(zone);
  }

  private void seedReliableStart(CollectorLifecycle lifecycle, SportingBackend sporting) {
    var cycle =
        lifecycle.admit(CONTROL, null, lifecycle.work().controls().getFirst().revision(), null);
    var match =
        new SportingObservation.Match(
            "UPCOMING",
            new SportingObservation.Team("Home", null, "0019991", null),
            new SportingObservation.Team("Away", null, "0019992", null),
            SportingObservation.Facts.builder()
                .localDate(JsonNullable.of(kickoff.toLocalDate()))
                .localTime(JsonNullable.of(kickoff.format(DateTimeFormatter.ofPattern("HH:mm"))))
                .timeZone("Europe/Paris")
                .build(),
            null);
    assertThat(
            sporting
                .calendar(
                    ROUTINE_POOL,
                    new SportingObservation.Context(
                        cycle.getCycle().id(), cycle.nextReadOrdinal(), Instant.now(), null),
                    new SportingObservation.Calendar(true, List.of(match), List.of(), List.of()))
                .acceptedCount())
        .isEqualTo(1);
    lifecycle.complete(cycle, Instant.now());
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

  private void reply(HttpExchange exchange, boolean nextTick) throws IOException {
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
                """
                    .replace("2026/2027", season);
            case "GET /routine/" + CALENDAR -> {
              mark("routine held");
              routineHeld.countDown();
              try {
                Thread.sleep(nextTick ? Duration.ofSeconds(5) : HOLD);
              } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("Controlled provider interrupted", stopped);
              }
              mark("routine released");
              yield fixture("calendar.html");
            }
            case "POST /routine/" + EXPORT -> fixture("calendar.csv");
            case "GET /shared/" + CALENDAR -> {
              try {
                if (!routineHeld.await(WAIT.toSeconds(), TimeUnit.SECONDS)) {
                  throw new IOException("Controlled ordinary request did not arrive");
                }
              } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("Controlled provider interrupted", stopped);
              }
              yield fixture("latency-round.html");
            }
            case "POST /shared/" + EXPORT -> fixture("latency-round.csv");
            default -> throw new IOException("Unexpected controlled FFVB request");
          };
      byte[] body = text.getBytes(StandardCharsets.ISO_8859_1);
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
    }
  }

  private static void seedLateScopes(CollectorSportingRuntime runtime) {
    runtime.sql.update(
        """
        INSERT INTO sporting_pool (
          id, season_id, pack_id, provider, organizer_reference, competition_reference, reference,
          source_name, division_id, format, gender, setting_division_id, setting_format,
          setting_gender, calendar_url, catalog_eligible
        )
        SELECT ?, season_id, pack_id, provider, organizer_reference, competition_reference, 'HELD2',
          'Synthetic pool on held publication', division_id, format, gender, setting_division_id,
          setting_format, setting_gender, calendar_url, FALSE
        FROM sporting_pool WHERE id=?
        """,
        SHARES_HELD,
        ROUTINE_POOL);
    runtime.sql.update(
        "UPDATE sporting_pool SET catalog_eligible=FALSE WHERE id IN (?,?)",
        FIRST_GROUP,
        SECOND_GROUP);
  }

  private void mark(String event) {
    events.putIfAbsent(event, Instant.now());
  }

  private void seed(CollectorSportingRuntime runtime, URI origin) throws Exception {
    try (var migration =
        DriverManager.getConnection(
            System.getProperty("qualification.database-url"),
            System.getProperty("qualification.migration-user"),
            System.getProperty("qualification.migration-password"))) {
      ScriptUtils.executeSqlScript(migration, new ClassPathResource("collector-sporting.sql"));
    }
    runtime.sql.update("UPDATE sporting_season SET start_year=?, label=?", seasonYear, season);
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

  private String fixture(String name) throws IOException {
    return new ClassPathResource("acquisition/ffvb/" + name)
        .getContentAsString(StandardCharsets.UTF_8)
        .replace("2026/2027", season)
        .replace("01/10/26", kickoff.format(DateTimeFormatter.ofPattern("dd/MM/yy")))
        .replace("2026-10-01", kickoff.toLocalDate().toString());
  }
}
