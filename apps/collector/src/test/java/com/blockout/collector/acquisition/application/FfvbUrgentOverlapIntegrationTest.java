package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.FfvbCompetitionFixture.CONTROL;
import static com.blockout.collector.acquisition.application.FfvbCompetitionFixture.LOCAL_TIME;
import static com.blockout.collector.acquisition.application.FfvbCompetitionFixture.SOURCE;
import static com.blockout.collector.acquisition.application.FfvbCompetitionFixture.fixture;
import static com.blockout.collector.acquisition.application.FfvbCompetitionFixture.kickoffFacts;
import static com.blockout.collector.acquisition.application.FfvbCompetitionFixture.recentReliableKickoff;
import static com.blockout.collector.acquisition.application.FfvbCompetitionFixture.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.config.AcquisitionConfiguration;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.ingestion.IngestionTestClient;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/** Real scheduled overlaps against a packaged backend and a controlled FFVB HTTP peer. */
@EnabledIfSystemProperty(named = "blockout.qualify-collector-sporting", matches = "true")
@DisplayName("Urgent FFVB publication during an independent read")
class FfvbUrgentOverlapIntegrationTest {
  private enum HeldResponse {
    ROUTINE_CALENDAR,
    OTHER_CATALOGUE
  }

  private static final UUID FAST_POOL = UUID.fromString("00000000-0000-4000-8000-000000000195");
  private static final UUID ROUTINE_POOL = UUID.fromString("00000000-0000-4000-8000-000000000198");
  private static final UUID HELD_SOURCE = UUID.fromString("00000000-0000-4000-8000-000000000199");
  private static final Duration WAIT = Duration.ofSeconds(15);
  private static final Duration PEER_TIMEOUT = Duration.ofSeconds(25);

  private final ZonedDateTime kickoff = recentReliableKickoff();
  private final int seasonYear = FfvbCompetitionFixture.seasonStart(kickoff);
  private final String season = seasonYear + "/" + (seasonYear + 1);
  private final CountDownLatch primaryHeld = new CountDownLatch(1);
  private final CountDownLatch releasePrimary = new CountDownLatch(1);
  private final AtomicBoolean scorePublished = new AtomicBoolean();
  private final AtomicInteger catalogueReads = new AtomicInteger();
  private final AtomicInteger fastReads = new AtomicInteger();
  private final AtomicInteger routineReads = new AtomicInteger();
  private final AtomicInteger fastExports = new AtomicInteger();
  private final AtomicInteger routineExports = new AtomicInteger();
  private String html;
  private String csv;

  @ParameterizedTest(name = "Held response - {0}")
  @EnumSource(HeldResponse.class)
  @DisplayName("The next fast tick publishes the score and standings before primary release")
  void publishesUrgentScoreDuringIndependentRead(HeldResponse held) throws Exception {
    // Given
    html = fixture("calendar.html");
    csv = fixture("calendar.csv");
    HttpServer peer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    peer.createContext("/", exchange -> reply(exchange, held));
    ThreadPoolTaskExecutor calls = new ThreadPoolTaskExecutor();
    calls.setCorePoolSize(6);
    calls.setMaxPoolSize(6);
    calls.setQueueCapacity(0);
    calls.initialize();
    ExecutorService peerThreads = Executors.newVirtualThreadPerTaskExecutor();
    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    try {
      peer.setExecutor(peerThreads);
      peer.start();
      URI origin = URI.create("http://127.0.0.1:" + peer.getAddress().getPort());
      Clock clock = Clock.systemUTC();
      Clock observations = mock(Clock.class);
      // Keep the first publication in an earlier five-minute bucket.
      when(observations.instant())
          .thenAnswer(
              call ->
                  scorePublished.get()
                      ? clock.instant()
                      : clock.instant().minus(Duration.ofMinutes(10)));
      FfvbPassageActivity activity = new FfvbPassageActivity();
      List<String> origins = List.of(origin.toString());
      AcquisitionProperties limits =
          new AcquisitionProperties(
              origins,
              origins,
              origins,
              PEER_TIMEOUT,
              16384,
              1,
              null,
              1,
              null,
              null,
              WAIT,
              null,
              null,
              null,
              List.of());
      try (CollectorSportingRuntime runtime = new CollectorSportingRuntime();
          HttpClient publicHttp = HttpClient.newHttpClient();
          ProviderHttpClient http =
              new AcquisitionConfiguration(meters).ffvbProviderClient(limits, activity);
          IngestionTestClient transport =
              runtime.connect((request, body, execution) -> execution.execute(request, body))) {
        transport.factory().setReadTimeout(WAIT);
        runtime.resetSportingDatabase();
        seedDatabase(runtime, origin, held);
        FfvbCompetitionFixture competition =
            new FfvbCompetitionFixture(transport, http, activity, meters);
        competition.lifecycle.start();
        SportingObservation.Match scheduled =
            new SportingObservation.Match(
                "FAST001",
                new SportingObservation.Team("Équipe A; espoirs", null, "0012345", null),
                new SportingObservation.Team("Équipe B", null, "0098765", null),
                kickoffFacts(kickoff),
                null);
        UUID match = competition.seedKickoff(FAST_POOL, scheduled);
        RestClient publicReads =
            RestClient.builder()
                .baseUrl(runtime.baseUrl())
                .requestFactory(new JdkClientHttpRequestFactory(publicHttp))
                .build();
        TaskScheduler timer = mock(TaskScheduler.class);
        when(timer.getClock()).thenReturn(clock);
        Runnable competitionTick =
            competition.competitionTick(timer, calls, http, observations, observations);

        String matchPath = "/matches/" + match;
        String standingsPath = "/pools/" + FAST_POOL + "/standings";

        // When
        competitionTick.run();
        try {
          assertThat(primaryHeld.await(WAIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
          await("The first fast calendar and standings integration are recorded")
              .atMost(WAIT)
              .untilAsserted(
                  () ->
                      assertThat(
                              runtime.sql.queryForList(
                                  """
                                  SELECT stage FROM collection_result
                                  WHERE scope_id=? AND phase='INTEGRATION'
                                  """,
                                  String.class,
                                  FAST_POOL))
                          .containsExactlyInAnyOrder("CALENDAR", "STANDINGS"));
          assertThat(fastExports).hasValue(1);
          assertThat(
                  runtime.sql.queryForObject(
                      """
                      SELECT COUNT(*) FROM collection_target AS target
                        JOIN collection_cycle AS cycle ON cycle.id=target.cycle_id
                      WHERE cycle.completed_at IS NULL AND target.scope_id=?
                        AND target.kind='CALENDAR' AND target.fast_window_ends_at IS NOT NULL
                      """,
                      Integer.class,
                      FAST_POOL))
              .isEqualTo(1);
          assertThat(publicRead(publicReads, matchPath).at("/match/result").has("homeSets"))
              .isFalse();
          assertThat(
                  publicRead(publicReads, standingsPath).at("/rows/0/statistics/Points").asString())
              .isEqualTo("9");

          scorePublished.set(true);
          competitionTick.run();

          // Then
          await("Urgent score and standings publicly readable before the primary response")
              .atMost(WAIT)
              .untilAsserted(
                  () -> {
                    JsonNode matchDetail = publicRead(publicReads, matchPath);
                    JsonNode result = matchDetail.at("/match/result");
                    JsonNode standings = publicRead(publicReads, standingsPath);
                    assertThat(result.path("homeSets").asInt(-1)).isEqualTo(3);
                    assertThat(matchDetail.at("/sets/items").size()).isEqualTo(3);
                    assertThat(standings.at("/rows/0/statistics/Points").asString())
                        .isEqualTo("10");
                    assertThat(Instant.parse(standings.get("observedAt").asString()))
                        .isBefore(Instant.parse(result.get("observedAt").asString()));
                  });
          assertThat(routineExports).hasValue(0);
        } finally {
          releasePrimary.countDown();
        }
        await().atMost(WAIT).until(() -> Objects.equals(homeSets(runtime, ROUTINE_POOL), 3));
        await().atMost(WAIT).until(() -> calls.getActiveCount() == 0);
        assertThat(runtime.completedPassages(CONTROL)).hasSize(2);
        if (held == HeldResponse.OTHER_CATALOGUE) {
          assertThat(
                  runtime.sql.queryForObject(
                      "SELECT complete FROM sporting_catalog WHERE source_id=?",
                      Boolean.class,
                      HELD_SOURCE))
              .isTrue();
        }
        assertThat(catalogueReads).hasValue(1);
        assertThat(fastReads).hasValue(2);
        assertThat(routineReads).hasValue(1);
        assertThat(routineExports).hasValue(1);
        assertThat(fastExports).hasValue(2);
        assertThat(competition.physicalExchanges())
            .as("Physical FFVB requests across catalogue, urgent and routine work")
            .isEqualTo(7.0);
      }
    } finally {
      releasePrimary.countDown();
      calls.shutdown();
      peer.stop(0);
      peerThreads.close();
      meters.close();
    }
  }

  private void seedDatabase(CollectorSportingRuntime runtime, URI origin, HeldResponse held) {
    runtime.sql.update("UPDATE sporting_season SET start_year=?, label=?", seasonYear, season);
    String fastUrl = origin.resolve("/fast/vbspo_calendrier.php?calend=COMPLET").toString();
    String catalogueUrl = origin.resolve("/catalogue").toString();
    runtime.sql.update(
        "UPDATE collection_source_binding SET organizer_reference='ABCCS', accepted_url=? WHERE id=?",
        held == HeldResponse.OTHER_CATALOGUE ? fastUrl : catalogueUrl,
        SOURCE);
    if (held == HeldResponse.OTHER_CATALOGUE) {
      // The first binding shares a publication with its own discovery before this one is read.
      runtime.sql.update(
          """
          INSERT INTO collection_source_binding (
            id, season_id, provider, organizer_reference, accepted_url, validation_state, locked,
            launched
          )
          SELECT ?, season_id, provider, 'OTHER', ?, validation_state, locked, launched
          FROM collection_source_binding WHERE id=?
          """,
          HELD_SOURCE,
          catalogueUrl,
          SOURCE);
    }
    runtime.sql.update("UPDATE sporting_pack SET organizer_reference='ABCCS'");
    runtime.sql.update(
        """
        UPDATE sporting_pool SET organizer_reference='ABCCS', reference='FAST',
          calendar_url=?, standings_url=? WHERE id=?
        """,
        fastUrl,
        fastUrl,
        FAST_POOL);
    runtime.sql.update(
        """
        INSERT INTO sporting_pool (
          id, season_id, pack_id, provider, organizer_reference, competition_reference, reference,
          source_name, division_id, format, gender, setting_division_id, setting_format,
          setting_gender, calendar_url
        )
        SELECT ?, season_id, pack_id, provider, organizer_reference, competition_reference, 'ROUT',
          'Routine synthetic pool', division_id, format, gender, setting_division_id,
          setting_format, setting_gender, ?
        FROM sporting_pool WHERE id=?
        """,
        ROUTINE_POOL,
        origin.resolve("/routine/vbspo_calendrier.php?calend=COMPLET").toString(),
        FAST_POOL);
  }

  private static JsonNode publicRead(RestClient reads, String path) {
    return reads.get().uri(path).retrieve().body(JsonNode.class);
  }

  private static Integer homeSets(CollectorSportingRuntime runtime, UUID pool) {
    return runtime.sql.query(
        "SELECT home_sets FROM sporting_match WHERE pool_id=? AND reference LIKE '%001'",
        rows -> rows.next() ? rows.getObject(1, Integer.class) : null, pool);
  }

  private void reply(HttpExchange exchange, HeldResponse held) throws IOException {
    try (exchange) {
      exchange.getRequestBody().readAllBytes();
      String path = exchange.getRequestURI().getPath();
      if (path.equals("/catalogue")) {
        catalogueReads.incrementAndGet();
        if (held == HeldResponse.OTHER_CATALOGUE) {
          holdPrimaryResponse();
          send(
              exchange,
              "<input name=saison value='" + season + "'><div id=menu>Compétitions</div>");
          return;
        }
        send(exchange, FfvbCompetitionFixture.catalogue(season, null));
        return;
      }
      boolean fast = path.startsWith("/fast/");
      if (!fast && !path.startsWith("/routine/")) {
        throw new IOException("Unexpected synthetic publication request");
      }
      String pool = fast ? "FAST" : "ROUT";
      ZonedDateTime matchStart = fast ? kickoff : kickoff.plusDays(2);
      String time = matchStart.format(LOCAL_TIME);
      if ("GET".equals(exchange.getRequestMethod())) {
        (fast ? fastReads : routineReads).incrementAndGet();
        if (!fast && held == HeldResponse.ROUTINE_CALENDAR) {
          holdPrimaryResponse();
        }
        send(
            exchange,
            html.replace("TST", pool)
                .replace("2026/2027", season)
                .replace("01/10/26", matchStart.format(DateTimeFormatter.ofPattern("dd/MM/yy")))
                .replace("20:00", time)
                .replace(
                    "<td>9</td>", fast && scorePublished.get() ? "<td>10</td>" : "<td>9</td>"));
      } else {
        (fast ? fastExports : routineExports).incrementAndGet();
        String export =
            csv.replace("TST", pool)
                .replace("2026-10-01", matchStart.toLocalDate().toString())
                .replace("20:00", time);
        if (fast && !scorePublished.get()) {
          export = export.replace(";3/0;25-22,25-18,25-16;75-56;", ";;;;");
        }
        send(exchange, export);
      }
    }
  }

  private void holdPrimaryResponse() throws IOException {
    primaryHeld.countDown();
    try {
      if (!releasePrimary.await(PEER_TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
        throw new IOException("Synthetic primary release timed out");
      }
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IOException("Synthetic peer interrupted", stopped);
    }
  }
}
