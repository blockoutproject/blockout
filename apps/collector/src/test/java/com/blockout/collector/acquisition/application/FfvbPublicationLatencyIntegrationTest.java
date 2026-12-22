package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.FfvbCompetitionFixture.CONTROL;
import static com.blockout.collector.acquisition.application.FfvbCompetitionFixture.SOURCE;
import static com.blockout.collector.acquisition.application.FfvbCompetitionFixture.kickoffFacts;
import static com.blockout.collector.acquisition.application.FfvbCompetitionFixture.recentReliableKickoff;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.ingestion.IngestionTestClient;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Compares supplier observations, real ingestion and anonymous public reads across periodic ticks.
 */
@Slf4j
@EnabledIfSystemProperty(named = "blockout.qualify-collector-sporting", matches = "true")
@DisplayName("FFVB publication through scheduled ingestion and public match reads")
class FfvbPublicationLatencyIntegrationTest {
  private static final UUID ROUTINE_POOL = UUID.fromString("00000000-0000-4000-8000-000000000195");
  private static final UUID FIRST_GROUP = UUID.fromString("00000000-0000-4000-8000-000000000198");
  private static final UUID SECOND_GROUP = UUID.fromString("00000000-0000-4000-8000-000000000199");
  private static final UUID SHARES_HELD = UUID.fromString("00000000-0000-4000-8000-000000000201");
  private static final UUID LAST_ROUTINE_POOL =
      UUID.fromString("00000000-0000-4000-8000-000000000200");
  private static final Map<UUID, String> LABELS =
      Map.of(ROUTINE_POOL, "routine", FIRST_GROUP, "group-a", SECOND_GROUP, "group-b");
  private static final String CALENDAR = "vbspo_calendrier.php";
  private static final String EXPORT = "vbspo_calendrier_export.php";
  private static final String ROUTINE_PAGE = "GET /routine/" + CALENDAR;
  private static final String ROUTINE_EXPORT = "POST /routine/" + EXPORT;
  private static final String SHARED_PAGE = "GET /shared/" + CALENDAR;
  private static final String SHARED_EXPORT = "POST /shared/" + EXPORT;
  private static final Duration ROUTINE_DELAY = Duration.ofSeconds(3);
  private static final Duration WAIT = Duration.ofSeconds(20);

  private final Map<String, Instant> events = new ConcurrentHashMap<>();
  private final ConcurrentLinkedQueue<String> requests = new ConcurrentLinkedQueue<>();
  private final ConcurrentLinkedQueue<HttpStatusCode> admissionResponses =
      new ConcurrentLinkedQueue<>();
  private final ZonedDateTime kickoff = recentReliableKickoff();
  private final int seasonYear = FfvbCompetitionFixture.seasonStart(kickoff);
  private final String season = seasonYear + "/" + (seasonYear + 1);

  private final AtomicReference<Instant> providerNow = new AtomicReference<>();
  private final ArrayDeque<Future<?>> callbacks = new ArrayDeque<>();
  private final CountDownLatch routineHeld = new CountDownLatch(1);
  private final CountDownLatch releaseRoutine = new CountDownLatch(1);
  private final CountDownLatch sharedExportHeld = new CountDownLatch(1);
  private final CountDownLatch releaseSharedExport = new CountDownLatch(1);
  private volatile Instant pointsPublishedAt;
  private volatile URI catalogueRoundLink;

  private final ExecutorService peerThreads = Executors.newVirtualThreadPerTaskExecutor();
  private final ExecutorService passages = Executors.newVirtualThreadPerTaskExecutor();
  private final TaskExecutor workers = work -> callbacks.add(passages.submit(work));
  private final TaskScheduler timer = mock(TaskScheduler.class);
  private final Clock clock = Clock.systemUTC();

  @AutoClose private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  @AutoClose private final HttpClient publicHttp = HttpClient.newHttpClient();
  @AutoClose private CollectorSportingRuntime runtime;
  @AutoClose private FfvbCompetitionFixture competition;
  @AutoClose private IngestionTestClient transport;
  private HttpServer peer;
  private URI origin;
  private RestClient reads;
  private String routineUrl;
  private String sharedUrl;
  private volatile Duration routineDelay;

  @BeforeEach
  void startLocalPeers() throws Exception {
    peer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    peer.setExecutor(peerThreads);
    peer.createContext("/", this::reply);
    peer.start();
    origin = URI.create("http://127.0.0.1:" + peer.getAddress().getPort());
    routineUrl = origin.resolve("/routine/" + CALENDAR + "?calend=COMPLET").toString();
    sharedUrl = origin.resolve("/shared/" + CALENDAR + "?calend=COMPLET").toString();

    List<String> origins = List.of(origin.toString());
    AcquisitionProperties limits =
        new AcquisitionProperties(
            origins, origins, origins, WAIT, 16384, 0, 2, 1, null, null, WAIT, null, null, null,
            List.of(), null, null, null, null);
    runtime = new CollectorSportingRuntime();
    runtime.resetSportingDatabase();
    transport = runtime.connect(timedIngestion());
    transport.factory().setReadTimeout(WAIT);
    competition = new FfvbCompetitionFixture(transport, limits, meters);
    when(timer.getClock()).thenReturn(clock);

    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(publicHttp);
    factory.setReadTimeout(Duration.ofSeconds(3));
    reads = RestClient.builder().baseUrl(runtime.baseUrl()).requestFactory(factory).build();
  }

  @AfterEach
  void drainWorkersBeforeClosingPeers() {
    routineHeld.countDown();
    releaseRoutine.countDown();
    releaseSharedExport.countDown();
    passages.close();
    if (peer != null) {
      peer.stop(0);
    }
    peerThreads.close();
  }

  @Test
  @DisplayName("An accepted FFVB final publishes the off-cadence table from the same page")
  void publishesStandingsFromCalendarOnlyRead() {
    // Given
    routineDelay = Duration.ZERO;
    providerNow.set(clock.instant());
    seedRoutinePool(offCadence(routineUrl));
    runtime.sql.update(
        "UPDATE sporting_pool SET standings_url = calendar_url WHERE id = ?", ROUTINE_POOL);
    runtime.sql.update(
        """
        INSERT INTO collection_result(control_id,scope_id,stage,phase,last_attempt_at,cycle_order,read_ordinal,outcome)
        VALUES (?,?,'STANDINGS','ACQUISITION',now(),0,1,'SUCCESS')
        """,
        CONTROL,
        ROUTINE_POOL);
    competition.lifecycle.start();
    Runnable tick =
        competition.competitionTick(timer, Runnable::run, competition.http, clock, clock);

    // When
    tick.run();

    // Then
    assertThat(requests).containsExactly("GET /catalogue", ROUTINE_PAGE, ROUTINE_EXPORT);
    assertThat(sampleFinalResult(ROUTINE_POOL)).isTrue();
    assertThat(events).containsKey("routine public sets");
    JsonNode table =
        reads.get().uri("/pools/{id}/standings", ROUTINE_POOL).retrieve().body(JsonNode.class);
    assertThat(table.at("/rows/0/statistics/Points").asString()).isEqualTo("9");
    assertThat(Instant.parse(table.get("observedAt").asString()))
        .isBefore(events.get("routine supplier observed"));
    assertThat(
            runtime.sql.queryForList(
                """
        SELECT stage FROM collection_result
        WHERE scope_id = ? AND phase = 'INTEGRATION'
        ORDER BY last_attempt_at
        """,
                String.class,
                ROUTINE_POOL))
        .containsExactly("CALENDAR", "STANDINGS");
  }

  @ParameterizedTest(name = "Held calendar in fast window - {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("Two groups publish their totals and points before an independent page returns")
  void publishesIndependentResultsWhileAnotherPublicationIsHeld(boolean heldIsFast)
      throws Exception {
    // Given
    routineDelay = ROUTINE_DELAY;
    seedCurrentSeasonPublications();
    competition.lifecycle.start();
    if (heldIsFast) {
      competition.seedKickoff(
          ROUTINE_POOL,
          new SportingObservation.Match(
              "UPCOMING",
              new SportingObservation.Team("Home", null, "0019991", null),
              new SportingObservation.Team("Away", null, "0019992", null),
              kickoffFacts(kickoff),
              null));
      events.clear();
    }
    Runnable tick = competition.competitionTick(timer, workers, competition.http, clock, clock);
    assertNoCompletedMatches(ROUTINE_POOL);

    // When
    mark("due tick");
    tick.run();

    // Then
    awaitPublicResults();
    assertThat(events.get("passage completed")).isAfter(events.get("routine released"));
    assertSharedPublication(heldIsFast);
  }

  @Test
  @DisplayName("The next tick admits newly eligible groups but excludes the held publication")
  void admitsNewlyEligibleGroupsInTheNextPeriodicTick() throws Exception {
    // Given
    routineDelay = Duration.ofSeconds(5);
    seedCurrentSeasonPublications();
    seedLateScopes();
    competition.lifecycle.start();
    Runnable tick = competition.competitionTick(timer, workers, competition.http, clock, clock);
    assertThat(list(ROUTINE_POOL)).isEmpty();
    mark("due tick");
    tick.run();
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

    // When
    runtime.sql.update(
        "UPDATE sporting_pool SET catalog_eligible=TRUE WHERE id IN (?,?,?)",
        FIRST_GROUP,
        SECOND_GROUP,
        SHARES_HELD);
    mark("next tick");
    tick.run();

    // Then
    await()
        .pollInterval(Duration.ofMillis(100))
        .atMost(WAIT)
        .until(
            () -> {
              sampleFinalResult(FIRST_GROUP);
              sampleFinalResult(SECOND_GROUP);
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

    awaitPublicResults();
    assertThat(runtime.completedPassages(CONTROL)).hasSize(2);
    assertSharedPublication(false);
  }

  private void assertNoCompletedMatches(UUID ordinaryPool) {
    for (UUID pool : List.of(ordinaryPool, FIRST_GROUP, SECOND_GROUP)) {
      assertThat(list(pool)).isEmpty();
    }
  }

  /** Each asynchronous tick in these single-control cases must submit one live worker. */
  private void awaitPassage() throws Exception {
    callbacks.remove().get(WAIT.toSeconds(), TimeUnit.SECONDS);
  }

  private void awaitPublicResults() throws Exception {
    await()
        .pollInSameThread()
        .pollInterval(Duration.ofMillis(100))
        .atMost(WAIT)
        .until(
            () -> {
              for (UUID pool : List.of(ROUTINE_POOL, FIRST_GROUP, SECOND_GROUP)) {
                if (!events.containsKey(LABELS.get(pool) + " public sets")) {
                  sampleFinalResult(pool);
                }
              }
              return bothGroupsHavePoints() && events.containsKey("routine public sets");
            });
    while (!callbacks.isEmpty()) {
      awaitPassage();
    }
  }

  private void assertSharedPublication(boolean heldIsFast) {
    assertThat(requests)
        .containsExactlyInAnyOrder(
            "GET /catalogue", ROUTINE_PAGE, ROUTINE_EXPORT, SHARED_PAGE, SHARED_EXPORT);
    assertThat(competition.physicalExchanges()).isEqualTo(requests.size());
    assertThat(events.get("group-a supplier observed"))
        .isNotNull()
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
    assertThat(events.get("admission acknowledged")).isBeforeOrEqualTo(events.get("routine held"));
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
    log.info("FFVB qualification held fast={}, physical exchanges={}", heldIsFast, requests.size());
    for (String label : List.of("group-a", "group-b")) {
      log.info(
          "FFVB qualification {} before release: total={}, sets={}",
          label,
          events.get(label + " public result").isBefore(release),
          events.get(label + " public sets").isBefore(release));
      assertThat(events.get(label + " public result"))
          .as("%s public result while the independent response is held", label)
          .isAfterOrEqualTo(events.get("routine held"))
          .isBefore(release);
      assertThat(events.get(label + " public sets"))
          .as("%s public points while the independent response is held", label)
          .isAfterOrEqualTo(events.get("routine held"))
          .isBefore(release);
    }
  }

  /** Compresses two hourly returns of one slot while the packaged backend keeps its wall clock. */
  @Test
  @DisplayName("One worker serves both seasons on successive returns of their shared slot")
  void servesBothSeasonsAtTheSameFfvbPhaseWithOneWorker() {
    // Given
    seedRoutinePool(routineUrl);
    UUID secondControl = UUID.fromString("00000000-0000-4000-8000-000000000209");
    UUID secondSeason = UUID.fromString("00000000-0000-4000-8000-000000000210");
    UUID secondSource = UUID.fromString("00000000-0000-4000-8000-000000000211");
    UUID secondPack = UUID.fromString("00000000-0000-4000-8000-000000000212");
    UUID secondPool = UUID.fromString("00000000-0000-4000-8000-000000000213");
    UUID firstSeason =
        runtime.sql.queryForObject(
            "SELECT season_id FROM collection_control WHERE id=?", UUID.class, CONTROL);
    runtime.sql.update(
        "UPDATE sporting_season SET start_year=2018,label='2018/2019' WHERE id=?", firstSeason);
    runtime.sql.update(
        "INSERT INTO sporting_season(id,start_year,label,collection_state) VALUES (?,2017,'2017/2018','ACTIVE')",
        secondSeason);
    runtime.sql.update(
        "INSERT INTO sporting_pack(id,season_id,provider,organizer_reference,reference) VALUES (?,?,'FFVB','ABCCS','PACK')",
        secondPack,
        secondSeason);
    runtime.sql.update(
        """
        INSERT INTO sporting_pool(id,season_id,pack_id,provider,organizer_reference,competition_reference,
          reference,source_name,division_id,format,gender,setting_division_id,setting_format,setting_gender)
        SELECT ?,?,?,provider,organizer_reference,competition_reference,reference,source_name,
          division_id,format,gender,setting_division_id,setting_format,setting_gender FROM sporting_pool WHERE id=?
        """,
        secondPool,
        secondSeason,
        secondPack,
        ROUTINE_POOL);
    runtime.sql.update(
        """
        INSERT INTO collection_source_binding(id,season_id,provider,organizer_reference,accepted_url,
          validation_state,locked,launched)
        SELECT ?,?,provider,organizer_reference,accepted_url,validation_state,locked,launched
        FROM collection_source_binding WHERE id=?
        """,
        secondSource,
        secondSeason,
        SOURCE);
    runtime.sql.update(
        "INSERT INTO collection_control(id,season_id,family,enabled) VALUES (?,?,'FFVB',TRUE)",
        secondControl,
        secondSeason);

    // Stay in a single real backend five-minute opportunity across both short passages.
    await()
        .atMost(Duration.ofSeconds(46))
        .until(() -> Math.floorMod(Instant.now().getEpochSecond(), 300) < 255);
    Instant now = Instant.now();
    int slot = Math.floorMod(Math.floorDiv(now.getEpochSecond(), 300), 12);
    int phase = slot % 6;
    String firstUrl = phasedUrl(origin + "/first/" + CALENDAR + "?calend=COMPLET", phase);
    String secondUrl = phasedUrl(origin + "/second/" + CALENDAR + "?calend=COMPLET", phase);
    runtime.sql.update(
        "UPDATE sporting_pool SET calendar_url=? WHERE id=?", firstUrl, ROUTINE_POOL);
    runtime.sql.update("UPDATE sporting_pool SET calendar_url=? WHERE id=?", secondUrl, secondPool);
    List<UUID> controls = List.of(CONTROL, secondControl);
    List<UUID> seasons = List.of(firstSeason, secondSeason);
    List<UUID> pools = List.of(ROUTINE_POOL, secondPool);
    List<UUID> sources = List.of(SOURCE, secondSource);
    for (int i = 0; i < controls.size(); i++) {
      runtime.sql.update(
          """
          INSERT INTO collection_result(control_id,scope_id,stage,phase,last_attempt_at,cycle_order,read_ordinal,outcome)
          VALUES (?,?,'CALENDAR','ACQUISITION',?,0,1,'SUCCESS'),(?,?,'DISCOVERY','ACQUISITION',?,0,1,'SUCCESS')
          """,
          controls.get(i),
          pools.get(i),
          Timestamp.from(now.minus(Duration.ofHours(1))),
          controls.get(i),
          sources.get(i),
          Timestamp.from(now));
    }

    // Register after waiting for the real slot so the test starts with both controls in place.
    competition.lifecycle.start();
    Clock slotClock = mock(Clock.class);
    when(slotClock.instant()).thenReturn(now, now.plus(Duration.ofHours(1)));
    AtomicReference<CompletableFuture<Void>> gate = new AtomicReference<CompletableFuture<Void>>();
    ThreadPoolTaskExecutor worker = new ThreadPoolTaskExecutor();
    worker.setCorePoolSize(1);
    worker.setMaxPoolSize(1);
    worker.setQueueCapacity(0);
    worker.setTaskDecorator(
        task -> {
          CompletableFuture<Void> submitted = gate.get();
          return () -> {
            submitted.orTimeout(WAIT.toSeconds(), TimeUnit.SECONDS).join();
            task.run();
          };
        });
    worker.initialize();
    Logger logger = (Logger) LoggerFactory.getLogger(AcquisitionScheduler.class);
    ListAppender<ILoggingEvent> saturation = new ListAppender<ILoggingEvent>();
    saturation.start();
    logger.addAppender(saturation);
    try {
      when(timer.getClock()).thenReturn(slotClock);
      Runnable tick = competition.competitionTick(timer, worker, competition.http, clock, clock);
      for (int round = 0; round < controls.size(); round++) {
        int deferred = 1 - round;
        gate.set(new CompletableFuture<>());
        try {
          // When
          tick.run();

          // Then
          assertThat(saturation.list)
              .filteredOn(
                  event ->
                      !event.getKeyValuePairs().contains(new KeyValuePair("outcome", "observed")))
              .singleElement()
              .satisfies(
                  event ->
                      assertThat(event.getKeyValuePairs())
                          .contains(
                              new KeyValuePair("outcome", "saturated"),
                              new KeyValuePair("collection_tick", "competition"),
                              new KeyValuePair("scope", controls.get(deferred)),
                              new KeyValuePair("collection_slot", slot),
                              new KeyValuePair("collection_deferred_count", 1),
                              new KeyValuePair("collection_control", controls.get(deferred)),
                              new KeyValuePair("collection_season", seasons.get(deferred))));
        } finally {
          gate.get().complete(null);
        }
        long completed = round + 1L;
        await()
            .atMost(WAIT)
            .until(() -> worker.getThreadPoolExecutor().getCompletedTaskCount() >= completed);
        assertThat(requests)
            .containsExactly(
                "GET /" + (round == 0 ? "first" : "second") + "/" + CALENDAR,
                "POST /" + (round == 0 ? "first" : "second") + "/" + EXPORT);
        assertThat(
                runtime.sql.queryForObject(
                    """
            SELECT count(*) FROM collection_control c JOIN collection_cycle cy ON cy.id=c.current_cycle_id
            JOIN collection_target t ON t.cycle_id=cy.id JOIN collection_result r ON r.control_id=c.id AND r.scope_id=t.scope_id
            WHERE c.id=? AND t.scope_id=? AND t.kind='CALENDAR' AND t.fast_window_ends_at IS NULL
              AND cy.completed_at IS NOT NULL AND cy.interruption_reason IS NULL
              AND r.cycle_order=cy.cycle_order AND r.phase='INTEGRATION' AND r.stage='CALENDAR' AND r.outcome='SUCCESS'
            """,
                    Integer.class,
                    controls.get(round),
                    pools.get(round)))
            .isOne();
        if (round == 0) {
          // Represent that first season's prior attempt at the next return of the same slot.
          runtime.sql.update(
              "UPDATE collection_result SET last_attempt_at=? WHERE control_id=? AND scope_id=? AND phase='ACQUISITION'",
              Timestamp.from(now.minus(Duration.ofHours(1))),
              CONTROL,
              ROUTINE_POOL);
        }
        requests.clear();
        saturation.list.clear();
      }
    } finally {
      logger.detachAppender(saturation);
      saturation.stop();
      worker.shutdown();
    }
  }

  private String samePhasePage(HttpExchange exchange) throws IOException {
    String path = exchange.getRequestURI().getPath();
    int year = path.startsWith("/first/") ? 2018 : 2017;
    String file = path.endsWith(CALENDAR) ? "calendar.html" : "calendar.csv";
    return FfvbCompetitionFixture.fixture(file)
        .replace("2026", String.valueOf(year))
        .replace("2027", String.valueOf(year + 1))
        .replace("/26", "/" + (year % 100));
  }

  private boolean bothGroupsHavePoints() {
    return events.containsKey("group-a public sets") && events.containsKey("group-b public sets");
  }

  @Nested
  @DisplayName("Set points published three minutes after the totals")
  class DelayedPoints {
    private final Clock observations = mock(Clock.class);

    @BeforeEach
    void controlObservationTimes() {
      when(observations.instant()).thenAnswer(call -> providerNow.get());
    }

    @Test
    @DisplayName("An ordinary read precedes the single shared follow-up for missing points")
    void revisitsSharedPublicationForDelayedSetPoints() {
      // Given
      Instant totalPublishedAt = publishTotals(Duration.ofMinutes(7));
      seedRoutinePool(null);
      seedGroups(offCadence(sharedUrl));
      routineDelay = ROUTINE_DELAY;
      competition.lifecycle.start();
      Runnable tick =
          competition.competitionTick(timer, Runnable::run, competition.http, clock, observations);
      assertNoCompletedMatches(ROUTINE_POOL);
      tick.run();
      assertInitialTotals();
      assertThat(advanceToNextOpportunity(totalPublishedAt))
          .isBetween(Duration.ofMinutes(5), Duration.ofMinutes(14));
      runtime.sql.update(
          "UPDATE sporting_pool SET calendar_url = ? WHERE id = ?", routineUrl, ROUTINE_POOL);
      requests.clear();

      // When
      tick.run();

      // Then
      assertThat(sportingRequests())
          .containsExactly(ROUTINE_PAGE, ROUTINE_EXPORT, SHARED_PAGE, SHARED_EXPORT);
      for (UUID pool : LABELS.keySet()) {
        sampleFinalResult(pool);
        String label = LABELS.get(pool);
        assertThat(events).containsKeys(label + " public result", label + " public sets");
      }

      requests.clear();
      tick.run();
      assertThat(requests).doesNotContain(SHARED_PAGE, SHARED_EXPORT);
    }

    @Test
    @DisplayName(
        "Discovery reuses the group page and defers its export until the ordinary score is public")
    void publishesOrdinaryScoreBeforeSupplementalExportReusedFromDiscovery() throws Exception {
      // Given
      Instant totalPublishedAt = publishTotals(Duration.ofMinutes(7));
      String roundUrl =
          offCadence(
              origin
                  + "/shared/"
                  + CALENDAR
                  + "?saison=2026/2027&codent=ABCCS&division=TEST&tour=02&calend=COMPLET");
      seedRoutinePool(null);
      seedGroups(roundUrl);
      routineDelay = ROUTINE_DELAY;
      competition.lifecycle.start();
      Runnable tick =
          competition.competitionTick(
              timer, workers, roundDiscoveryPages(competition.http, origin), clock, observations);
      assertNoCompletedMatches(ROUTINE_POOL);
      tick.run();
      awaitPassage();
      assertInitialTotals();
      assertThat(advanceToNextOpportunity(totalPublishedAt))
          .isBetween(Duration.ofMinutes(5), Duration.ofMinutes(14));
      runtime.sql.update(
          "UPDATE sporting_pool SET calendar_url = ? WHERE id = ?", routineUrl, ROUTINE_POOL);
      assertThat(list(ROUTINE_POOL)).isEmpty();
      catalogueRoundLink =
          URI.create(
              "https://www.ffvbbeach.org/ffvbapp/resu/"
                  + CALENDAR
                  + "?"
                  + URI.create(roundUrl).getRawQuery());
      runtime.sql.update(
          "DELETE FROM collection_result WHERE scope_id = ? AND stage = 'DISCOVERY'", SOURCE);
      requests.clear();

      // When
      tick.run();

      // Then
      try {
        assertThat(sharedExportHeld.await(WAIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        assertThat(
                runtime.sql.queryForList(
                    """
                    SELECT target.points_follow_up FROM collection_target AS target
                    JOIN collection_cycle AS cycle ON cycle.id = target.cycle_id
                    WHERE cycle.completed_at IS NULL AND target.scope_id IN (?, ?)
                      AND target.kind = 'CALENDAR'
                    """,
                    Boolean.class,
                    FIRST_GROUP,
                    SECOND_GROUP))
            .containsExactly(true, true);
        sampleFinalResult(ROUTINE_POOL);
        assertThat(events).containsKey("routine public result");
        assertThat(events.get("routine supplier observed")).isAfter(pointsPublishedAt);
        assertPublicTotalsWithoutPoints();
        assertThat(requests)
            .containsExactly(
                "GET /catalogue", SHARED_PAGE, ROUTINE_PAGE, ROUTINE_EXPORT, SHARED_EXPORT);
      } finally {
        releaseSharedExport.countDown();
      }
      awaitPassage();
      assertPublicPoints();
      assertThat(requests)
          .containsExactly(
              "GET /catalogue", SHARED_PAGE, ROUTINE_PAGE, ROUTINE_EXPORT, SHARED_EXPORT);
      requests.clear();
      tick.run();
      awaitPassage();
      // A later regular discovery may reread the HTML without another sporting export.
      assertThat(requests).doesNotContain(SHARED_EXPORT);
    }

    /**
     * The published round link needs its native origin for parsing. All reads stay on the loopback
     * peer.
     */
    private static ProviderPages roundDiscoveryPages(ProviderHttpClient http, URI origin) {
      ProviderPages pages = mock(ProviderPages.class);
      when(pages.page(any(URI.class)))
          .thenAnswer(
              call -> {
                URI published = call.getArgument(0);
                URI local =
                    "www.ffvbbeach.org".equals(published.getHost())
                        ? origin.resolve("/shared/" + CALENDAR + "?" + published.getRawQuery())
                        : published;
                return http.page(local);
              });
      return pages;
    }

    private void assertInitialTotals() {
      assertThat(events).containsKey("passage completed");
      assertPublicTotalsWithoutPoints();
      assertEarlierPointsInFirstGroupOnly();
      assertThat(requests).containsExactly("GET /catalogue", SHARED_PAGE, SHARED_EXPORT);
    }

    private Duration advanceToNextOpportunity(Instant totalPublishedAt) {
      providerNow.set(pointsPublishedAt);
      assertPublicTotalsWithoutPoints();
      providerNow.set(clock.instant());
      return Duration.between(totalPublishedAt, providerNow.get());
    }

    @ParameterizedTest(name = "Total observed {0} minutes ago - waits for release - {1}")
    @CsvSource({"7, false", "17, true"})
    @DisplayName(
        "A shared points read uses the normal window or the single opportunity after release")
    void revisitsSharedPublicationDuringOrAfterAnIndependentRead(
        int minutesAgo, boolean afterRelease) throws Exception {
      // Given
      Instant totalPublishedAt = publishTotals(Duration.ofMinutes(minutesAgo));
      seedRoutinePool(routineUrl);
      seedGroups(offCadence(sharedUrl));
      // Let the two groups finish their shared export before the independent routine page can
      // reply.
      runtime.sql.update(
          "UPDATE sporting_pool SET id = ? WHERE id = ?", LAST_ROUTINE_POOL, ROUTINE_POOL);
      competition.lifecycle.start();
      Runnable tick =
          competition.competitionTick(timer, workers, competition.http, clock, observations);
      assertNoCompletedMatches(LAST_ROUTINE_POOL);
      List<String> initialRequests = List.of(SHARED_PAGE, SHARED_EXPORT, ROUTINE_PAGE);
      Future<?> primary;
      try {
        tick.run();
        primary = callbacks.remove();
        assertThat(routineHeld.await(WAIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        await()
            .atMost(WAIT)
            .untilAsserted(
                () -> {
                  assertPublicTotalsWithoutPoints();
                  assertThat(
                          runtime.sql.queryForObject(
                              """
                              SELECT count(*) FROM collection_result WHERE scope_id IN (?, ?)
                                AND stage = 'CALENDAR' AND phase = 'INTEGRATION'
                              """,
                              Integer.class,
                              FIRST_GROUP,
                              SECOND_GROUP))
                      .isEqualTo(2);
                });
        assertEarlierPointsInFirstGroupOnly();
        assertThat(sportingRequests()).containsExactlyInAnyOrderElementsOf(initialRequests);

        // Move only the running cycle's start to the compressed supplier timeline.
        assertThat(
                runtime.sql.update(
                    "UPDATE collection_cycle SET started_at = ? WHERE completed_at IS NULL",
                    Timestamp.from(totalPublishedAt.minusSeconds(1))))
            .isOne();
        Duration age = advanceToNextOpportunity(totalPublishedAt);

        // When
        tick.run();
        awaitPassage();

        // Then
        assertThat(admissionResponses)
            .containsExactly(
                HttpStatus.CREATED, afterRelease ? HttpStatus.CONFLICT : HttpStatus.CREATED);
        if (afterRelease) {
          assertThat(age).isBetween(Duration.ofMinutes(15), Duration.ofMinutes(29));
          assertPublicTotalsWithoutPoints();
          assertThat(sportingRequests()).containsExactlyInAnyOrderElementsOf(initialRequests);
        } else {
          assertThat(age).isBetween(Duration.ofMinutes(5), Duration.ofMinutes(14));
          assertPublicPoints();
          assertThat(sportingRequests()).hasSize(5).endsWith(SHARED_PAGE, SHARED_EXPORT);
        }
        assertThat(events).doesNotContainKey("routine released");
      } finally {
        releaseRoutine.countDown();
      }

      primary.get(WAIT.toSeconds(), TimeUnit.SECONDS);
      assertThat(runtime.completedPassages(CONTROL)).hasSize(afterRelease ? 1 : 2);
      assertThat(list(LAST_ROUTINE_POOL).at("/0/result/homeSets").asInt()).isEqualTo(3);
      if (afterRelease) {
        assertThat(sportingRequests()).hasSize(4).endsWith(ROUTINE_EXPORT);
        tick.run();
        awaitPassage();
        assertPublicPoints();
        assertThat(sportingRequests())
            .hasSize(6)
            .endsWith(ROUTINE_EXPORT, SHARED_PAGE, SHARED_EXPORT);
      } else {
        assertThat(sportingRequests())
            .hasSize(6)
            .endsWith(SHARED_PAGE, SHARED_EXPORT, ROUTINE_EXPORT);
      }

      tick.run();
      awaitPassage();
      assertThat(sportingRequests()).hasSize(6);
    }

    private List<String> sportingRequests() {
      return requests.stream().filter(request -> !request.equals("GET /catalogue")).toList();
    }

    private void assertPublicPoints() {
      for (UUID group : List.of(FIRST_GROUP, SECOND_GROUP)) {
        sampleFinalResult(group);
        assertThat(events).containsKey(LABELS.get(group) + " public sets");
      }
    }

    private Instant publishTotals(Duration beforeTick) {
      // Keep the packaged backend's clock and only advance the controlled supplier profile.
      Instant totalPublishedAt = clock.instant().minus(beforeTick);
      pointsPublishedAt = totalPublishedAt.plus(Duration.ofMinutes(3));
      providerNow.set(totalPublishedAt);
      return totalPublishedAt;
    }

    private void assertPublicTotalsWithoutPoints() {
      for (UUID group : List.of(FIRST_GROUP, SECOND_GROUP)) {
        assertThat(sampleFinalResult(group)).as("Public total for %s", LABELS.get(group)).isTrue();
        assertThat(events).doesNotContainKey(LABELS.get(group) + " public sets");
      }
    }

    private void assertEarlierPointsInFirstGroupOnly() {
      assertThat(
              runtime.sql.queryForList(
                  "SELECT reference FROM sporting_match WHERE pool_id IN (?, ?) AND sets_available",
                  String.class,
                  FIRST_GROUP,
                  SECOND_GROUP))
          .containsExactly("ONE002");
    }
  }

  private static String offCadence(String url) {
    // Three phases away so a boundary crossing cannot make this an ordinary 30-minute read.
    int phase = Math.floorMod(Math.floorDiv(Instant.now().getEpochSecond(), 300) + 3, 6);
    return phasedUrl(url, phase);
  }

  /**
   * Picks a loopback reference for a specific slot. Actual eligibility comes from backend
   * admission.
   */
  private static String phasedUrl(String url, int phase) {
    return IntStream.range(0, 100)
        .mapToObj(index -> url + "&controlled=" + index)
        .filter(candidate -> Math.floorMod(candidate.hashCode(), 6) == phase)
        .findFirst()
        .orElseThrow();
  }

  private ClientHttpRequestInterceptor timedIngestion() {
    return (request, body, execution) -> {
      String path = request.getURI().getPath();
      String operation = null;
      boolean admission = path.equals("/ingestion/collection-cycles");
      if (admission) {
        operation = "admission";
      } else {
        for (Map.Entry<UUID, String> scope : LABELS.entrySet()) {
          if (path.equals("/ingestion/pools/" + scope.getKey() + "/calendar-observations")) {
            operation = scope.getValue() + " sporting";
            break;
          }
        }
      }
      if (operation != null) {
        mark(operation + " sent");
      }
      ClientHttpResponse response = execution.execute(request, body);
      HttpStatusCode status = response.getStatusCode();
      if (admission) {
        admissionResponses.add(status);
      }
      if (status.is2xxSuccessful()) {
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

  /** Reports current availability while keeping the first public timestamps for latency checks. */
  private boolean sampleFinalResult(UUID pool) {
    String label = LABELS.get(pool);
    JsonNode matches = list(pool);
    if (matches.isEmpty()) {
      return false;
    }
    Instant listed = Instant.now();
    assertThat(matches.size()).isOne();
    JsonNode summary = matches.get(0);
    JsonNode result = summary.path("result");
    if (!result.path("state").asString().equals("final")) {
      return false;
    }
    assertThat(result.path("homeSets").isIntegralNumber()).isTrue();
    assertThat(result.path("awaySets").isIntegralNumber()).isTrue();
    assertThat(result.get("homeSets").asInt()).isEqualTo(pool.equals(SECOND_GROUP) ? 0 : 3);
    assertThat(result.get("awaySets").asInt()).isEqualTo(pool.equals(SECOND_GROUP) ? 3 : 0);
    events.putIfAbsent(
        label + " supplier observed", Instant.parse(result.get("observedAt").asString()));
    events.putIfAbsent(label + " public result", listed);

    JsonNode match =
        reads
            .get()
            .uri("/matches/{id}", summary.get("id").asString())
            .retrieve()
            .body(JsonNode.class);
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
    return true;
  }

  private JsonNode list(UUID pool) {
    return reads
        .get()
        .uri("/matches?poolId={pool}&category=completed&timeZone=Europe/Paris", pool)
        .retrieve()
        .body(JsonNode.class)
        .at("/days/0/pools/0/matches");
  }

  private void reply(HttpExchange exchange) throws IOException {
    try (exchange) {
      exchange.getRequestBody().readAllBytes();
      String request = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
      requests.add(request);
      mark(request);
      String text =
          switch (request) {
            case "GET /first/" + CALENDAR,
                "GET /second/" + CALENDAR,
                "POST /first/" + EXPORT,
                "POST /second/" + EXPORT ->
                samePhasePage(exchange);
            case "GET /catalogue" ->
                FfvbCompetitionFixture.catalogue(
                    providerNow.get() == null ? season : "2026/2027", catalogueRoundLink);
            case ROUTINE_PAGE -> {
              mark("routine held");
              routineHeld.countDown();
              try {
                if (routineDelay != null) {
                  // Both pace comparisons use the same fixed supplier response time.
                  Thread.sleep(routineDelay);
                } else if (!releaseRoutine.await(WAIT.toSeconds(), TimeUnit.SECONDS)) {
                  throw new IOException("Controlled provider release timed out");
                }
              } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("Controlled provider interrupted", stopped);
              }
              mark("routine released");
              yield fixture("calendar.html");
            }
            case ROUTINE_EXPORT -> fixture("calendar.csv");
            case SHARED_PAGE -> {
              if (providerNow.get() == null) {
                try {
                  if (!routineHeld.await(WAIT.toSeconds(), TimeUnit.SECONDS)) {
                    throw new IOException("Controlled ordinary request did not arrive");
                  }
                } catch (InterruptedException stopped) {
                  Thread.currentThread().interrupt();
                  throw new IOException("Controlled provider interrupted", stopped);
                }
              }
              yield fixture(
                  providerNow.get() == null ? "latency-round.html" : "delayed-round.html");
            }
            case SHARED_EXPORT -> sharedExport();
            default -> throw new IOException("Unexpected controlled FFVB request");
          };
      FfvbCompetitionFixture.send(exchange, text);
    }
  }

  private void seedLateScopes() {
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

  private String sharedExport() throws IOException {
    if (catalogueRoundLink != null) {
      sharedExportHeld.countDown();
      try {
        if (!releaseSharedExport.await(WAIT.toSeconds(), TimeUnit.SECONDS)) {
          throw new IOException("Controlled shared export release timed out");
        }
      } catch (InterruptedException stopped) {
        Thread.currentThread().interrupt();
        throw new IOException("Controlled provider interrupted", stopped);
      }
    }
    Instant now = providerNow.get();
    if (now == null) {
      return fixture("latency-round.csv");
    }
    String export = fixture("delayed-round.csv");
    return now.isBefore(pointsPublishedAt)
        ? export.replace("25-22,25-18,25-16", "").replace("22-25,18-25,16-25", "")
        : export;
  }

  private void mark(String event) {
    events.putIfAbsent(event, Instant.now());
  }

  private void seedCurrentSeasonPublications() {
    runtime.sql.update("UPDATE sporting_season SET start_year=?, label=?", seasonYear, season);
    seedRoutinePool(routineUrl);
    seedGroups(sharedUrl);
  }

  private void seedRoutinePool(String url) {
    runtime.sql.update(
        "UPDATE collection_source_binding SET organizer_reference='ABCCS', accepted_url=?",
        origin.resolve("/catalogue").toString());
    runtime.sql.update("UPDATE sporting_pack SET organizer_reference='ABCCS'");
    runtime.sql.update(
        """
        UPDATE sporting_pool SET organizer_reference='ABCCS', reference='TST', calendar_url=?
        """,
        url);
  }

  private void seedGroups(String url) {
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
          url,
          ROUTINE_POOL);
    }
  }

  private String fixture(String name) throws IOException {
    String content = FfvbCompetitionFixture.fixture(name);
    return providerNow.get() == null
        ? content
            .replace("2026/2027", season)
            .replace("01/10/26", kickoff.format(DateTimeFormatter.ofPattern("dd/MM/yy")))
            .replace("2026-10-01", kickoff.toLocalDate().toString())
        : content;
  }
}
