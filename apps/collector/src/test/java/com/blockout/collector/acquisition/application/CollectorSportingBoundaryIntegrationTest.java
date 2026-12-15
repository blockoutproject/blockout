package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.CollectionCycleFixture.poll;
import static com.blockout.collector.acquisition.application.SportingObservationFixture.ffvbMatch;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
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

import com.blockout.collector.acquisition.ffvb.FfvbDiscovery;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.acquisition.lnv.LnvDetailParser;
import com.blockout.collector.acquisition.lnv.LnvDiscovery;
import com.blockout.collector.acquisition.lnv.LnvDocumentReferences;
import com.blockout.collector.acquisition.lnv.LnvObservationReader;
import com.blockout.collector.acquisition.lnv.LnvStandingsParser;
import com.blockout.collector.config.AcquisitionConfiguration;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.config.AcquisitionProperties.DocumentTeamAssociation;
import com.blockout.collector.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ResultStateEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import com.blockout.collector.ingestion.IngestionTestClient;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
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
@DisplayName("Real collector-to-sporting admission, fencing and uncertainty")
class CollectorSportingBoundaryIntegrationTest {
  private static final UUID SEASON = UUID.fromString("00000000-0000-4000-8000-000000000192");
  private static final UUID POOL = UUID.fromString("00000000-0000-4000-8000-000000000195");
  private static final UUID SOURCE = UUID.fromString("00000000-0000-4000-8000-000000000196");
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000197");
  private static final Instant NOW = Instant.parse("2026-10-24T12:00:00Z");
  private static CollectorSportingRuntime runtime;
  private final List<Request> requests = new CopyOnWriteArrayList<>();
  private final List<HttpStatusCode> admissionResponses = new CopyOnWriteArrayList<>();
  private final AtomicBoolean loseResponse = new AtomicBoolean();
  private Runnable beforeCalendar = () -> {};
  private String lostPath;
  private IngestionTestClient transport;
  private CollectionBackend backend;
  private SportingBackend sporting;
  private CollectorLifecycle lifecycle;

  /**
   * Starts one real backend for the suite, after explicit packaging and migration.
   *
   * @throws Exception when the required local runtime is unavailable
   */
  @BeforeAll
  static void startBackend() throws Exception {
    runtime = new CollectorSportingRuntime();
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
              if (request.getMethod() == HttpMethod.POST
                  && path.equals("/ingestion/collection-cycles")) {
                admissionResponses.add(response.getStatusCode());
              }
              if (path.equals(lostPath)
                  && request.getMethod() != HttpMethod.GET
                  && loseResponse.compareAndSet(true, false)) {
                try (response) {
                  assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
                  throw new IOException(
                      "Synthetic lost acknowledgement after actual backend commit");
                }
              }
              return response;
            });
    backend = transport.collectionBackend();
    sporting = transport.sportingBackend();
    lifecycle = new CollectorLifecycle(backend);
    lifecycle.start();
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
  @DisplayName(
      "Discovers a partial FFVB catalogue and all three LNV championships before activation")
  void discoversCataloguesBeforeActivation() {
    // Given
    URI ffvbEntry = URI.create("https://www.ffvb.org/120-37-1-Championnats-Regionaux");
    URI ffvbSource =
        URI.create("https://www.ffvbbeach.org/ffvbapp/resu/vbspo_home.php?codent=LIRA");
    ProviderPages http = mock(ProviderPages.class);
    doThrow(new UncheckedIOException(new IOException("Unpublished synthetic entry")))
        .when(http)
        .page(any());
    doThrow(new UncheckedIOException(new IOException("Unpublished synthetic entry")))
        .when(http)
        .currentEntryPage(any());
    doReturn(providerPage(ffvbEntry, "<a href='" + ffvbSource + "'>Ligue</a>"))
        .when(http)
        .currentEntryPage(ffvbEntry);
    ProviderResponse ffvbMenu =
        providerPage(
            ffvbSource,
            """
        <ul id=menu><li><a>Comp&eacute;titions</a><ul><li><a>Regional</a><ul>
          <li><a href='vbspo_calendrier.php?saison=2027/2028&codent=LIRA&poule=AA'>Pool AA</a></li>
          <li><a href='vbspo_calendrier.php?saison=2027/2028&codent=LIRA&division=SERIES'>Series</a></li>
        </ul></li></ul></li></ul>
        """);
    doReturn(ffvbMenu).when(http).currentEntryPage(ffvbSource);
    doReturn(ffvbMenu).when(http).page(ffvbSource);
    lnvCurrentEntry(http, "saforelle-volstar", "Saforelle VOLSTAR", "901", "911", "921");
    lnvCurrentEntry(http, "alterna-volstar", "Alterna VOLSTAR", "902", "912", "922");
    lnvCurrentEntry(http, "volstar-masculine-2", "VOLSTAR Masculine 2", "903", "913", "923");
    Clock clock = Clock.systemUTC();
    DiscoverSeasonSources discovery =
        new DiscoverSeasonSources(
            http, http, new FfvbDiscovery(), new LnvDiscovery(), backend, lifecycle, clock);
    FfvbAcquisition ffvb = mock(FfvbAcquisition.class);
    LnvAcquisition lnv = mock(LnvAcquisition.class);
    CollectPassage passage =
        new CollectPassage(
            backend,
            sporting,
            ffvb,
            lnv,
            mock(ClubSheets.class),
            mock(ClubGeocoder.class),
            discovery,
            lifecycle,
            clock,
            new CollectionStageMapperImpl(),
            new SimpleMeterRegistry(),
            Tracer.NOOP,
            new FfvbPassageActivity());

    // When
    discovery.currentFfvbEntries();
    discovery.currentLnvEntries();
    List<CollectionBackend.ControlWork> preparation =
        lifecycle.work().controls().stream()
            .filter(control -> control.seasonState() == CollectionSeasonStateEnum.PREPARING)
            .toList();
    assertThat(preparation).hasSize(2).allMatch(CollectionBackend.ControlWork::enabled);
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
                """
        SELECT p.reference FROM sporting_pool p JOIN sporting_pack k ON k.id=p.pack_id
        WHERE p.season_id=? AND p.provider='FFVB' AND k.reference='Regional'
        """,
                String.class,
                season))
        .containsExactly("AA");
    assertThat(
            runtime.sql.queryForMap(
                """
                SELECT c.complete, c.last_complete_read_at, r.outcome, r.reason
                FROM collection_source_binding s
                JOIN sporting_catalog c ON c.source_id=s.id
                JOIN collection_result r ON r.scope_id=s.id
                WHERE s.season_id=? AND s.provider='FFVB'
                  AND r.stage='DISCOVERY' AND r.phase='ACQUISITION'
                """,
                season))
        .containsEntry("complete", false)
        .containsEntry("last_complete_read_at", null)
        .containsEntry("outcome", "PARTIAL")
        .containsEntry("reason", "FFVB calendar link has no pool or shared round");
    assertThat(
            runtime.sql.queryForList(
                "SELECT reference FROM sporting_pool WHERE season_id=? AND provider='LNV'",
                String.class,
                season))
        .containsExactlyInAnyOrder("911", "912", "913");
    verifyNoInteractions(ffvb, lnv);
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
    DiscoverSeasonSources discovery =
        new DiscoverSeasonSources(
            http, http, new FfvbDiscovery(), new LnvDiscovery(), backend, lifecycle, clock);
    CollectPassage passage =
        new CollectPassage(
            backend,
            sporting,
            mock(FfvbAcquisition.class),
            reader,
            mock(ClubSheets.class),
            mock(ClubGeocoder.class),
            discovery,
            lifecycle,
            clock,
            new CollectionStageMapperImpl(),
            new SimpleMeterRegistry(),
            Tracer.NOOP,
            new FfvbPassageActivity());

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
                        lnvPublicRead("/pools/" + other + "/standings")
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
        known = lnvPublicRead("/matches/" + knownMatch);
        heldStandings =
            List.of(POOL, other).stream()
                .map(
                    pool ->
                        lnvPublicRead("/pools/" + pool + "/standings")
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
            lnvPublicRead("/matches/" + createdMatch)
                .get("documents")
                .valueStream()
                .map(document -> document.get("kind").asString())
                .toList())
        .containsExactly("information", "scoresheet");
    assertThat(
            lnvPublicRead("/matches/" + knownMatch)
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
                assertThat(lnvPublicRead("/matches/" + changedMatch).at("/match").has("result"))
                    .isFalse();
                return providerPage(changed, partialDetail.outerHtml());
              });
    }
    matchRead.thenAnswer(
        request -> {
          JsonNode publicMatch = lnvPublicRead("/matches/" + changedMatch);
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
    CollectPassage passage = passage(mock(FfvbAcquisition.class), reader);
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
          assertThat(lnvPublicRead("/matches/" + changedMatch).has("sets")).isFalse();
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
      JsonNode totalOnly = lnvPublicRead("/matches/" + changedMatch);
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
            verifyNoMoreInteractions(http);
          } finally {
            releaseRoutine.countDown();
          }
          primary.get(20, TimeUnit.SECONDS);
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
    JsonNode retained = lnvPublicRead("/matches/" + unchangedMatch);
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
    JsonNode publicMatch = lnvPublicRead("/matches/" + match);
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
              assertPublicLnvScore(other, 1, 3);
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
            null,
            Duration.ofSeconds(15),
            null,
            null,
            null,
            List.of());
    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    try (ExecutorService peers = Executors.newVirtualThreadPerTaskExecutor();
        ExecutorService passages = Executors.newVirtualThreadPerTaskExecutor();
        ProviderHttpClient http = new AcquisitionConfiguration(meters).lnvProviderClient(limits)) {
      server.setExecutor(peers);
      server.start();
      DiscoverSeasonSources discovery =
          new DiscoverSeasonSources(
              http, http, new FfvbDiscovery(), new LnvDiscovery(), backend, lifecycle, clock);
      CollectPassage passage =
          new CollectPassage(
              backend,
              sporting,
              mock(FfvbAcquisition.class),
              lnvReader(http, clock),
              mock(ClubSheets.class),
              mock(ClubGeocoder.class),
              discovery,
              lifecycle,
              clock,
              new CollectionStageMapperImpl(),
              meters,
              Tracer.NOOP,
              new FfvbPassageActivity());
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
            assertPublicLnvScore(other, 1, 3);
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
                assertPublicLnvScore(POOL, 3, 1);
                if (!nextTick) {
                  assertPublicLnvScore(third, 3, 1);
                }
                assertThat(
                        runtime.sql.queryForObject(
                            """
                            SELECT cycle.id<>? AND cycle.completed_at IS NOT NULL
                              AND cycle.interruption_reason IS NULL
                            FROM collection_control AS control
                            JOIN collection_cycle AS cycle ON cycle.id=control.current_cycle_id
                            WHERE control.id=?
                            """,
                            Boolean.class,
                            seed.getCycle().id(),
                            CONTROL))
                    .isTrue();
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
                lnvPublicRead("/pools/" + other + "/standings")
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

  private void assertPublicLnvScore(UUID pool, int homeSets, int awaySets) {
    JsonNode result =
        lnvPublicRead("/matches?poolId=" + pool + "&category=completed&timeZone=Europe/Paris")
            .at("/days/0/pools/0/matches/0/result");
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
            Duration.ofSeconds(1),
            Duration.ZERO,
            null,
            null,
            null,
            List.of(
                new DocumentTeamAssociation(2026, "901", "001", "HOME XML"),
                new DocumentTeamAssociation(2026, "901", "002", "AWAY XML")));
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

  private JsonNode lnvPublicRead(String path) {
    String body =
        RestClient.create(runtime.baseUrl()).get().uri(path).retrieve().body(String.class);
    return transport.api().getJsonMapper().readTree(body);
  }

  @Test
  @DisplayName("Uses acknowledged admission and allocates the sporting order before the provider")
  void admitsBeforeReading() {
    // Given
    lostPath = "/ingestion/collection-cycles";
    CollectorLifecycle.AdmittedCycle context = lifecycle.admit(CONTROL, null, 0, null);
    FfvbAcquisition provider = mock(FfvbAcquisition.class);
    FfvbAcquisition.Resource resource = mock(FfvbAcquisition.Resource.class);
    when(provider.read(any()))
        .thenAnswer(
            call -> {
              assertThat(context.getCycle().state()).isEqualTo(CollectionCycleStateEnum.RUNNING);
              assertThat(context.getCycle().cycleOrder()).isPositive();
              assertThat(
                      count(
                          HttpMethod.GET,
                          "/ingestion/collection-cycles/" + context.getCycle().id()))
                  .isZero();
              // Discovery consumed 1; this probe returns 3 only if calendar allocation preceded
              // read.
              assertThat(context.nextReadOrdinal()).isEqualTo(3);
              return resource;
            });
    when(resource.calendar(any()))
        .thenReturn(new ProviderObservation<>(calendar("M1", LocalDate.of(2026, 10, 24)), NOW));

    // When
    passage(provider).execute(context);

    // Then
    assertThat(count(HttpMethod.POST, lostPath)).isEqualTo(1);
    assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM collection_cycle", Integer.class))
        .isEqualTo(1);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT accepted_read_ordinal FROM sporting_match", Long.class))
        .isEqualTo(2);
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
        .isEqualTo(2);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "Only backend-admitted initial imports suppress the real result announcement allowance")
  void trustsBackendImportMode(boolean initialImport) {
    // Given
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
    }
    CollectorLifecycle.AdmittedCycle context =
        lifecycle.admit(CONTROL, null, 0, initialImport ? request : null);
    sporting.calendar(
        POOL,
        context(context, context.nextReadOrdinal()),
        calendar("M1", LocalDate.of(2026, 10, 24)));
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
            context(context, context.nextReadOrdinal()),
            new SportingObservation.Calendar(true, List.of(finalMatch), List.of(), List.of()));

    // Then
    assertThat(context.getCycle().mode())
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
    runtime.sql.update("UPDATE sporting_pool SET setting_format='_4X4' WHERE id=?", POOL);
    FfvbAcquisition provider = mock(FfvbAcquisition.class);
    FfvbAcquisition.Resource resource = mock(FfvbAcquisition.Resource.class);
    when(provider.read(any())).thenReturn(resource);
    when(resource.calendar(any()))
        .thenReturn(new ProviderObservation<>(calendar("M1", LocalDate.of(2026, 10, 24)), NOW));

    // When
    passage(provider).execute(cycle);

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
  @DisplayName("Unconfirmed admission authorizes no provider work or second admission")
  void keepsUnconfirmedAdmissionUnusable() {
    // Given
    lostPath = "/ingestion/collection-cycles";
    loseResponse.set(true);

    // When / Then
    assertThatThrownBy(() -> lifecycle.admit(CONTROL, null, 0, null))
        .isInstanceOfSatisfying(
            CollectionBackendFailure.class,
            failure ->
                assertThat(failure.getKind()).isEqualTo(CollectionBackendFailure.Kind.UNCONFIRMED));
    assertThat(count(HttpMethod.POST, lostPath)).isEqualTo(1);
    assertThat(requests)
        .noneMatch(
            request ->
                request.method() == HttpMethod.GET
                    && request.path().startsWith("/ingestion/collection-cycles/"));
    assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM collection_cycle", Integer.class))
        .isEqualTo(1);
    assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Integer.class))
        .isZero();
  }

  @Test
  @DisplayName(
      "A lost completion acknowledgement preserves backend commit without confirmation reads")
  void retainsCommittedCompletionAfterResponseLoss() {
    // Given
    CollectorLifecycle.AdmittedCycle context = lifecycle.admit(CONTROL, null, 0, null);
    lostPath = "/ingestion/collection-cycles/" + context.getCycle().id() + "/completion";
    loseResponse.set(true);
    Instant completedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);

    // When / Then
    assertThatThrownBy(() -> lifecycle.complete(context, completedAt))
        .isInstanceOf(CollectionBackendFailure.class);
    assertThat(count(HttpMethod.PUT, lostPath)).isEqualTo(1);
    assertThat(count(HttpMethod.GET, "/ingestion/collection-cycles/" + context.getCycle().id()))
        .isZero();
    assertThat(
            runtime.sql.queryForObject(
                "SELECT completed_at = ? FROM collection_cycle WHERE id=?",
                Boolean.class,
                java.sql.Timestamp.from(completedAt),
                context.getCycle().id()))
        .isTrue();
  }

  @Test
  @DisplayName("A collected response cannot create sporting data after its incarnation is replaced")
  void refusesCollectedResponseAfterReplacement() {
    // Given
    CollectorLifecycle.AdmittedCycle context = lifecycle.admit(CONTROL, null, 0, null);
    sporting.calendar(
        POOL,
        context(context, context.nextReadOrdinal()),
        calendar("RETAINED", LocalDate.of(2026, 10, 24)));
    FfvbAcquisition provider = mock(FfvbAcquisition.class);
    FfvbAcquisition.Resource resource = mock(FfvbAcquisition.Resource.class);
    when(provider.read(any())).thenReturn(resource);
    when(resource.calendar(any()))
        .thenReturn(new ProviderObservation<>(calendar("LATE", LocalDate.of(2026, 10, 25)), NOW));
    beforeCalendar =
        () ->
            backend.register(
                backend.current().revision(),
                UUID.fromString("00000000-0000-4000-8000-000000000199"));

    // When
    passage(provider).execute(context);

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
  @DisplayName("Later pre-read order preserves identities through postponement")
  void ordersReadsWithoutRekeyingIdentity() {
    // Given
    CollectorLifecycle.AdmittedCycle context = lifecycle.admit(CONTROL, null, 0, null);
    long older = context.nextReadOrdinal();
    long newer = context.nextReadOrdinal();
    SportingObservation.CalendarOutcome first =
        sporting.calendar(
            POOL, context(context, newer), calendar("M1", LocalDate.of(2026, 10, 25)));
    UUID match = first.outcomes().getFirst().resourceId();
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
    SportingObservation.CalendarOutcome late =
        sporting.calendar(POOL, context(context, older), oldCalendar);
    SportingObservation.CalendarOutcome postponed =
        sporting.calendar(
            POOL,
            context(context, context.nextReadOrdinal()),
            calendar("M1", LocalDate.of(2026, 11, 1)));

    // Then
    assertThat(late.staleCount()).isEqualTo(1);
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
      "Lost sporting acknowledgement retains commits and records uncertainty without replay")
  void preservesUncertainSportingCommit() {
    // Given
    CollectorLifecycle.AdmittedCycle context = lifecycle.admit(CONTROL, null, 0, null);
    lostPath = "/ingestion/pools/" + POOL + "/calendar-observations";
    loseResponse.set(true);
    FfvbAcquisition provider = mock(FfvbAcquisition.class);
    FfvbAcquisition.Resource resource = mock(FfvbAcquisition.Resource.class);
    when(provider.read(any())).thenReturn(resource);
    when(resource.calendar(any()))
        .thenReturn(new ProviderObservation<>(calendar("M1", LocalDate.of(2026, 10, 24)), NOW));

    // When
    passage(provider).execute(context);

    // Then
    assertThat(count(HttpMethod.POST, lostPath)).isEqualTo(1);
    assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Integer.class))
        .isEqualTo(1);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT outcome FROM collection_result WHERE scope_id=? AND stage='CALENDAR' AND phase='ACQUISITION'",
                String.class,
                POOL))
        .isEqualTo("SUCCESS");
    assertThat(
            runtime.sql.queryForObject(
                "SELECT outcome FROM collection_result WHERE scope_id=? AND stage='CALENDAR' AND phase='INTEGRATION'",
                String.class,
                POOL))
        .isEqualTo("UNCONFIRMED");
    assertThat(
            runtime.sql.queryForObject(
                "SELECT completed_at IS NOT NULL FROM collection_cycle WHERE id=?",
                Boolean.class,
                context.getCycle().id()))
        .isTrue();
  }

  @Test
  @DisplayName(
      "Incarnation replacement waits for the sporting commit and rejects subsequent old work")
  void fencesThroughSportingCommit() throws Exception {
    // Given
    CollectorLifecycle.AdmittedCycle context = lifecycle.admit(CONTROL, null, 0, null);
    UUID match =
        sporting
            .calendar(POOL, context(context, 1), calendar("M1", LocalDate.of(2026, 10, 24)))
            .outcomes()
            .getFirst()
            .resourceId();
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
                        context(context, 2),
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
                        POOL, context(context, 3), calendar("LATE", LocalDate.of(2026, 10, 26))))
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
                        context(context, 4),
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
                            5,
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
    CollectorLifecycle.AdmittedCycle context = lifecycle.admit(CONTROL, null, 0, null);
    List<SportingObservation.Match> initial =
        java.util.stream.IntStream.rangeClosed(1, 3)
            .mapToObj(index -> ffvbMatch("M" + index, LocalDate.of(2026, 10, 24)))
            .toList();
    sporting.calendar(
        POOL,
        context(context, 1),
        new SportingObservation.Calendar(true, initial, List.of(), List.of()));
    List<SportingObservation.Match> updated =
        java.util.stream.IntStream.rangeClosed(1, 3)
            .mapToObj(index -> ffvbMatch("M" + index, LocalDate.of(2026, 10, 25)))
            .toList();
    UUID blocked =
        runtime.sql.queryForObject(
            "SELECT id FROM sporting_match WHERE reference=?", UUID.class, "M" + blockedItem);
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
                        context(context, 2),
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
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT completed_read_ordinal FROM sporting_pool WHERE id=?",
                    Long.class,
                    POOL))
            .isEqualTo(1);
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
    CollectorLifecycle.AdmittedCycle context = lifecycle.admit(CONTROL, null, 0, null);
    UUID match =
        sporting
            .calendar(POOL, context(context, 1), calendar("RETAINED", LocalDate.of(2026, 10, 24)))
            .outcomes()
            .getFirst()
            .resourceId();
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
                        context(context, 2),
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
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT completed_read_ordinal FROM sporting_pool WHERE id=?",
                    Long.class,
                    POOL))
            .isEqualTo(2);
        assertThatThrownBy(
                () ->
                    sporting.calendar(
                        POOL, context(context, 3), calendar("LATE", LocalDate.of(2026, 10, 26))))
            .isInstanceOf(CollectionBackendFailure.class);
        assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Integer.class))
            .isEqualTo(1);
      } finally {
        blocker.rollback();
      }
    }
  }

  @Test
  @DisplayName("A newer calendar admitted between item commits prevents old absence finalization")
  void supersedesCalendarBeforeFinalization() throws Exception {
    // Given
    CollectorLifecycle.AdmittedCycle context = lifecycle.admit(CONTROL, null, 0, null);
    SportingObservation.Match retained = ffvbMatch("M2", LocalDate.of(2026, 10, 24));
    SportingObservation.Match first = ffvbMatch("M1", LocalDate.of(2026, 10, 24));
    UUID match =
        sporting
            .calendar(
                POOL,
                context(context, 1),
                new SportingObservation.Calendar(
                    true, List.of(first, retained), List.of(), List.of()))
            .outcomes()
            .getFirst()
            .resourceId();
    try (Connection blocker = runtime.sql.getDataSource().getConnection();
        ExecutorService workers = Executors.newFixedThreadPool(2)) {
      blocker.setAutoCommit(false);
      int blockerPid = lockMatch(blocker, match);
      try {
        Future<SportingObservation.CalendarOutcome> older =
            workers.submit(
                () ->
                    sporting.calendar(
                        POOL, context(context, 2), calendar("M1", LocalDate.of(2026, 10, 25))));
        int olderPid = awaitBlockedBy(blockerPid);
        Future<SportingObservation.CalendarOutcome> newer =
            workers.submit(
                () ->
                    sporting.calendar(
                        POOL,
                        context(context, 3),
                        new SportingObservation.Calendar(
                            true,
                            List.of(ffvbMatch("M1", LocalDate.of(2026, 10, 26)), retained),
                            List.of(),
                            List.of())));

        // When
        try {
          awaitBlockedBy(olderPid);
        } finally {
          blocker.commit();
        }
        SportingObservation.CalendarOutcome oldOutcome = older.get(10, TimeUnit.SECONDS);
        SportingObservation.CalendarOutcome newOutcome = newer.get(10, TimeUnit.SECONDS);

        // Then
        assertThat(oldOutcome.acceptedCount()).isEqualTo(1);
        assertThat(oldOutcome.absenceReconciled()).isFalse();
        assertThat(newOutcome.absenceReconciled()).isTrue();
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT local_date FROM sporting_match WHERE id=?", LocalDate.class, match))
            .isEqualTo(LocalDate.of(2026, 10, 26));
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT COUNT(*) FROM sporting_match WHERE present=TRUE", Integer.class))
            .isEqualTo(2);
        assertThat(
                runtime.sql.queryForObject(
                    "SELECT completed_read_ordinal FROM sporting_pool WHERE id=?",
                    Long.class,
                    POOL))
            .isEqualTo(3);
      } finally {
        blocker.rollback();
      }
    }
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

  /**
   * Builds the real passage with synthetic provider inputs; discovery uses a measured failed read
   * so the already qualified calendar remains eligible, without inventing provider qualification.
   *
   * @param provider controlled supplier boundary for this scenario
   * @return production passage with real admission, sporting and completion clients
   */
  private CollectPassage passage(FfvbAcquisition provider) {
    return passage(provider, mock(LnvAcquisition.class));
  }

  private CollectPassage passage(FfvbAcquisition provider, LnvAcquisition lnv) {
    DiscoverSeasonSources discovery = mock(DiscoverSeasonSources.class);
    when(discovery.catalog(any(), anyBoolean(), any(), any()))
        .thenThrow(new FfvbAcquisitionException("Synthetic unavailable discovery"));
    return new CollectPassage(
        backend,
        sporting,
        provider,
        lnv,
        mock(ClubSheets.class),
        mock(ClubGeocoder.class),
        discovery,
        lifecycle,
        Clock.systemUTC(),
        new CollectionStageMapperImpl(),
        new SimpleMeterRegistry(),
        Tracer.NOOP,
        new FfvbPassageActivity());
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
   * Counts actual generated exchanges, including attempts whose response was intentionally lost.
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
