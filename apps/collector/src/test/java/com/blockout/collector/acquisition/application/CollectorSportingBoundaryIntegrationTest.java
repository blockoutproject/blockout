package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.CollectionCycleFixture.poll;
import static com.blockout.collector.acquisition.application.SportingObservationFixture.ffvbMatch;
import static com.blockout.collector.config.AcquisitionFixture.acquisitionConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.ignoreStubs;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.ffvb.FfvbCalendarFixture;
import com.blockout.collector.acquisition.ffvb.FfvbWaveFixture;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.acquisition.lnv.LnvAcquisition;
import com.blockout.collector.acquisition.lnv.LnvDetailParser;
import com.blockout.collector.acquisition.lnv.LnvDocumentReferences;
import com.blockout.collector.acquisition.lnv.LnvObservationReader;
import com.blockout.collector.acquisition.lnv.LnvStandingsParser;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.config.AcquisitionProperties.DocumentTeamAssociation;
import com.blockout.collector.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.ExchangeHoldEnum;
import com.blockout.collector.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ResultStateEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import com.blockout.collector.ingestion.IngestionTestClient;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.HttpResponseException;
import org.apache.hc.core5.http.NameValuePair;
import org.awaitility.core.ConditionTimeoutException;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.stubbing.OngoingStubbing;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Opt-in real collector → generated HTTP → executable backend → migrated PostgreSQL qualification.
 * Provider interpretation and discovery are controlled inputs; neither F01/F02 nor their transport,
 * authentication or persistence is mocked. See README for explicit disposable-resource inputs.
 */
@Slf4j
@EnabledIfSystemProperty(named = "blockout.qualify-collector-sporting", matches = "true")
@DisplayName("Real collector-to-sporting admission, publication and fencing")
class CollectorSportingBoundaryIntegrationTest {
  private static final String FFVB_POOL =
      "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?saison=2026/2027&codent=SYNTHETIC&poule=POOL";
  private static final UUID SEASON = UUID.fromString("00000000-0000-4000-8000-000000000192");
  private static final UUID POOL = UUID.fromString("00000000-0000-4000-8000-000000000195");
  private static final UUID SOURCE = UUID.fromString("00000000-0000-4000-8000-000000000196");
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000197");
  private static final Instant NOW = Instant.parse("2026-10-24T12:00:00Z");
  private static CollectorSportingRuntime runtime;
  private final List<Request> requests = new CopyOnWriteArrayList<>();
  private final List<HttpStatusCode> admissionResponses = new CopyOnWriteArrayList<>();
  private boolean loseCalendarAcknowledgement;
  private Runnable beforeCalendar = () -> {};
  private IngestionTestClient transport;
  private CollectionBackend backend;
  private SportingBackend sporting;
  private CollectorLifecycle lifecycle;
  private FfvbControlFixture ffvb;

  /**
   * Starts one real backend for the suite, after explicit packaging and migration.
   *
   * @throws Exception when the required local runtime is unavailable
   */
  @BeforeAll
  static void startBackend() throws Exception {
    runtime =
        System.getProperty("blockout.qualify-ffvb-wave") == null
            ? new CollectorSportingRuntime()
            : new CollectorSportingRuntime(Duration.ofHours(1));
  }

  /**
   * Releases the suite-owned executable and signing endpoint.
   *
   * @throws Exception when owned runtime shutdown fails
   */
  @AfterAll
  static void stopBackend() throws Exception {
    if (runtime != null) {
      runtime.close();
    }
  }

  /**
   * Resets only the explicitly selected disposable database using its migration role, seeds
   * synthetic source/classification inputs and composes production collector clients.
   *
   * @throws Exception if fixture initialization fails
   */
  @BeforeEach
  void seedDatabaseAndConnect() throws Exception {
    runtime.resetSportingDatabase();
    transport =
        runtime.connect(
            (request, body, execution) -> {
              String path = request.getURI().getPath();
              requests.add(new Request(request.getMethod(), path, body));
              if (path.endsWith("/calendar-observations")) {
                beforeCalendar.run();
              }
              ClientHttpResponse response = execution.execute(request, body);
              if (loseCalendarAcknowledgement
                  && path.endsWith("/calendar-observations")
                  && response.getStatusCode().is2xxSuccessful()) {
                response.close();
                loseCalendarAcknowledgement = false;
                throw new IOException("Synthetic lost acknowledgement");
              }
              if (request.getMethod() == HttpMethod.POST
                  && path.equals("/ingestion/collection-cycles")) {
                admissionResponses.add(response.getStatusCode());
              }
              return response;
            });
    backend = transport.collectionBackend();
    sporting = transport.sportingBackend();
    lifecycle = new CollectorLifecycle(backend);
    lifecycle.start();
    ffvb = new FfvbControlFixture(backend, lifecycle);
  }

  /**
   * Releases this test's actual native HTTP connection pool.
   *
   * @throws Exception if pool shutdown fails
   */
  @AfterEach
  void closeTransport() throws Exception {
    if (transport != null) {
      transport.close();
    }
  }

  @Test
  @DisplayName("A second collector must wait for the later 429 instruction before probing once")
  void recoversFfvbAccess() throws Exception {
    // Given
    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    AtomicInteger starts = new AtomicInteger();
    InetAddress loopback = InetAddress.getLoopbackAddress();
    HttpServer peer = HttpServer.create(new InetSocketAddress(loopback, 0), 0);
    URI origin =
        new URI(
            "http", null, loopback.getHostAddress(), peer.getAddress().getPort(), null, null, null);
    peer.createContext(
        "/",
        exchange -> {
          try (exchange) {
            if (starts.incrementAndGet() == 1) {
              exchange.getResponseHeaders().add("Retry-After", "18");
              exchange.getResponseHeaders().add("Retry-After", "15");
              exchange.sendResponseHeaders(429, -1);
            } else {
              byte[] body = "<html>Directory</html>".getBytes(StandardCharsets.UTF_8);
              exchange.sendResponseHeaders(200, body.length);
              exchange.getResponseBody().write(body);
            }
          }
        });
    peer.start();
    try {
      long before = FfvbWaveFixture.awaitAccess(backend, lifecycle).starts();
      Instant earliest = Instant.now().plusSeconds(18);

      // When
      assertThatThrownBy(() -> FfvbWaveFixture.directory(backend, lifecycle, meters, origin))
          .hasRootCauseInstanceOf(HttpResponseException.class);
      lifecycle.stop();
      lifecycle = new CollectorLifecycle(backend);
      lifecycle.start();
      CollectionBackend.Access suspended =
          backend.access(lifecycle.getIncarnationId(), CollectionProviderEnum.FFVB);
      assertThat(suspended.starts()).isEqualTo(before + 1);
      assertThat(suspended.hold()).isEqualTo(ExchangeHoldEnum.TEMPORARY);
      assertThat(suspended.retryAfter()).isAfterOrEqualTo(earliest);
      assertThatThrownBy(() -> FfvbWaveFixture.directory(backend, lifecycle, meters, origin))
          .isInstanceOf(ProviderException.PermitUnavailable.class);
      assertThat(starts).hasValue(1);
      await()
          .atMost(Duration.ofSeconds(25))
          .pollInterval(Duration.ofMillis(200))
          .pollDelay(Duration.between(Instant.now(), suspended.retryAfter()))
          .until(
              () ->
                  backend
                      .access(lifecycle.getIncarnationId(), CollectionProviderEnum.FFVB)
                      .probe());
      FfvbWaveFixture.directory(backend, lifecycle, meters, origin);

      // Then
      CollectionBackend.Access resumed =
          backend.access(lifecycle.getIncarnationId(), CollectionProviderEnum.FFVB);
      assertThat(resumed.starts()).isEqualTo(before + 2);
      assertThat(resumed.hold()).isNull();
      assertThat(resumed.probe()).isFalse();
      assertThat(starts).hasValue(2);
      assertThat(meters.get("collection.ffvb.throttled").counter().count()).isOne();
      assertThat(
              meters.get("collection.ffvb.permit.wait").tag("outcome", "refused").timer().count())
          .isOne();
      assertThat(
              meters.get("collection.provider.exchange").tag("provider", "ffvb").counters().stream()
                  .mapToDouble(Counter::count)
                  .sum())
          .isEqualTo(2);
    } finally {
      peer.stop(0);
    }
  }

  @Test
  @EnabledIfSystemProperty(named = "blockout.qualify-ffvb-wave", matches = "(25|100)-(html|csv)")
  @Timeout(value = 55, unit = TimeUnit.MINUTES)
  @DisplayName("An isolated wave reaches F02 and the public API at the authorized spacing")
  void measuresFfvbWave() throws Exception {
    // Given
    runtime.sql.update("DELETE FROM sporting_pool");
    runtime.sql.update("DELETE FROM sporting_pack");
    runtime.sql.update("DELETE FROM collection_source_binding");
    String profile = System.getProperty("blockout.qualify-ffvb-wave");
    Set<String> visible = new HashSet<>();
    SimpleMeterRegistry meters = new SimpleMeterRegistry();

    // When
    new FfvbWaveFixture()
        .scan(
            profile,
            lifecycle,
            backend,
            passage(Map.of(), meters),
            meters,
            this::seedPool,
            available -> checkWave(profile, available, visible));

    // Then
    assertThat(visible).hasSize(200);
    assertThat(
            meters
                .get("collection.passage.duration")
                .tags("mode", "periodic", "outcome", "completed")
                .timer()
                .count())
        .isOne();
    for (String role : List.of("calendar", "standings")) {
      assertThat(
              meters
                  .get("collection.integration.delay")
                  .tags("role", role, "provider", "ffvb")
                  .timer()
                  .count())
          .isEqualTo(100);
      assertThat(meters.get("collection.ffvb.admission.start.delay").tag("role", role).timers())
          .extracting(Timer::count)
          .containsExactlyInAnyOrder(32L, 32L, 36L);
    }
    assertThat(
            meters.find("collection.ffvb.export.delay").timers().stream()
                .mapToLong(Timer::count)
                .sum())
        .isEqualTo(profile.endsWith("-csv") ? Integer.parseInt(profile.split("-")[0]) : 0);

    assertThat(
            runtime.sql.queryForList(
                """
                SELECT m.reference FROM sporting_match m JOIN sporting_pool p ON p.id=m.pool_id
                WHERE m.home_sets=3 AND m.away_sets=0 AND m.reference='M' || substring(p.reference FROM 2)
                """,
                String.class))
        .containsExactlyInAnyOrderElementsOf(
            IntStream.range(0, 100).mapToObj(i -> "M" + i).toList());
  }

  private void seedPool(CollectionBackend.Target pool, URI page) {
    String organizer = pool.organizerReference();
    String level =
        switch (organizer) {
          case "NAT" -> "NATIONAL";
          case "REG" -> "REGIONAL";
          case "DEP" -> "DEPARTMENTAL";
          default -> throw new AssertionError(organizer);
        };
    UUID binding = pool.sourceBindingId();
    runtime.sql.update(
        """
      INSERT INTO sporting_pack(id,season_id,provider,organizer_reference,reference)
      VALUES (?,?,'FFVB',?,'PACK') ON CONFLICT DO NOTHING
      """,
        binding,
        SEASON,
        organizer);
    runtime.sql.update(
        """
      INSERT INTO collection_source_binding(id,season_id,provider,organizer_reference,scope,accepted_url,
        validation_state,locked,launched)
      VALUES (?,?,'FFVB',?,?,?,'QUALIFIED',TRUE,TRUE) ON CONFLICT DO NOTHING
      """,
        binding,
        SEASON,
        organizer,
        level,
        page.toString());
    runtime.sql.update(
        """
      INSERT INTO sporting_pool(id,season_id,pack_id,provider,organizer_reference,competition_reference,
        reference,source_name,division_id,format,gender,setting_division_id,setting_format,setting_gender,
        calendar_url,standings_url)
      SELECT ?,?,?,'FFVB',?,?,?, ?,id,'_6X6','MALE',id,'_6X6','MALE',?,? FROM sporting_division
      """,
        pool.poolId(),
        SEASON,
        binding,
        organizer,
        pool.competitionReference(),
        pool.poolReference(),
        pool.poolReference(),
        pool.url().toString(),
        pool.url().toString());
    if (!page.equals(pool.url())) {
      runtime.sql.update(
          """
        INSERT INTO collection_ffvb_publication(source_binding_id,pool_id,individual_url,shared_url,
          calendar_verified,standings_verified) VALUES (?,?,?,?,TRUE,TRUE)
        """,
          binding,
          pool.poolId(),
          pool.url().toString(),
          page.toString());
    }
  }

  /** First successful public check after the accepting wake bounds visibility from above. */
  private void checkWave(String profile, Instant available, Set<String> visible) {
    runtime.sql.query(
        """
    SELECT i.scope_id,p.organizer_reference,i.stage,a.last_attempt_at,i.last_attempt_at,
      a.outcome,i.outcome
    FROM collection_result i
    JOIN collection_result a USING(control_id,scope_id,stage)
    JOIN sporting_pool p ON p.id=i.scope_id
    WHERE a.phase='ACQUISITION' AND i.phase='INTEGRATION'
    """,
        rs -> {
          UUID pool = rs.getObject(1, UUID.class);
          String role = rs.getString(3);
          if (!visible.add(pool + role)) {
            return;
          }
          assertThat(rs.getString(6)).isEqualTo("SUCCESS");
          assertThat(rs.getString(7)).isEqualTo("SUCCESS");
          Instant observed = rs.getObject(4, OffsetDateTime.class).toInstant();
          Instant accepted = rs.getObject(5, OffsetDateTime.class).toInstant();
          assertThat(observed).isBetween(available, accepted);
          if (role.equals("CALENDAR")) {
            assertPublicScore(pool, 3, 0);
          } else {
            assertThat(role).isEqualTo("STANDINGS");
            assertThat(
                    publicRead("/pools/" + pool + "/standings")
                        .at("/rows/0/statistics/Points")
                        .asString())
                .isEqualTo("3");
          }
          Instant checked = Instant.now();
          System.out.printf(
              "A62 %s %s %s observedMs=%d acceptedMs=%d publicMs=%d%n",
              profile,
              rs.getString(2),
              role,
              Duration.between(available, observed).toMillis(),
              Duration.between(available, accepted).toMillis(),
              Duration.between(available, checked).toMillis());
        });
  }

  @Test
  @DisplayName("Discovers all three LNV championships before activation")
  void discoversCataloguesBeforeActivation() {
    // Given
    ProviderPages http = mock(ProviderPages.class);
    doThrow(new UncheckedIOException(new IOException("Unpublished synthetic entry")))
        .when(http)
        .page(any());
    lnvCurrentEntry(http, "saforelle-volstar", "Saforelle VOLSTAR", "901", "911", "921");
    lnvCurrentEntry(http, "alterna-volstar", "Alterna VOLSTAR", "902", "912", "922");
    lnvCurrentEntry(http, "volstar-masculine-2", "VOLSTAR Masculine 2", "903", "913", "923");
    Clock clock = Clock.systemUTC();
    LnvAcquisition lnv = mock(LnvAcquisition.class);
    DiscoverSeasonSources discovery =
        new DiscoverSeasonSources(
            CompetitionSourceFixture.sources(http, lnv, lifecycle, clock),
            backend,
            lifecycle,
            clock);
    CollectPassage passage =
        new CollectPassage(
            backend,
            sporting,
            discovery.getSources(),
            mock(ClubGeocoder.class),
            lifecycle,
            clock,
            new CollectionStageMapperImpl(),
            new SimpleMeterRegistry(),
            Tracer.NOOP);

    // When
    discovery.currentEntries(CollectionProviderEnum.LNV);
    List<CollectionBackend.ControlWork> preparation =
        lifecycle.work().controls().stream()
            .filter(control -> control.family() == CollectionFamilyEnum.LNV)
            .filter(control -> control.seasonState() == CollectionSeasonStateEnum.PREPARING)
            .toList();
    assertThat(preparation).singleElement().matches(CollectionBackend.ControlWork::enabled);
    for (CollectionBackend.ControlWork control : preparation) {
      CollectorLifecycle.AdmittedCycle cycle =
          lifecycle.admit(control.id(), null, control.revision(), null);
      assertThat(backend.targets(cycle.getCycle().id(), 0).items())
          .isNotEmpty()
          .allMatch(target -> target.kind() == CollectionTargetKindEnum.DISCOVERY);
      passage.execute(cycle);
    }

    // Then
    UUID season = preparation.getFirst().seasonId();
    assertThat(
            runtime.sql.queryForObject(
                "SELECT collection_state FROM sporting_season WHERE id=?", String.class, season))
        .isEqualTo("PREPARING");
    assertThat(
            runtime.sql.queryForList(
                "SELECT reference FROM sporting_pool WHERE season_id=? AND provider='LNV'",
                String.class,
                season))
        .containsExactlyInAnyOrder("911", "912", "913");
    verifyNoInteractions(lnv);
  }

  private void lnvCurrentEntry(
      ProviderPages http,
      String slug,
      String name,
      String competition,
      String phase,
      String group) {
    URI entry = URI.create("https://www.lnv.fr/competitions/" + slug);
    URI root = URI.create("https://lnv-web.dataproject.com/CompetitionHome.aspx?ID=" + competition);
    URI calendar = root.resolve("CompetitionMatches.aspx?ID=" + competition + "&PID=" + phase);
    doReturn(providerPage(entry, "<iframe src='" + root + "'></iframe>")).when(http).page(entry);
    doReturn(
            providerPage(
                root,
                "<title>" + name + " 2027/2028</title><a href='" + calendar + "'>Regular</a>"))
        .when(http)
        .page(root);
    doReturn(
            providerPage(
                calendar,
                "<div class='rmpView' id='Content_Main_"
                    + group
                    + "'><span id='group_lbl_title'>Regular</span></div>"))
        .when(http)
        .page(calendar);
  }

  private ProviderResponse providerPage(URI url, String html) {
    return new ProviderResponse(html.getBytes(StandardCharsets.UTF_8), url);
  }

  @ParameterizedTest(name = "The second calendar advances a scheduled detail - {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("Discovery publishes both LNV scores before forms and a single shared index")
  void publishesLnvSportingFactsBeforeOptionalWork(boolean advancesDetail) throws Exception {
    // Given
    URI root = URI.create("https://lnv-web.dataproject.com/CompetitionHome.aspx?ID=901");
    URI phase = root.resolve("CompetitionMatches.aspx?ID=901&PID=902");
    URI table = root.resolve("CompetitionStandings.aspx?ID=901&PID=902");
    URI first = root.resolve("MatchStatistics.aspx?mID=990&ID=901&CID=903&PID=902");
    URI second = root.resolve("MatchStatistics.aspx?mID=991&ID=901&CID=904&PID=902");
    URI index = URI.create("https://www.lnv.fr/xml/calendrier-LAM.xml");
    UUID other = setupLnvPools(root, phase, phase);
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    Clock clock = Clock.systemUTC();
    LnvObservationReader reader = lnvReader(http, clock);
    CollectPassage passage =
        new CollectPassage(
            backend,
            sporting,
            CompetitionSourceFixture.sources(http, reader, lifecycle, clock),
            mock(ClubGeocoder.class),
            lifecycle,
            clock,
            new CollectionStageMapperImpl(),
            new SimpleMeterRegistry(),
            Tracer.NOOP);

    List<String> exchanges = new CopyOnWriteArrayList<>();
    CountDownLatch earlierTableStarted = new CountDownLatch(1);
    CountDownLatch correctionPublished = new CountDownLatch(1);
    CountDownLatch optionalStarted = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    String calendarPage = lnvSharedPage(table, 9);
    String refreshedPage = lnvSharedPage(table, 7);
    when(http.page(any()))
        .thenAnswer(
            invocation -> {
              URI url = invocation.getArgument(0);
              exchanges.add(
                  "GET " + url.getPath() + (url.getQuery() == null ? "" : "?" + url.getQuery()));
              if (url.equals(root)) {
                return providerPage(
                    root,
                    "<title>Alterna VOLSTAR 2026/2027</title><a href='" + phase + "'>Regular</a>");
              }
              if (url.equals(phase)) {
                if (earlierTableStarted.getCount() != 0) {
                  holdReply(earlierTableStarted, correctionPublished);
                  return providerPage(phase, calendarPage);
                }
                assertThat(
                        runtime.sql.queryForList(
                            "SELECT home_sets FROM sporting_match WHERE reference IN ('990', '991')",
                            Integer.class))
                    .containsExactly(1, 1);
                assertThat(
                        publicRead("/pools/" + other + "/standings")
                            .at("/rows/0/statistics/Points")
                            .asString())
                    .isEqualTo("9");
                return providerPage(phase, refreshedPage);
              }
              if (url.equals(first) || url.equals(second)) {
                assertThat(correctionPublished.getCount()).isZero();
                return providerPage(url, lnvDetailHtml(url.equals(first) || advancesDetail));
              }
              assertThat(url).isEqualTo(index);
              holdReply(optionalStarted, release);
              return providerPage(
                  index,
                  "<Competition CodeCompetition='LAM'>"
                      + lnvIndexMatch("17-10-2026", "SYN1")
                      + lnvIndexMatch("18-10-2026", "SYN2")
                      + "</Competition>");
            });
    when(http.postPage(any(), any(), eq(StandardCharsets.UTF_8)))
        .thenAnswer(
            invocation -> {
              URI matchPage = invocation.getArgument(0);
              exchanges.add("POST " + matchPage.getPath() + "?" + matchPage.getQuery());
              holdReply(optionalStarted, release);
              List<NameValuePair> fields = invocation.getArgument(1);
              assertThat(fields)
                  .extracting(NameValuePair::getName)
                  .containsExactly(
                      "Fixture", "Fixture", "__EVENTTARGET", "__EVENTARGUMENT", "State");
              assertThat(fields)
                  .extracting(NameValuePair::getValue)
                  .startsWith("first", "second", "sheet");
              String pdf = matchPage.equals(first) ? "first.pdf" : "second.pdf";
              return providerPage(matchPage, "<a href='" + pdf + "'>Scoresheet</a>");
            });

    CollectorLifecycle.AdmittedCycle seed = lifecycle.admit(CONTROL, null, 0, null);
    CollectionBackend.Target priorTarget =
        calendarTarget(backend.targets(seed.getCycle().id(), 0).items(), other);
    Document previous = Jsoup.parse(calendarPage, phase.toString());
    if (advancesDetail) {
      // The next calendar will publish this match's first final score.
      previous.select("[id$=_LB_SetCasa], [id$=_LB_SetOspiti]").remove();
    }
    LnvAcquisition.Calendar prior = reader.fromPage(previous, phase, NOW).calendar(priorTarget);
    SportingObservation.CalendarOutcome seeded =
        sporting.calendar(other, context(seed, seed.nextReadOrdinal()), prior.observation());
    assertThat(seeded.acceptedCount()).isEqualTo(1);
    UUID knownMatch = seeded.outcomes().getFirst().resourceId();
    lifecycle.complete(seed, clock.instant());

    CollectionBackend.ControlWork control = currentControl();
    CollectorLifecycle.AdmittedCycle cycle =
        lifecycle.admit(CONTROL, null, control.revision(), null);
    assertThat(backend.targets(cycle.getCycle().id(), 0).items())
        .anyMatch(
            target ->
                target.kind() == CollectionTargetKindEnum.DETAILS
                    && knownMatch.equals(target.matchId()));
    JsonNode known;
    List<String> heldExchanges;
    List<String> heldStandings;
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      // When
      Future<?> run = worker.submit(() -> passage.execute(cycle));
      try {
        assertThat(earlierTableStarted.await(15, TimeUnit.SECONDS)).isTrue();
        correctionPublished.countDown();
        assertThat(optionalStarted.await(15, TimeUnit.SECONDS)).isTrue();
        heldExchanges = List.copyOf(exchanges);
        known = publicRead("/matches/" + knownMatch);
        heldStandings =
            List.of(POOL, other).stream()
                .map(
                    pool ->
                        publicRead("/pools/" + pool + "/standings")
                            .at("/rows/0/statistics/Points")
                            .asString())
                .toList();
      } finally {
        correctionPublished.countDown();
        release.countDown();
        run.get(20, TimeUnit.SECONDS);
      }
    }

    // Then
    List<String> sportingReads =
        List.of(
            "GET /CompetitionHome.aspx?ID=901",
            "GET /CompetitionMatches.aspx?ID=901&PID=902",
            "GET /MatchStatistics.aspx?mID=990&ID=901&CID=903&PID=902",
            "GET /MatchStatistics.aspx?mID=991&ID=901&CID=904&PID=902",
            "GET /CompetitionMatches.aspx?ID=901&PID=902");
    List<String> expectedExchanges = new ArrayList<>(sportingReads);
    expectedExchanges.add("POST /MatchStatistics.aspx?mID=990&ID=901&CID=903&PID=902");
    if (advancesDetail) {
      expectedExchanges.add("POST /MatchStatistics.aspx?mID=991&ID=901&CID=904&PID=902");
    }
    expectedExchanges.add("GET /xml/calendrier-LAM.xml");
    assertThat(exchanges).containsExactlyInAnyOrderElementsOf(expectedExchanges);
    verifyNoMoreInteractions(ignoreStubs(http));
    assertThat(
            runtime.sql.queryForObject(
                "SELECT completed_at IS NOT NULL AND interruption_reason IS NULL FROM collection_cycle WHERE id=?",
                Boolean.class,
                cycle.getCycle().id()))
        .isTrue();
    UUID createdMatch =
        runtime.sql.queryForObject(
            "SELECT id FROM sporting_match WHERE reference='990'", UUID.class);
    assertThat(
            publicRead("/matches/" + createdMatch)
                .get("documents")
                .valueStream()
                .map(document -> document.get("kind").asString())
                .toList())
        .containsExactly("information", "scoresheet");
    assertThat(
            publicRead("/matches/" + knownMatch)
                .get("documents")
                .valueStream()
                .map(document -> document.get("kind").asString())
                .toList())
        .containsExactlyElementsOf(
            advancesDetail ? List.of("information", "scoresheet") : List.of("information"));
    assertThat(
            runtime.sql.queryForList(
                """
        SELECT m.reference || ':' || r.phase || ':' || r.outcome || ':' || r.obtained_count || ':' || r.rejected_count
        FROM collection_result r JOIN sporting_match m ON m.id=r.scope_id WHERE r.stage='DETAILS'
        """,
                String.class))
        .containsExactlyInAnyOrder(
            "990:ACQUISITION:PARTIAL:3:1",
            "990:INTEGRATION:SUCCESS:3:0",
            advancesDetail ? "991:ACQUISITION:PARTIAL:3:1" : "991:ACQUISITION:SUCCESS:2:0",
            advancesDetail ? "991:INTEGRATION:SUCCESS:3:0" : "991:INTEGRATION:SUCCESS:2:0");
    assertThat(
            runtime.sql.queryForList(
                "SELECT outcome FROM collection_result WHERE stage='LOGO'", String.class))
        .isEmpty();

    assertThat(known.at("/match/result/homeSets").asInt())
        .as(
            "Public result while the first optional exchange is held. Begun exchanges %s. All exchanges %s",
            heldExchanges, exchanges)
        .isEqualTo(1);
    assertThat(known.at("/match/result/awaySets").asInt()).isEqualTo(3);
    assertThat(known.at("/sets/items").size()).isEqualTo(4);
    assertThat(known.at("/sets/items/0/home").asInt()).isEqualTo(25);
    assertThat(heldStandings).containsExactly("7", "7");
    assertThat(heldExchanges).startsWith(sportingReads.toArray(String[]::new));
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(FinalScorePath.class)
  @DisplayName("A new LNV final score advances sporting reads independently of documents")
  void advancesLnvPointsAfterNewFinal(FinalScorePath scorePath) throws Exception {
    // Given
    boolean directDetail = scorePath == FinalScorePath.DIRECT_DETAIL;
    boolean detailDue = directDetail || scorePath == FinalScorePath.CALENDAR_WITH_DUE_DETAIL;
    boolean overrun = scorePath == FinalScorePath.CALENDAR_WITH_OVERRUN;
    boolean pointsOverlap = scorePath == FinalScorePath.CALENDAR_WITH_INDEPENDENT_PASSAGE;
    boolean delayedPoints =
        overrun || pointsOverlap || scorePath == FinalScorePath.CALENDAR_WITH_DELAYED_POINTS;
    URI root = URI.create("https://lnv-web.dataproject.com/CompetitionHome.aspx?ID=901");
    URI phase = root.resolve("CompetitionMatches.aspx?ID=901&PID=902");
    URI table = root.resolve("CompetitionStandings.aspx?ID=901&PID=902");
    URI changed = root.resolve("MatchStatistics.aspx?mID=990&ID=901&CID=903&PID=902");
    URI unchanged = root.resolve("MatchStatistics.aspx?mID=991&ID=901&CID=904&PID=902");
    UUID other = setupLnvPools(root, phase, table);
    Clock clock = Clock.systemUTC();
    // Model elapsed supplier time independently of admission and completion in the live backend.
    Instant totalObservedAt =
        clock.instant().minus(Duration.ofMinutes(overrun ? 16 : 6)).truncatedTo(ChronoUnit.SECONDS);
    Instant pointsPublishedAt =
        totalObservedAt.plus(Duration.ofMinutes(overrun || pointsOverlap ? 3 : 4));
    AtomicReference<Instant> supplierTime = new AtomicReference<>(totalObservedAt);
    Clock observations = delayedPoints ? mock(Clock.class) : clock;
    if (delayedPoints) {
      when(observations.instant()).thenAnswer(read -> supplierTime.get());
    }
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    LnvObservationReader reader = lnvReader(http, observations);
    Document calendar = Jsoup.parse(lnvSharedPage(table, 9), phase.toString());
    calendar.select("[id$=_LB_SetCasa]").forEach(score -> score.text("1"));
    calendar.select("[id$=_LB_SetOspiti]").forEach(score -> score.text("3"));
    String finalCalendar = calendar.outerHtml();
    calendar
        .select("#Content_Main_903 [id$=_LB_SetCasa], #Content_Main_903 [id$=_LB_SetOspiti]")
        .remove();

    CollectorLifecycle.AdmittedCycle seed = lifecycle.admit(CONTROL, null, 0, null);
    LnvAcquisition.Resource earlier = reader.fromPage(calendar, phase, clock.instant());
    List<CollectionBackend.Target> earlierTargets =
        backend.targets(seed.getCycle().id(), 0).items();
    List<UUID> matches = new ArrayList<>();
    for (UUID pool : List.of(POOL, other)) {
      CollectionBackend.Target target = calendarTarget(earlierTargets, pool);
      SportingObservation.CalendarOutcome accepted =
          sporting.calendar(
              pool, context(seed, seed.nextReadOrdinal()), earlier.calendar(target).observation());
      assertThat(accepted.acceptedCount()).isEqualTo(1);
      UUID match = accepted.outcomes().getFirst().resourceId();
      if (delayedPoints && pool.equals(POOL)) {
        // Keep the later poll outside this match's regular hourly opportunity.
        long currentSlot =
            Math.floorDiv(clock.instant().getEpochSecond(), Duration.ofMinutes(5).toSeconds());
        UUID offCadence = new UUID(0, Math.floorMod(currentSlot + 6, 12));
        runtime.sql.update("UPDATE sporting_match SET id=? WHERE id=?", offCadence, match);
        match = offCadence;
      }
      matches.add(match);
    }
    UUID changedMatch = matches.getFirst();
    UUID unchangedMatch = matches.getLast();
    // Keep the cadence fixture independent of a five-minute poll boundary during admission.
    Instant recentAttempt = clock.instant().plus(Duration.ofMinutes(5));
    List<UUID> dueDetails =
        overrun ? List.of(unchangedMatch) : detailDue ? List.of(changedMatch) : List.of();
    for (UUID match : matches) {
      if (dueDetails.contains(match)) {
        continue;
      }
      backend.record(
          seed.getCycle().id(),
          new CollectionBackend.Result(
              match,
              CollectionStageEnum.DETAILS,
              CollectionPhaseEnum.ACQUISITION,
              seed.nextReadOrdinal(),
              recentAttempt,
              CollectionOutcomeEnum.SUCCESS,
              null,
              null,
              null,
              null));
    }
    lifecycle.complete(seed, clock.instant());

    UUID follower = UUID.fromString("00000000-0000-4000-8000-000000000209");
    runtime.sql.update("DELETE FROM account WHERE id=?", follower);
    runtime.sql.update(
        "INSERT INTO account(id,issuer,subject,username,email) VALUES (?,?,?,?,?)",
        follower,
        runtime.issuer(),
        "score-follower",
        "Score_Follower",
        "score-follower@example.invalid");
    runtime.sql.update(
        "INSERT INTO pool_follow(id,account_id,pool_id) VALUES (?,?,?)",
        UUID.fromString("00000000-0000-4000-8000-000000000211"),
        follower,
        POOL);

    when(http.page(phase))
        .thenReturn(providerPage(phase, directDetail ? calendar.outerHtml() : finalCalendar));
    when(http.page(table))
        .thenReturn(providerPage(table, lnvTableGroup("903") + lnvTableGroup("904")));
    String fullDetail = lnvDetailHtml(true);
    Document partialDetail = Jsoup.parse(fullDetail);
    partialDetail.getElementById("Content_Main_LB_SetsPartials").remove();
    OngoingStubbing<ProviderResponse> matchRead = when(http.page(changed));
    if (directDetail) {
      matchRead =
          matchRead.thenAnswer(
              request -> {
                assertThat(publicRead("/matches/" + changedMatch).at("/match").has("result"))
                    .isFalse();
                return providerPage(changed, partialDetail.outerHtml());
              });
    }
    matchRead.thenAnswer(
        request -> {
          JsonNode publicMatch = publicRead("/matches/" + changedMatch);
          assertThat(publicMatch.at("/match/result/state").asString()).isEqualTo("final");
          assertThat(publicMatch.at("/match/result/homeSets").asInt()).isEqualTo(1);
          assertThat(publicMatch.at("/match/result/awaySets").asInt()).isEqualTo(3);
          assertThat(publicMatch.has("sets")).isFalse();
          String page =
              delayedPoints && observations.instant().isBefore(pointsPublishedAt)
                  ? partialDetail.outerHtml()
                  : fullDetail;
          return providerPage(changed, page);
        });
    CountDownLatch routineStarted = new CountDownLatch(1);
    CountDownLatch releaseRoutine = new CountDownLatch(1);
    if (overrun || pointsOverlap) {
      when(http.page(unchanged))
          .thenAnswer(
              request -> {
                holdReply(routineStarted, releaseRoutine);
                return providerPage(unchanged, lnvDetailHtml(false));
              });
    }
    if (detailDue) {
      when(http.postPage(eq(changed), any(), eq(StandardCharsets.UTF_8)))
          .thenAnswer(
              request -> {
                assertLnvPoints(changedMatch);
                throw new UncheckedIOException(new IOException("Synthetic unavailable document"));
              });
    }
    URI index = URI.create("https://www.lnv.fr/xml/calendrier-LAM.xml");
    when(http.page(index))
        .thenThrow(new UncheckedIOException(new IOException("Synthetic unavailable index")));

    CollectionBackend.ControlWork control = currentControl();
    CollectPassage passage =
        passage(
            CompetitionSourceFixture.sources(
                CompetitionSourceFixture.unavailableCatalogs(),
                reader,
                lifecycle,
                Clock.systemUTC()));
    TaskScheduler timer = mock(TaskScheduler.class);
    when(timer.getClock()).thenReturn(clock);
    new AcquisitionScheduler(
            timer,
            Runnable::run,
            lifecycle,
            mock(DiscoverSeasonSources.class),
            passage,
            mock(QualifySource.class))
        .start();
    Runnable competitionTick = poll(timer, "0 */5 * * * *");

    // When
    Runnable runPrimary =
        () ->
            lifecycle.runCycle(
                CONTROL,
                null,
                control.revision(),
                null,
                cycle -> {
                  UUID cycleId = cycle.getCycle().id();
                  if (overrun) {
                    // Model an occupied interval without waiting for a real overrun.
                    runtime.sql.update(
                        "UPDATE collection_cycle SET started_at=? WHERE id=?",
                        Timestamp.from(totalObservedAt.minusSeconds(1)),
                        cycleId);
                  }
                  assertThat(
                          backend.targets(cycleId, 0).items().stream()
                              .filter(target -> target.kind() == CollectionTargetKindEnum.DETAILS)
                              .map(CollectionBackend.Target::matchId)
                              .toList())
                      .containsExactlyElementsOf(dueDetails);
                  passage.execute(cycle);
                });

    if (overrun) {
      try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
        Future<?> primary = worker.submit(runPrimary);
        try {
          assertThat(routineStarted.await(20, TimeUnit.SECONDS)).isTrue();
          supplierTime.set(pointsPublishedAt);
          // The live primary allows a proposal, but no independent work is eligible.
          competitionTick.run();
          assertThat(admissionResponses)
              .containsExactly(HttpStatus.CREATED, HttpStatus.CREATED, HttpStatus.CONFLICT);
          assertThat(primary.isDone()).isFalse();
          CollectionBackend.ControlWork held = currentControl();
          assertThat(held.runningCycleId()).isNotNull();
          assertThat(held.runningFastCycleId()).isNull();
          verify(http).page(changed);
          assertThat(publicRead("/matches/" + changedMatch).has("sets")).isFalse();
        } finally {
          supplierTime.set(clock.instant());
          releaseRoutine.countDown();
        }
        primary.get(20, TimeUnit.SECONDS);
      }
    } else {
      runPrimary.run();
    }

    // Then
    verify(http, times(directDetail ? 2 : 1)).page(changed);
    verify(http, times(overrun ? 1 : 0)).page(unchanged);
    verify(http, times(detailDue ? 1 : 0)).postPage(eq(changed), any(), eq(StandardCharsets.UTF_8));
    verify(http).page(table);
    if (delayedPoints) {
      JsonNode totalOnly = publicRead("/matches/" + changedMatch);
      assertThat(totalOnly.at("/match/result/observedAt").asString())
          .isEqualTo(totalObservedAt.toString());
      assertThat(totalOnly.has("sets")).isFalse();

      if (pointsOverlap) {
        // Freeze the held detail before the other pool becomes eligible for this callback.
        runtime.sql.update("UPDATE sporting_pool SET catalog_eligible=FALSE WHERE id=?", POOL);
        runtime.sql.update("UPDATE sporting_pool SET standings_url=NULL WHERE id=?", other);
        runtime.sql.update(
            """
            UPDATE collection_result SET last_attempt_at=?
            WHERE control_id=? AND scope_id IN (?,?) AND stage IN ('CALENDAR','STANDINGS')
              AND phase='ACQUISITION'
            """,
            Timestamp.from(clock.instant().plus(Duration.ofMinutes(5))),
            CONTROL,
            POOL,
            other);
        runtime.sql.update(
            "DELETE FROM collection_result WHERE control_id=? AND scope_id=? AND stage='DETAILS'",
            CONTROL,
            unchangedMatch);
        CollectionBackend.ControlWork current = currentControl();
        try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
          Future<?> primary =
              worker.submit(
                  () ->
                      lifecycle.runCycle(
                          CONTROL,
                          null,
                          current.revision(),
                          null,
                          owned -> {
                            assertThat(backend.targets(owned.getCycle().id(), 0).items())
                                .extracting(CollectionBackend.Target::scopeId)
                                .containsExactly(unchangedMatch);
                            passage.execute(owned);
                          }));
          try {
            assertThat(routineStarted.await(15, TimeUnit.SECONDS)).isTrue();
            runtime.sql.update("UPDATE sporting_pool SET catalog_eligible=TRUE WHERE id=?", POOL);
            supplierTime.set(pointsPublishedAt);
            verify(http).page(phase);
            verify(http).page(index);
            verify(http).page(unchanged);
            verifyNoMoreInteractions(http);
            assertThat(Duration.between(totalObservedAt, clock.instant()))
                .isBetween(Duration.ofMinutes(5), Duration.ofMinutes(10));
            supplierTime.set(clock.instant());

            // When
            competitionTick.run();

            // Then
            assertLnvPoints(changedMatch);
            assertThat(primary.isDone()).isFalse();
            verify(http, times(2)).page(changed);
            verifyNoMoreInteractions(http);
            CollectionBackend.ControlWork work = currentControl();
            assertThat(work.runningCycleId()).isNotNull();
            assertThat(work.runningFastCycleId()).isNull();
            assertThat(
                    runtime.sql.queryForList(
                        """
                        SELECT target.kind || ':' || target.scope_id::text || ':' || target.points_follow_up::text
                        FROM collection_control AS control
                        JOIN collection_target AS target ON target.cycle_id = control.current_fast_cycle_id
                        WHERE control.id=? ORDER BY target.kind
                        """,
                        String.class,
                        CONTROL))
                .containsExactly(
                    "DETAILS:" + changedMatch + ":true",
                    "STANDINGS_AFTER_FINAL_SCORE:" + POOL + ":false");
            competitionTick.run();
            assertThat(admissionResponses).endsWith(HttpStatus.CREATED, HttpStatus.CONFLICT);
            verifyNoMoreInteractions(http);
          } finally {
            releaseRoutine.countDown();
          }
          primary.get(20, TimeUnit.SECONDS);
          assertThat(runtime.completedPassages(CONTROL)).hasSize(2);
        }
      } else {
        supplierTime.set(clock.instant());
        long admissions = count(HttpMethod.POST, "/ingestion/collection-cycles");

        // When
        competitionTick.run();

        // Then
        assertThat(count(HttpMethod.POST, "/ingestion/collection-cycles"))
            .isEqualTo(admissions + 1);
        assertLnvPoints(changedMatch);
        competitionTick.run();
      }
      verify(http, times(2)).page(changed);
      verify(http, never()).postPage(eq(changed), any(), eq(StandardCharsets.UTF_8));
    }
    assertLnvPoints(changedMatch);
    JsonNode retained = publicRead("/matches/" + unchangedMatch);
    assertThat(retained.at("/match/result/awaySets").asInt()).isEqualTo(3);
    assertThat(retained.has("sets")).isEqualTo(overrun || pointsOverlap);
    assertThat(
            runtime.sql.queryForList(
                "SELECT family FROM notification WHERE account_id=? AND match_id=?",
                String.class,
                follower,
                changedMatch))
        .containsExactly("PLAIN_RESULT");
  }

  private CollectionBackend.ControlWork currentControl() {
    return lifecycle.work().controls().stream()
        .filter(control -> control.id().equals(CONTROL))
        .findFirst()
        .orElseThrow();
  }

  private CollectionBackend.Target calendarTarget(
      List<CollectionBackend.Target> targets, UUID pool) {
    return targets.stream()
        .filter(
            target ->
                target.kind() == CollectionTargetKindEnum.CALENDAR && pool.equals(target.poolId()))
        .findFirst()
        .orElseThrow();
  }

  private void assertLnvPoints(UUID match) {
    JsonNode publicMatch = publicRead("/matches/" + match);
    assertThat(publicMatch.at("/sets/items").size()).isEqualTo(4);
    assertThat(publicMatch.at("/sets/items/0/home").asInt()).isEqualTo(25);
    assertThat(publicMatch.at("/sets/items/3/away").asInt()).isEqualTo(25);
  }

  @ParameterizedTest(name = "The second phase becomes eligible on the next callback: {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "An admitted LNV phase publishes its score and points while other calendars can be held")
  void publishesIndependentLnvPhaseWhileCalendarResponseIsHeld(boolean nextTick) throws Exception {
    // Given
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    URI origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    String phaseA = "/CompetitionMatches.aspx?ID=901&PID=902";
    String phaseB = "/CompetitionMatches.aspx?ID=901&PID=905";
    String phaseC = "/CompetitionMatches.aspx?ID=901&PID=906";
    String detailA = "/MatchStatistics.aspx?mID=990&ID=901&CID=903&PID=902";
    String detailB = "/MatchStatistics.aspx?mID=991&ID=901&CID=904&PID=905";
    String detailC = "/MatchStatistics.aspx?mID=992&ID=901&CID=907&PID=906";
    String tableB = "/CompetitionStandings.aspx?ID=901&PID=905";
    UUID other =
        setupLnvPools(
            URI.create("https://lnv-web.dataproject.com/CompetitionHome.aspx?ID=901"),
            origin.resolve(phaseA),
            origin.resolve(phaseA));
    runtime.sql.update("UPDATE sporting_pool SET standings_url=NULL");
    runtime.sql.update(
        "UPDATE sporting_pool SET reference='905', calendar_url=?, standings_url=? WHERE id=?",
        origin.resolve(phaseB).toString(),
        nextTick ? null : origin.resolve(tableB).toString(),
        other);
    UUID third = UUID.fromString("00000000-0000-4000-8000-000000000199");
    if (!nextTick) {
      addLnvPool(third, "907");
      runtime.sql.update(
          "UPDATE sporting_pool SET reference='906', calendar_url=? WHERE id=?",
          origin.resolve(phaseC).toString(),
          third);
    }
    String calendar =
        "<title>Alterna VOLSTAR 2026/2027</title>"
            + new ClassPathResource("acquisition/lnv/calendar.html")
                .getContentAsString(StandardCharsets.UTF_8);
    String calendarB =
        calendar
            .replace("903", "904")
            .replace("PID=902", "PID=905")
            .replace("990", "991")
            .replace("SetCasa\">3", "SetCasa\">1")
            .replace("SetOspiti\">1", "SetOspiti\">3");
    String calendarC =
        calendar.replace("903", "907").replace("PID=902", "PID=906").replace("990", "992");
    Document earlier = Jsoup.parse(calendarB, origin.resolve(phaseB).toString());
    earlier.select("[id$=_LB_SetCasa], [id$=_LB_SetOspiti]").remove();
    Clock clock = Clock.systemUTC();
    CollectorLifecycle.AdmittedCycle seed = lifecycle.admit(CONTROL, null, 0, null);
    CollectionBackend.Target target =
        calendarTarget(backend.targets(seed.getCycle().id(), 0).items(), other);
    LnvAcquisition.Calendar earlierMatch =
        lnvReader(mock(ProviderHttpClient.class), clock)
            .fromPage(earlier, origin.resolve(phaseB), clock.instant())
            .calendar(target);
    SportingObservation.CalendarOutcome accepted =
        sporting.calendar(other, context(seed, seed.nextReadOrdinal()), earlierMatch.observation());
    assertThat(accepted.acceptedCount()).isOne();
    UUID matchB = accepted.outcomes().getFirst().resourceId();
    // Keep the known match and its table outside their regular read opportunities.
    Instant recentAttempt = clock.instant().plus(Duration.ofMinutes(5));
    List<CollectionStageEnum> roles =
        nextTick
            ? List.of(CollectionStageEnum.DETAILS)
            : List.of(CollectionStageEnum.DETAILS, CollectionStageEnum.STANDINGS);
    for (CollectionStageEnum stage : roles) {
      backend.record(
          seed.getCycle().id(),
          new CollectionBackend.Result(
              stage == CollectionStageEnum.DETAILS ? matchB : other,
              stage,
              CollectionPhaseEnum.ACQUISITION,
              seed.nextReadOrdinal(),
              recentAttempt,
              CollectionOutcomeEnum.SUCCESS,
              null,
              null,
              null,
              null));
    }
    backend.record(
        seed.getCycle().id(),
        new CollectionBackend.Result(
            SOURCE,
            CollectionStageEnum.DISCOVERY,
            CollectionPhaseEnum.ACQUISITION,
            seed.nextReadOrdinal(),
            Instant.now(),
            CollectionOutcomeEnum.SUCCESS,
            null,
            null,
            3L,
            0L));
    lifecycle.complete(seed, Instant.now());
    if (nextTick) {
      runtime.sql.update("UPDATE sporting_pool SET catalog_eligible=FALSE WHERE id=?", other);
    }

    UUID follower = UUID.fromString("00000000-0000-4000-8000-000000000210");
    runtime.sql.update("DELETE FROM account WHERE id=?", follower);
    runtime.sql.update(
        "INSERT INTO account(id,issuer,subject,username,email) VALUES (?,?,?,?,?)",
        follower,
        runtime.issuer(),
        "phase-follower",
        "Phase_Follower",
        "phase-follower@example.invalid");
    runtime.sql.update(
        "INSERT INTO pool_follow(id,account_id,pool_id) VALUES (?,?,?)",
        UUID.fromString("00000000-0000-4000-8000-000000000212"),
        follower,
        other);

    String detail =
        lnvDetailHtml(false)
            .replace("Home>1", "Home>3")
            .replace("Guest>3", "Guest>1")
            .replace("25/23 20/25 20/25 20/25", "25/23 25/20 20/25 25/20");
    CountDownLatch held = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    List<String> exchanges = new CopyOnWriteArrayList<>();
    AtomicInteger active = new AtomicInteger();
    AtomicInteger peak = new AtomicInteger();
    server.createContext(
        "/",
        exchange -> {
          try (exchange) {
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            String route = exchange.getRequestURI().toString();
            exchanges.add(route);
            String response;
            if (route.equals(phaseA)) {
              holdReply(held, release);
              response = calendar;
            } else if (route.equals(phaseB)) {
              assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
              response = calendarB;
            } else if (route.equals(phaseC)) {
              assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
              response = calendarC;
            } else if (route.equals(detailA) || route.equals(detailC)) {
              response = detail;
            } else if (route.equals(detailB)) {
              assertPublicScore(other, 1, 3);
              response = lnvDetailHtml(false);
            } else if (route.equals(tableB)) {
              assertLnvPoints(matchB);
              response = lnvTableGroup("904");
            } else {
              throw new IOException("Unexpected LNV request for " + route);
            }
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
          } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException("Controlled LNV peer interrupted", stopped);
          } finally {
            active.decrementAndGet();
          }
        });
    List<String> origins = List.of(origin.toString());
    AcquisitionProperties limits =
        new AcquisitionProperties(
            origins,
            origins,
            origins,
            Duration.ofSeconds(15),
            16000,
            0,
            2,
            1,
            null,
            Duration.ofSeconds(15),
            null,
            null,
            List.of(),
            null,
            null,
            null);
    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    try (ExecutorService peers = Executors.newVirtualThreadPerTaskExecutor();
        ExecutorService passages = Executors.newVirtualThreadPerTaskExecutor();
        ProviderHttpClient http =
            acquisitionConfiguration(meters).lnvProviderClient(limits, lifecycle)) {
      server.setExecutor(peers);
      server.start();
      DiscoverSeasonSources discovery =
          new DiscoverSeasonSources(
              CompetitionSourceFixture.sources(http, lnvReader(http, clock), lifecycle, clock),
              backend,
              lifecycle,
              clock);
      CollectPassage passage =
          new CollectPassage(
              backend,
              sporting,
              discovery.getSources(),
              mock(ClubGeocoder.class),
              lifecycle,
              clock,
              new CollectionStageMapperImpl(),
              meters,
              Tracer.NOOP);
      TaskScheduler timer = mock(TaskScheduler.class);
      when(timer.getClock()).thenReturn(Clock.systemUTC());
      new AcquisitionScheduler(
              timer, passages::execute, lifecycle, discovery, passage, mock(QualifySource.class))
          .start();
      Runnable competitionTick = poll(timer, "0 */5 * * * *");

      // When
      Instant primaryTick = clock.instant();
      competitionTick.run();
      assertThat(held.await(15, TimeUnit.SECONDS)).isTrue();
      Instant started = nextTick ? clock.instant() : primaryTick;
      if (nextTick) {
        assertThat(
                runtime.sql.queryForList(
                    """
                    SELECT target.scope_id FROM collection_control AS control
                    JOIN collection_target AS target ON target.cycle_id=control.current_cycle_id
                    WHERE control.id=? AND target.kind='CALENDAR'
                    """,
                    UUID.class,
                    CONTROL))
            .containsExactly(POOL);
        runtime.sql.update("UPDATE sporting_pool SET catalog_eligible=TRUE WHERE id=?", other);
        competitionTick.run();
      }

      // Then
      AtomicReference<Instant> visible = new AtomicReference<>();
      Runnable observeB =
          () -> {
            assertPublicScore(other, 1, 3);
            assertLnvPoints(matchB);
            visible.compareAndSet(null, clock.instant());
          };
      Instant released;
      try {
        await().atMost(Duration.ofSeconds(6)).untilAsserted(observeB::run);
      } catch (ConditionTimeoutException pendingDetails) {
        // Release both responses so the reference run still measures every exchange.
      } finally {
        released = clock.instant();
        release.countDown();
      }
      await()
          .atMost(Duration.ofSeconds(15))
          .untilAsserted(
              () -> {
                observeB.run();
                assertPublicScore(POOL, 3, 1);
                if (!nextTick) {
                  assertPublicScore(third, 3, 1);
                }
                assertThat(runtime.completedPassages(CONTROL))
                    .doesNotContain(seed.getCycle().id())
                    .hasSize(nextTick ? 2 : 1);
              });
      if (nextTick) {
        assertThat(exchanges).containsExactlyInAnyOrder(phaseA, phaseB, detailA, detailB);
        assertThat(
                runtime.sql.queryForList(
                    """
                    SELECT target.scope_id FROM collection_control AS control
                    JOIN collection_target AS target ON target.cycle_id=control.current_fast_cycle_id
                    WHERE control.id=? AND target.kind='CALENDAR'
                    """,
                    UUID.class,
                    CONTROL))
            .containsExactly(other);
      } else {
        assertThat(exchanges)
            .containsExactlyInAnyOrder(phaseA, phaseB, phaseC, detailA, detailB, detailC, tableB)
            .containsSubsequence(phaseB, detailB, phaseC, tableB);
        assertThat(
                publicRead("/pools/" + other + "/standings")
                    .at("/rows/0/statistics/Points")
                    .asString())
            .isEqualTo("7");
      }
      assertThat(
              runtime.sql.queryForList(
                  "SELECT family FROM notification WHERE account_id=? AND match_id=?",
                  String.class,
                  follower,
                  matchB))
          .containsExactly("PLAIN_RESULT");
      assertThat(
              meters.find("collection.provider.exchange").tag("provider", "lnv").counters().stream()
                  .mapToDouble(Counter::count)
                  .sum())
          .isEqualTo(exchanges.size());
      log.info(
          "LNV qualification public B score and points +{} ms, release A and C +{} ms, requests={}, peak={}",
          Duration.between(started, visible.get()).toMillis(),
          Duration.between(started, released).toMillis(),
          exchanges.size(),
          peak.get());
      assertThat(visible.get())
          .as("B publishes points before the held GETs are released")
          .isBefore(released);
      assertThat(peak).hasValue(2);
    } finally {
      server.stop(0);
      meters.close();
    }
  }

  private void assertPublicScore(UUID pool, int homeSets, int awaySets) {
    JsonNode result =
        publicRead("/matches?poolId=" + pool + "&category=completed&timeZone=Europe/Paris")
            .at("/days/0/pools/0/matches/0/result");
    assertResult(result, homeSets, awaySets);
  }

  private static void assertResult(JsonNode result, int homeSets, int awaySets) {
    assertThat(result.path("state").asString()).isEqualTo("final");
    assertThat(result.path("homeSets").asInt(-1)).isEqualTo(homeSets);
    assertThat(result.path("awaySets").asInt(-1)).isEqualTo(awaySets);
  }

  private UUID setupLnvPools(URI root, URI phase, URI table) {
    UUID second = UUID.fromString("00000000-0000-4000-8000-000000000198");
    runtime.sql.update(
        "UPDATE sporting_pack SET provider='LNV', organizer_reference='901', reference='901'");
    runtime.sql.update(
        """
        UPDATE sporting_pool SET provider='LNV', organizer_reference='901', competition_reference='901',
                group_reference='903',reference='902',calendar_url=?,standings_url=? WHERE id=?
        """,
        phase.toString(),
        table.toString(),
        POOL);
    addLnvPool(second, "904");
    runtime.sql.update(
        "UPDATE collection_source_binding SET provider='LNV', organizer_reference='901',accepted_url=? WHERE id=?",
        root.toString(),
        SOURCE);
    runtime.sql.update("UPDATE collection_control SET family='LNV' WHERE id=?", CONTROL);
    return second;
  }

  private void addLnvPool(UUID pool, String group) {
    runtime.sql.update(
        """
        INSERT INTO sporting_pool(id,season_id,pack_id,provider,organizer_reference,competition_reference,
          group_reference,reference,source_name,division_id,format,gender,setting_division_id,setting_format,
          setting_gender,calendar_url,standings_url)
              SELECT ?,season_id,pack_id,provider,organizer_reference,competition_reference,?,'902',
                'Synthetic pool',division_id,format,gender,setting_division_id,setting_format,
          setting_gender,calendar_url,standings_url FROM sporting_pool WHERE id=?
        """,
        pool,
        group,
        POOL);
  }

  private LnvObservationReader lnvReader(ProviderHttpClient http, Clock clock) {
    AcquisitionProperties properties =
        new AcquisitionProperties(
            List.of(),
            List.of(),
            List.of(),
            Duration.ofSeconds(3),
            8192,
            1,
            1,
            10,
            Duration.ofSeconds(1),
            Duration.ZERO,
            null,
            null,
            List.of(
                new DocumentTeamAssociation(2026, "901", "001", "HOME XML"),
                new DocumentTeamAssociation(2026, "901", "002", "AWAY XML")),
            null,
            null,
            null);
    return new LnvObservationReader(
        http,
        new LnvStandingsParser(),
        new LnvDetailParser(),
        new LnvDocumentReferences(),
        properties,
        clock);
  }

  private String lnvSharedPage(URI table, int points) throws IOException {
    Document fixture =
        Jsoup.parse(
            new ClassPathResource("acquisition/lnv/calendar.html")
                .getContentAsString(StandardCharsets.UTF_8)
                .replace("23:30", "19:30"));
    Element firstGroup = fixture.getElementById("Content_Main_903");
    String secondGroup =
        firstGroup
            .outerHtml()
            .replace("903", "904")
            .replace("990", "991")
            .replace("17/10/2026", "18/10/2026")
            .replace("fixture_", "second_");
    fixture.body().append(secondGroup);
    for (String group : List.of("903", "904")) {
      fixture.getElementById("Content_Main_" + group).append(lnvTable(points));
    }
    fixture.body().appendElement("a").attr("href", table.toString()).text("Standings");
    return fixture.outerHtml();
  }

  private String lnvTableGroup(String group) {
    return "<div id=Content_Main_" + group + ">" + lnvTable(7) + "</div>";
  }

  private String lnvTable(int points) {
    return """
        <table class=rgMasterTable>
        <thead><tr><th>Equipe</th><th>Points</th></tr></thead>
        <tbody><tr><td>Home team</td><td>%d</td></tr></tbody></table>
        """
        .formatted(points);
  }

  private String lnvDetailHtml(boolean tabs) {
    String sporting =
        """
        <span id=Content_Main_LBL_WonSetHome>1</span><span id=Content_Main_LBL_WonSetGuest>3</span>
        <span id=Content_Main_LB_SetsPartials>25/23 20/25 20/25 20/25</span>
        """;
    return tabs
        ? sporting
            + """
        <form method=post><input type=hidden id=State name=State value='{}'>
        <input type=hidden name=Fixture value=first><input type=hidden name=Fixture value=second>
        <ul id=Sheet><li class=rtsLI>Scoresheet</li></ul>
        <ul id=Statistics><li class=rtsLI>DataVolley</li></ul></form><script>
        $create(Telerik.Web.UI.RadTabStrip, {"_postBackReference":"__doPostBack('sheet','arguments')","clientStateFieldID":"State","tabData":[{}]}, null, null, $get("Sheet"));
        $create(Telerik.Web.UI.RadTabStrip, {"tabData":[]}, null, null, $get("Statistics"));
        </script>
        """
        : sporting;
  }

  private String lnvIndexMatch(String date, String code) {
    return """
        <Match><EquipeDomicile>HOME XML</EquipeDomicile><EquipeExterieur>AWAY XML</EquipeExterieur>
        <Date>%s</Date><CodeMatch>%s</CodeMatch></Match>
        """
        .formatted(date, code);
  }

  private void holdReply(CountDownLatch started, CountDownLatch release)
      throws InterruptedException {
    started.countDown();
    assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
  }

  private JsonNode publicRead(String path) {
    String body =
        RestClient.create(runtime.baseUrl()).get().uri(path).retrieve().body(String.class);
    return transport.api().getJsonMapper().readTree(body);
  }

  @Test
  @DisplayName(
      "A lost FFVB calendar acknowledgement preserves the official table without replaying the write")
  void preservesIndependentFfvbStandings() {
    // Given

    runtime.sql.update(
        "UPDATE sporting_pool SET calendar_url=?,standings_url=? WHERE id=?",
        FFVB_POOL,
        FFVB_POOL,
        POOL);
    String page =
        FfvbCalendarFixture.group("POOL", "M1")
            .replace(
                "25-21",
                """
      25-21<form method=post action="/ffvbapp/resu/ffvolley_fdme.php?saison=2026/2027&codent=SYNTHETIC&codmatch=M1"></form>""");
    FfvbControlFixture.Read read = ffvb.read(CONTROL, target -> POOL.equals(target.scopeId()));
    loseCalendarAcknowledgement = true;

    // When
    readFfvbPage(read, page);

    // Then
    assertThat(loseCalendarAcknowledgement).isFalse();
    assertPublicScore(POOL, 3, 0);
    assertThat(
            runtime.sql.queryForMap(
                "SELECT outcome,obtained_count,rejected_count FROM collection_result WHERE scope_id=? AND stage='CALENDAR' AND phase='INTEGRATION'",
                POOL))
        .containsEntry("outcome", "UNCONFIRMED")
        .containsEntry("obtained_count", null)
        .containsEntry("rejected_count", null);
    assertThat(
            runtime.sql.queryForList(
                "SELECT reference FROM sporting_match WHERE home_sets=3 AND away_sets=0 AND document_match_code=reference AND scoresheet_url IS NOT NULL",
                String.class))
        .containsExactly("M1");
    assertThat(
            runtime.sql.queryForList(
                "SELECT source_name FROM sporting_standing_row ORDER BY row_index", String.class))
        .containsExactly("Home", "Away");
    assertThat(
            runtime
                .sql
                .queryForObject(
                    "SELECT table_observed_at FROM sporting_standings WHERE pool_id=?",
                    OffsetDateTime.class,
                    POOL)
                .toInstant())
        .isEqualTo(NOW);

    // A standings-only deduction changes the official points without replaying the score.
    String standings = "/pools/" + POOL + "/standings";
    assertThat(publicRead(standings).at("/rows/0/statistics/Points").asString()).isEqualTo("3");
    FfvbControlFixture.Read penalty =
        ffvb.read(CONTROL, target -> target.kind() == CollectionTargetKindEnum.STANDINGS);
    readFfvbPage(penalty, page.replace("Home</td><td>3", "Home</td><td>2"));
    assertThat(publicRead(standings).at("/rows/0/statistics/Points").asString()).isEqualTo("2");
    assertPublicScore(POOL, 3, 0);
    assertThat(requests.stream().filter(r -> r.path().endsWith("/calendar-observations")))
        .hasSize(1);
  }

  @Test
  @DisplayName(
      "Partial FFVB corrections restore the original score on the same match and preserve its neighbor")
  void correctsOnlyVerifiedFfvbFixtures() {
    // Given
    runtime.sql.update("UPDATE sporting_pool SET calendar_url=? WHERE id=?", FFVB_POOL, POOL);
    FfvbControlFixture.Read seed = calendarRead();
    SportingObservation.Match previous =
        new SportingObservation.Match(
            "M1",
            team("Home", "001"),
            team("Away", "002"),
            SportingObservation.Facts.builder()
                .localDate(JsonNullable.of(LocalDate.of(2026, 12, 20)))
                .result(
                    JsonNullable.of(
                        new SportingObservation.Result(ResultStateEnum.FINAL, 3, 1, null)))
                .build(),
            null);
    SportingObservation.Match retained = ffvbMatch("M2", LocalDate.of(2026, 12, 21));
    SportingObservation.CalendarOutcome first =
        sporting.calendar(
            POOL,
            calendarContext(seed),
            new SportingObservation.Calendar(
                true, List.of(previous, retained), List.of(), List.of()));
    seed.finish();
    UUID match = first.outcomes().getFirst().resourceId();
    assertResult(publicRead("/matches/" + match).at("/match/result"), 3, 1);
    FfvbControlFixture.Read correction = calendarRead();
    String html =
        FfvbCalendarFixture.group("POOL", "M1")
            + "<table><tr><td colspan=12>Journée 02</td></tr><tr><td>M2</td><td>missing</td></tr></table>";

    // When
    readFfvbPage(correction, html);
    assertResult(publicRead("/matches/" + match).at("/match/result"), 3, 0);
    String restored =
        html.replace("<td>0</td><td>25-20,25-19,25-21", "<td>1</td><td>25-20,19-25,25-19,25-21");
    readFfvbPage(calendarRead(), restored);

    // Then
    assertResult(publicRead("/matches/" + match).at("/match/result"), 3, 1);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT id FROM sporting_match WHERE reference='M1'", UUID.class))
        .isEqualTo(match);
    assertThat(
            runtime.sql.queryForList(
                "SELECT reference FROM sporting_match WHERE present ORDER BY reference",
                String.class))
        .containsExactly("M1", "M2");
  }

  @Test
  @DisplayName("Equivalent FFVB layouts submit the same match facts under separate grants")
  void normalizesEquivalentFfvbCalendars() {
    // Given
    runtime.sql.update("UPDATE sporting_pool SET calendar_url=? WHERE id=?", FFVB_POOL, POOL);
    String split = FfvbCalendarFixture.group("POOL", "M1");
    String merged =
        split
            .replace("20/12/26", "20/12/2026")
            .replace("<td>3</td><td>0</td>", "<td colspan=2>3/0</td>")
            .replace("25-20,25-19,25-21", "25:20,25:19,25:21");
    assertThat(merged).isNotEqualTo(split);

    // When
    readFfvbPage(calendarRead(), split);
    readFfvbPage(calendarRead(), merged);

    // Then
    List<JsonNode> calendars =
        requests.stream()
            .filter(request -> request.path().endsWith("/calendar-observations"))
            .map(request -> transport.api().getJsonMapper().readTree(request.body()))
            .toList();
    assertThat(calendars)
        .hasSize(2)
        .allSatisfy(
            calendar -> {
              assertThat(calendar.get("complete").asBoolean()).isTrue();
              assertThat(calendar.get("failures").isEmpty()).isTrue();
            });
    JsonNode first = calendars.getFirst();
    JsonNode second = calendars.getLast();
    assertThat(first.at("/context/cycleId")).isNotEqualTo(second.at("/context/cycleId"));
    assertThat(first.at("/matches/0/nativeMatchReference").asString()).isEqualTo("M1");
    assertResult(first.at("/matches/0/facts/result"), 3, 0);
    assertThat(first.at("/matches/0/facts/sets").size()).isEqualTo(3);
    assertThat(second.get("matches")).isEqualTo(first.get("matches"));
  }

  @Test
  @DisplayName("Carries acknowledged admission and read order into the sporting write")
  void admitsBeforeReading() {
    // Given
    FfvbControlFixture.Read read = calendarRead();
    CollectorLifecycle.AdmittedCycle context = read.cycle();
    assertThat(context.getCycle().state()).isEqualTo(CollectionCycleStateEnum.RUNNING);
    assertThat(context.getCycle().cycleOrder()).isPositive();

    // When
    passage(calendar("M1", LocalDate.of(2026, 10, 24))).execute(context);

    // Then
    assertThat(count(HttpMethod.GET, "/ingestion/collection-cycles/" + context.getCycle().id()))
        .isZero();
    assertThat(count(HttpMethod.POST, "/ingestion/collection-cycles")).isEqualTo(1);
    assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM collection_cycle", Integer.class))
        .isEqualTo(1);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT accepted_read_ordinal FROM sporting_match", Long.class))
        .isEqualTo(calendarContext(read).readOrdinal());
    assertThat(
            runtime.sql.queryForObject(
                "SELECT accepted_cycle_order FROM sporting_match", Long.class))
        .isEqualTo(context.getCycle().cycleOrder());
    assertThat(
            transport
                .api()
                .getJsonMapper()
                .readTree(
                    requests.stream()
                        .filter(request -> request.path().endsWith("/calendar-observations"))
                        .findFirst()
                        .orElseThrow()
                        .body())
                .at("/context/readOrdinal")
                .asLong())
        .isEqualTo(calendarContext(read).readOrdinal());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "Only backend-admitted initial imports suppress the real result announcement allowance")
  void trustsBackendImportMode(boolean initialImport) {
    // Given
    FfvbControlFixture.Read seed = calendarRead();
    sporting.calendar(POOL, calendarContext(seed), calendar("M1", LocalDate.of(2026, 10, 24)));
    seed.finish();
    FfvbControlFixture.Read read;
    UUID request = UUID.fromString("00000000-0000-4000-8000-000000000198");
    if (initialImport) {
      runtime.sql.update(
          "UPDATE sporting_season SET collection_state='PREPARING' WHERE id=?", SEASON);
      runtime.sql.update(
          "UPDATE collection_control SET request_id=?, requested_mode='INITIAL_IMPORT' WHERE id=?",
          request,
          CONTROL);
      runtime.sql.update(
          "INSERT INTO collection_request_source(control_id,source_binding_id) VALUES (?,?)",
          CONTROL,
          SOURCE);
      long revision =
          lifecycle.work().controls().stream()
              .filter(control -> CONTROL.equals(control.id()))
              .findFirst()
              .orElseThrow()
              .revision();
      read = ffvb.read(lifecycle.admit(CONTROL, null, revision, request), this::calendarTarget);
    } else {
      read = calendarRead();
    }
    SportingObservation.Match finalMatch =
        new SportingObservation.Match(
            "M1",
            team("Home", "000192"),
            team("Away", "000193"),
            SportingObservation.Facts.builder()
                .localDate(JsonNullable.of(LocalDate.of(2026, 10, 24)))
                .result(
                    JsonNullable.of(
                        new SportingObservation.Result(ResultStateEnum.FINAL, 3, 1, null)))
                .build(),
            null);

    // When
    SportingObservation.CalendarOutcome outcome =
        sporting.calendar(
            POOL,
            calendarContext(read),
            new SportingObservation.Calendar(true, List.of(finalMatch), List.of(), List.of()));

    // Then
    assertThat(read.cycle().getCycle().mode())
        .isEqualTo(initialImport ? CollectionModeEnum.INITIAL_IMPORT : CollectionModeEnum.PERIODIC);
    assertThat(outcome.acceptedCount()).isEqualTo(1);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT result_processed FROM match_announcement", Boolean.class))
        .isTrue();
    assertThat(
            runtime.sql.queryForObject(
                "SELECT result_composition FROM match_announcement", String.class))
        .isEqualTo(initialImport ? null : "PLAIN_RESULT");
    JsonNode sent =
        transport.api().getJsonMapper().readTree(requests.getLast().body()).get("context");
    assertThat(sent.propertyNames())
        .containsExactlyInAnyOrder("cycleId", "readOrdinal", "observedAt");
  }

  @Test
  @DisplayName(
      "A complete real F02 refusal remains rejected initial coverage through the collector")
  void reportsRejectedInitialIntegration() {
    // Given
    UUID request = UUID.fromString("00000000-0000-4000-8000-000000000198");
    runtime.sql.update(
        "UPDATE sporting_season SET collection_state='PREPARING' WHERE id=?", SEASON);
    runtime.sql.update(
        "UPDATE collection_control SET request_id=?,requested_mode='INITIAL_IMPORT' WHERE id=?",
        request,
        CONTROL);
    runtime.sql.update(
        "INSERT INTO collection_request_source(control_id,source_binding_id) VALUES (?,?)",
        CONTROL,
        SOURCE);
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, request);
    ffvb.authorize(cycle);
    runtime.sql.update("UPDATE sporting_pool SET setting_format='_4X4' WHERE id=?", POOL);

    // When
    passage(calendar("M1", LocalDate.of(2026, 10, 24))).execute(cycle);

    // Then
    assertThat(
            runtime.sql.queryForMap(
                "SELECT outcome,obtained_count,rejected_count,reason_type FROM collection_result WHERE scope_id=? AND stage='CALENDAR' AND phase='INTEGRATION'",
                POOL))
        .containsEntry("outcome", "FAILED")
        .containsEntry("obtained_count", 0L)
        .containsEntry("rejected_count", 1L)
        .containsEntry("reason_type", "urn:blockout:problem:unprocessable-content");
    assertThat(
            runtime.sql.queryForObject(
                "SELECT status FROM collection_initial_coverage WHERE scope_id=? AND stage='CALENDAR' AND phase='INTEGRATION'",
                String.class,
                POOL))
        .isEqualTo("REJECTED");
    assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Integer.class))
        .isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"technical", "context"})
  @DisplayName("Generated validation transport retains the actual unavailable or refused category")
  void retainsValidationFailureCategory(String category) {
    // Given
    runtime.sql.update(
        "UPDATE sporting_season SET collection_state='PREPARING' WHERE id=?", SEASON);
    runtime.sql.update(
        "UPDATE collection_source_binding SET locked=FALSE,launched=FALSE,accepted_url=NULL,candidate_url='https://www.ffvbbeach.org/ffvbapp/resu/',validation_state='PENDING' WHERE id=?",
        SOURCE);
    CollectorLifecycle.AdmittedCycle validation = lifecycle.admit(null, SOURCE, 0, null);
    ffvb.authorize(validation);
    URI reasonType = URI.create("urn:blockout:acquisition:" + category);

    // When
    lifecycle.validate(
        validation,
        new CollectionBackend.Validation(
            validation.getCycle().id(),
            SourceValidationStateEnum.INVALID,
            Instant.now(),
            null,
            "Synthetic candidate failure",
            reasonType));

    // Then
    assertThat(
            runtime.sql.queryForObject(
                "SELECT reason_type FROM collection_source_binding WHERE id=?",
                String.class,
                SOURCE))
        .isEqualTo(reasonType.toString());
    assertThat(
            runtime.sql.queryForObject(
                "SELECT completed_at IS NOT NULL FROM collection_cycle WHERE id=?",
                Boolean.class,
                validation.getCycle().id()))
        .isTrue();
  }

  @Test
  @DisplayName("A collected response cannot create sporting data after its incarnation is replaced")
  void refusesCollectedResponseAfterReplacement() {
    // Given
    FfvbControlFixture.Read seed = calendarRead();
    sporting.calendar(
        POOL, calendarContext(seed), calendar("RETAINED", LocalDate.of(2026, 10, 24)));
    seed.finish();
    CollectorLifecycle.AdmittedCycle context = calendarRead().cycle();
    beforeCalendar =
        () ->
            backend.register(
                backend.current().revision(),
                UUID.fromString("00000000-0000-4000-8000-000000000199"));

    // When
    passage(calendar("LATE", LocalDate.of(2026, 10, 25))).execute(context);

    // Then
    assertThat(lifecycle.isActive()).isFalse();
    assertThat(runtime.sql.queryForList("SELECT reference FROM sporting_match", String.class))
        .containsExactly("RETAINED");
    assertThat(
            runtime.sql.queryForObject(
                "SELECT COUNT(*) FROM sporting_participation", Integer.class))
        .isEqualTo(2);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT outcome FROM collection_result WHERE scope_id=? AND stage='CALENDAR' AND phase='ACQUISITION'",
                String.class,
                POOL))
        .isEqualTo("SUCCESS");
    assertThat(
            count(
                HttpMethod.PUT,
                "/ingestion/collection-cycles/" + context.getCycle().id() + "/completion"))
        .isZero();
  }

  @Test
  @DisplayName("A closed grant cannot regress the match or rekey a later postponement")
  void ordersReadsWithoutRekeyingIdentity() {
    // Given
    FfvbControlFixture.Read seed = calendarRead();
    SportingObservation.CalendarOutcome first =
        sporting.calendar(POOL, calendarContext(seed), calendar("M1", LocalDate.of(2026, 10, 25)));
    UUID match = first.outcomes().getFirst().resourceId();
    seed.finish();
    SportingObservation.Calendar oldCalendar =
        new SportingObservation.Calendar(
            true,
            List.of(
                new SportingObservation.Match(
                    "M1",
                    team("Home", "000192"),
                    team("Away", "000193"),
                    SportingObservation.Facts.builder()
                        .localDate(JsonNullable.of(LocalDate.of(2026, 10, 24)))
                        .venueName(JsonNullable.of("Late synthetic venue"))
                        .build(),
                    null)),
            List.of(),
            List.of());

    // When
    assertThatThrownBy(() -> sporting.calendar(POOL, calendarContext(seed), oldCalendar))
        .isInstanceOfSatisfying(
            CollectionBackendFailure.class,
            failure ->
                assertThat(failure.getKind()).isEqualTo(CollectionBackendFailure.Kind.CONFLICT));
    assertThat(runtime.sql.queryForObject("SELECT local_date FROM sporting_match", LocalDate.class))
        .isEqualTo(LocalDate.of(2026, 10, 25));
    FfvbControlFixture.Read current = calendarRead();
    SportingObservation.CalendarOutcome postponed =
        sporting.calendar(
            POOL, calendarContext(current), calendar("M1", LocalDate.of(2026, 11, 1)));

    // Then
    assertThat(runtime.sql.queryForObject("SELECT venue_name FROM sporting_match", String.class))
        .isNull();
    assertThat(postponed.outcomes().getFirst().resourceId()).isEqualTo(match);
    assertThat(postponed.outcomes().getFirst().homeTeamId())
        .isEqualTo(first.outcomes().getFirst().homeTeamId());
    assertThat(postponed.outcomes().getFirst().awayTeamId())
        .isEqualTo(first.outcomes().getFirst().awayTeamId());
    assertThat(runtime.sql.queryForObject("SELECT local_date FROM sporting_match", LocalDate.class))
        .isEqualTo(LocalDate.of(2026, 11, 1));
    assertThat(
            runtime.sql.queryForObject(
                "SELECT season_id FROM sporting_pool WHERE id=?", UUID.class, POOL))
        .isEqualTo(SEASON);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT COUNT(*) FROM sporting_participation", Integer.class))
        .isEqualTo(2);
    assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Integer.class))
        .isEqualTo(1);
  }

  @Test
  @DisplayName(
      "Incarnation replacement waits for the sporting commit and rejects subsequent old work")
  void fencesThroughSportingCommit() throws Exception {
    // Given
    FfvbControlFixture.Read seed = calendarRead();
    UUID match =
        sporting
            .calendar(POOL, calendarContext(seed), calendar("M1", LocalDate.of(2026, 10, 24)))
            .outcomes()
            .getFirst()
            .resourceId();
    seed.finish();
    FfvbControlFixture.Read current = calendarRead();
    CollectorLifecycle.AdmittedCycle context = current.cycle();
    long revision = backend.current().revision();
    try (Connection blocker = runtime.sql.getDataSource().getConnection();
        ExecutorService workers = Executors.newFixedThreadPool(2)) {
      blocker.setAutoCommit(false);
      int blockerPid = lockMatch(blocker, match);
      try {
        Future<SportingObservation.Outcome> accepting =
            workers.submit(
                () ->
                    sporting.detail(
                        match,
                        calendarContext(current),
                        SportingObservation.Facts.builder()
                            .localDate(JsonNullable.of(LocalDate.of(2026, 10, 25)))
                            .build()));
        int acceptingPid = awaitBlockedBy(blockerPid);
        UUID next = UUID.fromString("00000000-0000-4000-8000-000000000199");
        Future<CollectionBackend.Runtime> replacing =
            workers.submit(() -> backend.register(revision, next));

        // When
        try {
          awaitBlockedBy(acceptingPid);
        } finally {
          blocker.commit();
        }
        assertThat(accepting.get(10, TimeUnit.SECONDS).outcome())
            .isEqualTo(ObservationOutcomeEnum.ACCEPTED);
        assertThat(replacing.get(10, TimeUnit.SECONDS).incarnationId()).isEqualTo(next);

        // Then
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT local_date FROM sporting_match WHERE id=?", LocalDate.class, match))
            .isEqualTo(LocalDate.of(2026, 10, 25));
        assertThatThrownBy(
                () ->
                    sporting.calendar(
                        POOL,
                        calendarContext(current),
                        calendar("LATE", LocalDate.of(2026, 10, 26))))
            .isInstanceOfSatisfying(
                CollectionBackendFailure.class,
                failure ->
                    assertThat(failure.getKind())
                        .isEqualTo(CollectionBackendFailure.Kind.CONFLICT));
        assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Integer.class))
            .isEqualTo(1);
        assertThatThrownBy(
                () ->
                    sporting.detail(
                        match,
                        calendarContext(current),
                        SportingObservation.Facts.builder()
                            .localDate(JsonNullable.of(LocalDate.of(2026, 10, 26)))
                            .build()))
            .isInstanceOfSatisfying(
                CollectionBackendFailure.class,
                failure ->
                    assertThat(failure.getKind())
                        .isEqualTo(CollectionBackendFailure.Kind.CONFLICT));
        assertThatThrownBy(
                () ->
                    backend.record(
                        context.getCycle().id(),
                        new CollectionBackend.Result(
                            POOL,
                            CollectionStageEnum.CALENDAR,
                            CollectionPhaseEnum.INTEGRATION,
                            calendarContext(current).readOrdinal(),
                            Instant.now(),
                            CollectionOutcomeEnum.SUCCESS,
                            null,
                            null,
                            1L,
                            0L)))
            .isInstanceOfSatisfying(
                CollectionBackendFailure.class,
                failure ->
                    assertThat(failure.getKind())
                        .isEqualTo(CollectionBackendFailure.Kind.CONFLICT));
        assertThatThrownBy(() -> lifecycle.complete(context, Instant.now()))
            .isInstanceOfSatisfying(
                CollectionBackendFailure.class,
                failure ->
                    assertThat(failure.getKind())
                        .isEqualTo(CollectionBackendFailure.Kind.CONFLICT));
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT local_date FROM sporting_match WHERE id=?", LocalDate.class, match))
            .isEqualTo(LocalDate.of(2026, 10, 25));
        assertThat(
                runtime.sql.queryForObject("SELECT COUNT(*) FROM collection_result", Integer.class))
            .isZero();
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT c.incarnation_id <> r.incarnation_id AND c.completed_at IS NULL FROM collection_cycle c CROSS JOIN collector_runtime r WHERE c.id=? AND r.id=1",
                    Boolean.class,
                    context.getCycle().id()))
            .isTrue();
      } finally {
        blocker.rollback();
      }
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 2, 3})
  @DisplayName("Every calendar item retains its runtime fence through its independent commit")
  void fencesEachCalendarCommit(int blockedItem) throws Exception {
    // Given
    FfvbControlFixture.Read seed = calendarRead();
    List<SportingObservation.Match> initial =
        IntStream.rangeClosed(1, 3)
            .mapToObj(index -> ffvbMatch("M" + index, LocalDate.of(2026, 10, 24)))
            .toList();
    sporting.calendar(
        POOL,
        calendarContext(seed),
        new SportingObservation.Calendar(true, initial, List.of(), List.of()));
    List<SportingObservation.Match> updated =
        IntStream.rangeClosed(1, 3)
            .mapToObj(index -> ffvbMatch("M" + index, LocalDate.of(2026, 10, 25)))
            .toList();
    UUID blocked =
        runtime.sql.queryForObject(
            "SELECT id FROM sporting_match WHERE reference=?", UUID.class, "M" + blockedItem);
    seed.finish();
    FfvbControlFixture.Read current = calendarRead();
    long revision = backend.current().revision();
    try (Connection blocker = runtime.sql.getDataSource().getConnection();
        ExecutorService workers = Executors.newFixedThreadPool(2)) {
      blocker.setAutoCommit(false);
      int blockerPid = lockMatch(blocker, blocked);
      try {
        Future<SportingObservation.CalendarOutcome> accepting =
            workers.submit(
                () ->
                    sporting.calendar(
                        POOL,
                        calendarContext(current),
                        new SportingObservation.Calendar(true, updated, List.of(), List.of())));
        int acceptingPid = awaitBlockedBy(blockerPid);
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT COUNT(*) FROM sporting_match WHERE local_date=?",
                    Integer.class,
                    LocalDate.of(2026, 10, 25)))
            .isEqualTo(blockedItem - 1);
        UUID next = UUID.fromString("00000000-0000-4000-8000-000000000199");
        Future<CollectionBackend.Runtime> replacing =
            workers.submit(() -> backend.register(revision, next));

        // When
        try {
          awaitBlockedBy(acceptingPid);
        } finally {
          blocker.commit();
        }
        SportingObservation.CalendarOutcome outcome = accepting.get(10, TimeUnit.SECONDS);
        assertThat(replacing.get(10, TimeUnit.SECONDS).incarnationId()).isEqualTo(next);

        // Then
        assertThat(outcome.acceptedCount()).isEqualTo(blockedItem);
        assertThat(outcome.rejectedCount()).isEqualTo(3 - blockedItem);
        assertThat(outcome.absenceReconciled()).isFalse();
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT COUNT(*) FROM sporting_match WHERE local_date=?",
                    Integer.class,
                    LocalDate.of(2026, 10, 25)))
            .isEqualTo(blockedItem);
        assertCompletedCalendar(seed);
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT COUNT(*) FROM sporting_match WHERE present=TRUE", Integer.class))
            .isEqualTo(3);
      } finally {
        blocker.rollback();
      }
    }
  }

  @Test
  @DisplayName("Final empty-calendar reconciliation retains the runtime fence through commit")
  void fencesFinalAbsenceCommit() throws Exception {
    // Given
    FfvbControlFixture.Read seed = calendarRead();
    UUID match =
        sporting
            .calendar(POOL, calendarContext(seed), calendar("RETAINED", LocalDate.of(2026, 10, 24)))
            .outcomes()
            .getFirst()
            .resourceId();
    seed.finish();
    FfvbControlFixture.Read current = calendarRead();
    long revision = backend.current().revision();
    try (Connection blocker = runtime.sql.getDataSource().getConnection();
        ExecutorService workers = Executors.newFixedThreadPool(2)) {
      blocker.setAutoCommit(false);
      int blockerPid = lockMatch(blocker, match);
      try {
        Future<SportingObservation.CalendarOutcome> finalizing =
            workers.submit(
                () ->
                    sporting.calendar(
                        POOL,
                        calendarContext(current),
                        new SportingObservation.Calendar(true, List.of(), List.of(), List.of())));
        int finalizingPid = awaitBlockedBy(blockerPid);
        assertThat(runtime.sql.queryForObject("SELECT present FROM sporting_match", Boolean.class))
            .isTrue();
        UUID next = UUID.fromString("00000000-0000-4000-8000-000000000199");
        Future<CollectionBackend.Runtime> replacing =
            workers.submit(() -> backend.register(revision, next));

        // When
        try {
          awaitBlockedBy(finalizingPid);
        } finally {
          blocker.commit();
        }
        assertThat(finalizing.get(10, TimeUnit.SECONDS).absenceReconciled()).isTrue();
        assertThat(replacing.get(10, TimeUnit.SECONDS).incarnationId()).isEqualTo(next);

        // Then
        assertThat(runtime.sql.queryForObject("SELECT present FROM sporting_match", Boolean.class))
            .isFalse();
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT COUNT(*) FROM sporting_participation WHERE current=TRUE",
                    Integer.class))
            .isZero();
        assertCompletedCalendar(current);
        assertThatThrownBy(
                () ->
                    sporting.calendar(
                        POOL,
                        calendarContext(current),
                        calendar("LATE", LocalDate.of(2026, 10, 26))))
            .isInstanceOf(CollectionBackendFailure.class);
        assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Integer.class))
            .isEqualTo(1);
      } finally {
        blocker.rollback();
      }
    }
  }

  @Test
  @DisplayName("Closing a grant during a match commit prevents old absence reconciliation")
  void closesCalendarBeforeFinalization() throws Exception {
    // Given
    FfvbControlFixture.Read seed = calendarRead();
    SportingObservation.Match retained = ffvbMatch("M2", LocalDate.of(2026, 10, 24));
    SportingObservation.Match first = ffvbMatch("M1", LocalDate.of(2026, 10, 24));
    UUID match =
        sporting
            .calendar(
                POOL,
                calendarContext(seed),
                new SportingObservation.Calendar(
                    true, List.of(first, retained), List.of(), List.of()))
            .outcomes()
            .getFirst()
            .resourceId();
    seed.finish();
    FfvbControlFixture.Read current = calendarRead();
    try (Connection blocker = runtime.sql.getDataSource().getConnection();
        ExecutorService workers = Executors.newFixedThreadPool(2)) {
      blocker.setAutoCommit(false);
      int blockerPid = lockMatch(blocker, match);
      try {
        Future<SportingObservation.CalendarOutcome> older =
            workers.submit(
                () ->
                    sporting.calendar(
                        POOL,
                        calendarContext(current),
                        calendar("M1", LocalDate.of(2026, 10, 25))));
        int olderPid = awaitBlockedBy(blockerPid);
        Future<?> closing = workers.submit(current::finish);

        // When
        try {
          awaitBlockedBy(olderPid);
        } finally {
          blocker.commit();
        }
        SportingObservation.CalendarOutcome oldOutcome = older.get(10, TimeUnit.SECONDS);
        closing.get(10, TimeUnit.SECONDS);

        // Then
        assertThat(oldOutcome.acceptedCount()).isEqualTo(1);
        assertThat(oldOutcome.absenceReconciled()).isFalse();
        assertCompletedCalendar(seed);
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT present FROM sporting_match WHERE reference='M2'", Boolean.class))
            .isTrue();
        FfvbControlFixture.Read newer = calendarRead();
        SportingObservation.CalendarOutcome newOutcome =
            sporting.calendar(
                POOL,
                calendarContext(newer),
                new SportingObservation.Calendar(
                    true,
                    List.of(ffvbMatch("M1", LocalDate.of(2026, 10, 26)), retained),
                    List.of(),
                    List.of()));
        assertThat(newOutcome.absenceReconciled()).isTrue();
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT local_date FROM sporting_match WHERE id=?", LocalDate.class, match))
            .isEqualTo(LocalDate.of(2026, 10, 26));
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT COUNT(*) FROM sporting_match WHERE present=TRUE", Integer.class))
            .isEqualTo(2);
        assertCompletedCalendar(newer);
      } finally {
        blocker.rollback();
      }
    }
  }

  private void assertCompletedCalendar(FfvbControlFixture.Read read) {
    assertThat(
            runtime.sql.queryForMap(
                "SELECT completed_cycle_order, completed_read_ordinal FROM sporting_pool WHERE id=?",
                POOL))
        .containsEntry("completed_cycle_order", read.cycle().getCycle().cycleOrder())
        .containsEntry("completed_read_ordinal", calendarContext(read).readOrdinal());
  }

  /**
   * Holds only the selected sporting row so an actual owner transaction waits after its fence.
   *
   * @param connection caller-owned manual transaction, released by commit or rollback
   * @param match retained match to block
   * @return exact blocker connection PID
   * @throws java.sql.SQLException when the disposable database cannot acquire the row lock
   */
  private int lockMatch(Connection connection, UUID match) throws java.sql.SQLException {
    int pid;
    try (java.sql.Statement statement = connection.createStatement();
        java.sql.ResultSet result = statement.executeQuery("SELECT pg_backend_pid()")) {
      assertThat(result.next()).isTrue();
      pid = result.getInt(1);
    }
    try (java.sql.PreparedStatement lock =
        connection.prepareStatement("SELECT id FROM sporting_match WHERE id=? FOR UPDATE")) {
      lock.setObject(1, match);
      lock.executeQuery().close();
    }
    return pid;
  }

  /**
   * Observes an actual PostgreSQL blocking edge rather than inferring ordering from elapsed time.
   *
   * @param blockerPid exact connection holding the conflicting root
   * @return connection whose lock wait has been observed
   */
  private int awaitBlockedBy(int blockerPid) {
    List<Integer> blocked =
        await()
            .atMost(Duration.ofSeconds(10))
            .until(
                () ->
                    runtime.sql.queryForList(
                        "SELECT pid FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                        Integer.class,
                        blockerPid),
                pids -> !pids.isEmpty());
    assertThat(blocked).hasSize(1);
    return blocked.getFirst();
  }

  private FfvbControlFixture.Read calendarRead() {
    return ffvb.read(CONTROL, this::calendarTarget);
  }

  private boolean calendarTarget(CollectionBackend.Target target) {
    return target.kind() == CollectionTargetKindEnum.CALENDAR && POOL.equals(target.scopeId());
  }

  private SportingObservation.Context calendarContext(FfvbControlFixture.Read read) {
    return read.context(POOL, CollectionTargetKindEnum.CALENDAR, NOW);
  }

  private void readFfvbPage(FfvbControlFixture.Read read, String page) {
    FfvbCalendarFixture.readPage(
        read.grants(), passage(Map.of()).observations(read.cycle()), page, NOW);
    read.finish();
  }

  private CollectPassage passage(SportingObservation.Calendar calendar) {
    return passage(
        CompetitionSourceFixture.synthetic(
            (observations, target, ordinal) ->
                observations.submitCalendar(target, ordinal, calendar, NOW, () -> {})));
  }

  private CollectPassage passage(Map<CollectionProviderEnum, CompetitionSource> sources) {
    return passage(sources, new SimpleMeterRegistry());
  }

  private CollectPassage passage(
      Map<CollectionProviderEnum, CompetitionSource> sources, SimpleMeterRegistry meters) {
    return new CollectPassage(
        backend,
        sporting,
        sources,
        mock(ClubGeocoder.class),
        lifecycle,
        Clock.systemUTC(),
        new CollectionStageMapperImpl(),
        meters,
        Tracer.NOOP);
  }

  /**
   * Creates an attributable single-match calendar without optional provider facts.
   *
   * @param reference native match identity
   * @param date proposed known date
   * @return complete synthetic calendar
   */
  private SportingObservation.Calendar calendar(String reference, LocalDate date) {
    return new SportingObservation.Calendar(
        true, List.of(ffvbMatch(reference, date)), List.of(), List.of());
  }

  /**
   * Creates an exact FFVB participant, retaining its leading-zero club reference.
   *
   * @param name source team label
   * @param club exact native club reference
   * @return synthetic participant proposal
   */
  private SportingObservation.Team team(String name, String club) {
    return new SportingObservation.Team(name, null, club, null);
  }

  /**
   * Carries only the admitted identity and read attribution; mode/order remain backend-owned.
   *
   * @param cycle real F01 admission
   * @param ordinal allocated before the synthetic supplier read
   * @return generated-client application context
   */
  private SportingObservation.Context context(
      CollectorLifecycle.AdmittedCycle cycle, long ordinal) {
    return new SportingObservation.Context(cycle.getCycle().id(), ordinal, NOW, null);
  }

  /**
   * Counts generated requests to the selected backend resource.
   *
   * @param method exact HTTP method
   * @param path exact canonical resource
   * @return number of observed attempts
   */
  private long count(HttpMethod method, String path) {
    return requests.stream()
        .filter(request -> request.method() == method && request.path().equals(path))
        .count();
  }

  private enum FinalScorePath {
    CALENDAR_OFF_CADENCE,
    CALENDAR_WITH_DELAYED_POINTS,
    CALENDAR_WITH_DUE_DETAIL,
    CALENDAR_WITH_INDEPENDENT_PASSAGE,
    CALENDAR_WITH_OVERRUN,
    DIRECT_DETAIL
  }

  /**
   * One recorded native exchange; JSON is decoded only by assertions that inspect a payload.
   *
   * @param method actual HTTP method
   * @param path canonical resource path, without credentials
   * @param body synthetic request bytes supplied by the native interceptor
   */
  private record Request(HttpMethod method, String path, byte[] body) {}
}
