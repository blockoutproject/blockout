package com.blockout.collector.acquisition.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.ffvb.FfvbCalendarParser;
import com.blockout.collector.acquisition.ffvb.FfvbDiscovery;
import com.blockout.collector.acquisition.ffvb.FfvbObservationReader;
import com.blockout.collector.acquisition.ffvb.FfvbStandingsParser;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendClient;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendMapperImpl;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationClient;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationMapperImpl;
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
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.core.ConditionTimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.ArgumentCaptor;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.support.CronTrigger;

/** One real scheduled overlap against a packaged backend and a controlled FFVB HTTP peer. */
@EnabledIfSystemProperty(named = "blockout.qualify-collector-sporting", matches = "true")
class FfvbUrgentOverlapIntegrationTest {
  private static final UUID FAST_POOL = UUID.fromString("00000000-0000-4000-8000-000000000195");
  private static final UUID SOURCE = UUID.fromString("00000000-0000-4000-8000-000000000196");
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000197");
  private static final UUID ROUTINE_POOL = UUID.fromString("00000000-0000-4000-8000-000000000198");
  private static final Duration WAIT = Duration.ofSeconds(15);
  private static final Duration ROUTINE_TIMEOUT = Duration.ofSeconds(25);
  private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("HH:mm");

  private final ZonedDateTime kickoff = recentReliableKickoff();
  private final int seasonYear = kickoff.getYear() - (kickoff.getMonthValue() < 7 ? 1 : 0);
  private final String season = seasonYear + "/" + (seasonYear + 1);
  private final CountDownLatch routineHeld = new CountDownLatch(1);
  private final CountDownLatch releaseRoutine = new CountDownLatch(1);
  private final AtomicBoolean scorePublished = new AtomicBoolean();
  private final AtomicInteger catalogueReads = new AtomicInteger();
  private final AtomicInteger fastReads = new AtomicInteger();
  private final AtomicInteger routineReads = new AtomicInteger();
  private final AtomicInteger fastExports = new AtomicInteger();
  private final AtomicInteger routineExports = new AtomicInteger();
  private String html;
  private String csv;

  @Test
  void integratesUrgentScoreWhileAnAdmittedRoutineResponseIsHeld() throws Exception {
    html = fixture("calendar.html");
    csv = fixture("calendar.csv");
    HttpServer peer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    peer.createContext("/", this::reply);
    ThreadPoolTaskExecutor calls = new ThreadPoolTaskExecutor();
    calls.setCorePoolSize(6);
    calls.setMaxPoolSize(6);
    calls.setQueueCapacity(0);
    calls.initialize();
    var peerThreads = Executors.newVirtualThreadPerTaskExecutor();
    var meters = new SimpleMeterRegistry();
    try {
      peer.setExecutor(peerThreads);
      peer.start();
      URI origin = URI.create("http://127.0.0.1:" + peer.getAddress().getPort());
      Clock clock = Clock.systemUTC();
      Clock observations = mock(Clock.class);
      // Keep only the first provider evidence in an earlier five-minute bucket.
      when(observations.instant())
          .thenAnswer(
              call -> scorePublished.get() ? clock.instant() : clock.instant().minusSeconds(600));
      FfvbPassageActivity activity = new FfvbPassageActivity();
      List<String> origins = List.of(origin.toString());
      AcquisitionProperties limits =
          new AcquisitionProperties(
              origins,
              origins,
              origins,
              ROUTINE_TIMEOUT,
              16384,
              1,
              null,
              1,
              null,
              null,
              WAIT,
              List.of());
      try (var runtime = new CollectorSportingRuntime();
          var http = new AcquisitionConfiguration(meters).ffvbProviderClient(limits, activity);
          var transport =
              runtime.connect((request, body, execution) -> execution.execute(request, body))) {
        transport.factory().setReadTimeout(WAIT);
        seedDatabase(runtime, origin);
        var api = transport.api();
        var backend =
            new CollectionBackendClient(
                new CollectorOperationsApi(api),
                new CollectionApi(api),
                new CollectionBackendMapperImpl());
        var sporting =
            new SportingObservationClient(
                new SportingApi(api), new SportingObservationMapperImpl());
        var lifecycle = new CollectorLifecycle(backend);
        lifecycle.start();
        seedReliableStart(lifecycle, sporting);
        var discovery =
            new DiscoverSeasonSources(
                http, http, new FfvbDiscovery(), new LnvDiscovery(), backend, lifecycle, clock);
        var ffvb =
            new FfvbObservationReader(
                http, new FfvbCalendarParser(), new FfvbStandingsParser(), observations);
        var collect =
            new CollectPassage(
                backend,
                sporting,
                ffvb,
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
        var timer = mock(TaskScheduler.class);
        new AcquisitionScheduler(
                timer, calls, lifecycle, discovery, collect, mock(QualifySource.class))
            .start();
        ArgumentCaptor<Runnable> trigger = ArgumentCaptor.forClass(Runnable.class);
        verify(timer)
            .schedule(
                trigger.capture(),
                argThat(
                    (Trigger candidate) ->
                        candidate instanceof CronTrigger cron
                            && "0 */5 * * * *".equals(cron.getExpression())));
        Runnable competitionTick = trigger.getValue();

        competitionTick.run();
        assertThat(routineHeld.await(WAIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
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
        assertThat(homeSets(runtime, FAST_POOL)).isNull();

        scorePublished.set(true);
        competitionTick.run();
        boolean acceptedBeforeRelease = true;
        try {
          await().atMost(WAIT).until(() -> Objects.equals(homeSets(runtime, FAST_POOL), 3));
        } catch (ConditionTimeoutException waitingForUrgentScore) {
          acceptedBeforeRelease = false;
        }
        assertThat(routineExports).hasValue(0);

        releaseRoutine.countDown();
        await().atMost(WAIT).until(() -> Objects.equals(homeSets(runtime, ROUTINE_POOL), 3));
        await().atMost(WAIT).until(() -> calls.getActiveCount() == 0);
        assertThat(catalogueReads).hasValue(1);
        assertThat(fastReads).hasValue(2);
        assertThat(routineReads).hasValue(1);
        assertThat(routineExports).hasValue(1);
        assertThat(acceptedBeforeRelease)
            .as("The next competition tick accepts the urgent score while routine is held")
            .isTrue();
        assertThat(fastExports).hasValue(2);
        assertThat(
                meters
                    .find("collection.provider.exchange")
                    .tag("provider", "ffvb")
                    .counters()
                    .stream()
                    .mapToDouble(Counter::count)
                    .sum())
            .as("Physical FFVB requests across catalogue, urgent and routine work")
            .isEqualTo(7.0);
      }
    } finally {
      releaseRoutine.countDown();
      calls.shutdown();
      peer.stop(0);
      peerThreads.close();
      meters.close();
    }
  }

  private static ZonedDateTime recentReliableKickoff() {
    ZoneId zone = ZoneId.of("Europe/Paris");
    ZonedDateTime start =
        ZonedDateTime.now(zone).minusHours(2).truncatedTo(ChronoUnit.HOURS).plusMinutes(15);
    return zone.getRules().getValidOffsets(start.toLocalDateTime()).size() == 1
        ? start
        : start.toLocalDateTime().plusHours(1).atZone(zone);
  }

  private void seedDatabase(CollectorSportingRuntime runtime, URI origin) throws Exception {
    try (var migration =
        DriverManager.getConnection(
            System.getProperty("qualification.database-url"),
            System.getProperty("qualification.migration-user"),
            System.getProperty("qualification.migration-password"))) {
      ScriptUtils.executeSqlScript(migration, new ClassPathResource("collector-sporting.sql"));
    }
    runtime.sql.update("UPDATE sporting_season SET start_year=?, label=?", seasonYear, season);
    runtime.sql.update(
        "UPDATE collection_source_binding SET organizer_reference='ABCCS', accepted_url=? WHERE id=?",
        origin.resolve("/catalogue").toString(),
        SOURCE);
    runtime.sql.update("UPDATE sporting_pack SET organizer_reference='ABCCS'");
    runtime.sql.update(
        "UPDATE sporting_pool SET organizer_reference='ABCCS', reference='FAST', calendar_url=? WHERE id=?",
        origin.resolve("/fast/vbspo_calendrier.php?calend=COMPLET").toString(),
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

  private void seedReliableStart(CollectorLifecycle lifecycle, SportingBackend sporting) {
    long revision =
        lifecycle.work().controls().stream()
            .filter(control -> control.id().equals(CONTROL))
            .findFirst()
            .orElseThrow()
            .revision();
    var cycle = lifecycle.admit(CONTROL, null, revision, null);
    var match =
        new SportingObservation.Match(
            "FAST001",
            new SportingObservation.Team("Équipe A; espoirs", null, "0012345", null),
            new SportingObservation.Team("Équipe B", null, "0098765", null),
            SportingObservation.Facts.builder()
                .localDate(JsonNullable.of(kickoff.toLocalDate()))
                .localTime(JsonNullable.of(kickoff.format(LOCAL_TIME)))
                .timeZone("Europe/Paris")
                .build(),
            null);
    assertThat(
            sporting
                .calendar(
                    FAST_POOL,
                    new SportingObservation.Context(
                        cycle.getCycle().id(), cycle.nextReadOrdinal(), Instant.now(), null),
                    new SportingObservation.Calendar(true, List.of(match), List.of(), List.of()))
                .acceptedCount())
        .isEqualTo(1);
    lifecycle.complete(cycle, Instant.now());
  }

  private static Integer homeSets(CollectorSportingRuntime runtime, UUID pool) {
    return runtime.sql.query(
        "SELECT home_sets FROM sporting_match WHERE pool_id=? AND reference LIKE '%001'",
        rows -> rows.next() ? rows.getObject(1, Integer.class) : null, pool);
  }

  private void reply(HttpExchange exchange) throws IOException {
    try (exchange) {
      exchange.getRequestBody().readAllBytes();
      String path = exchange.getRequestURI().getPath();
      if (path.equals("/catalogue")) {
        catalogueReads.incrementAndGet();
        send(
            exchange,
            """
            <div id="menu">Compétitions
              <input name="saison" value="2026/2027">
              <a href="/candidate/vbspo_calendrier.php?saison=2026/2027&amp;codent=ABCCS&amp;poule=BAD">Pool BAD</a>
            </div>
            """
                .replace("2026/2027", season));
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
        if (!fast) {
          routineHeld.countDown();
          try {
            if (!releaseRoutine.await(ROUTINE_TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
              throw new IOException("Synthetic routine release timed out");
            }
          } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException("Synthetic routine peer interrupted", stopped);
          }
        }
        send(
            exchange,
            html.replace("TST", pool)
                .replace("2026/2027", season)
                .replace("01/10/26", matchStart.format(DateTimeFormatter.ofPattern("dd/MM/yy")))
                .replace("20:00", time));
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

  private static void send(HttpExchange exchange, String text) throws IOException {
    byte[] body = text.getBytes(StandardCharsets.ISO_8859_1);
    exchange.sendResponseHeaders(200, body.length);
    exchange.getResponseBody().write(body);
  }

  private static String fixture(String filename) throws IOException {
    return new ClassPathResource("acquisition/ffvb/" + filename)
        .getContentAsString(StandardCharsets.UTF_8);
  }
}
