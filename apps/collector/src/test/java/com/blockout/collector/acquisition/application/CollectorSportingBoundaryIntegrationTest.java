package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.SportingObservationFixture.ffvbMatch;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.ffvb.FfvbDiscovery;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendClient;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendMapperImpl;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationClient;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationMapperImpl;
import com.blockout.collector.acquisition.lnv.LnvDiscovery;
import com.blockout.collector.generated.ingestion.ApiClient;
import com.blockout.collector.generated.ingestion.api.CollectionApi;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.generated.ingestion.api.SportingApi;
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
import com.blockout.collector.generated.ingestion.model.StandingsPublicationStateEnum;
import com.blockout.collector.ingestion.IngestionTestClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import tools.jackson.databind.JsonNode;

/**
 * Opt-in real collector → generated HTTP → executable backend → migrated PostgreSQL qualification.
 * Provider interpretation and discovery are controlled inputs; neither F01/F02 nor their transport,
 * authentication or persistence is mocked. See README for explicit disposable-resource inputs.
 */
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
    try (Connection connection =
        DriverManager.getConnection(
            System.getProperty("qualification.database-url"),
            System.getProperty("qualification.migration-user"),
            System.getProperty("qualification.migration-password"))) {
      ScriptUtils.executeSqlScript(connection, new ClassPathResource("collector-sporting.sql"));
    }
    transport =
        runtime.connect(
            (request, body, execution) -> {
              String path = request.getURI().getPath();
              requests.add(new Request(request.getMethod(), path, body));
              if (path.endsWith("/calendar-observations")) {
                beforeCalendar.run();
              }
              ClientHttpResponse response = execution.execute(request, body);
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
    ApiClient api = transport.api();
    backend =
        new CollectionBackendClient(
            new CollectorOperationsApi(api),
            new CollectionApi(api),
            new CollectionBackendMapperImpl());
    sporting =
        new SportingObservationClient(new SportingApi(api), new SportingObservationMapperImpl());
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
      "Discovers FFVB packs and the three LNV championships through admitted catalogue work before activation")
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
        <form><span>Regional</span><select>
          <option value='vbspo_calendrier.php?saison=2027/2028&codent=LIRA&poule=AA'>Pool AA</option>
        </select></form>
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
    discovery.currentEntries();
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
            runtime.sql.queryForList(
                "SELECT reference FROM sporting_pool WHERE season_id=? AND provider='LNV'",
                String.class,
                season))
        .containsExactlyInAnyOrder("911", "912", "913");
    verifyNoInteractions(ffvb, lnv);
  }

  @Test
  @DisplayName("Only a complete accepted FFVB catalog stops collection through an omitted pool")
  void preservesKnownPoolUntilCompleteFfvbOmission() {
    URI root = URI.create("https://www.ffvbbeach.org/ffvbapp/resu/");
    String roundLink =
        "<option value='vbspo_calendrier.php?saison=2026/2027&codent=SYNTHETIC&division=YOUTH&tour=01'>Round</option>";
    ProviderPages http = mock(ProviderPages.class);
    when(http.page(any()))
        .thenThrow(new UncheckedIOException(new IOException("Unavailable synthetic FFVB page")));
    doReturn(ffvbMenu(root, "POOL", "Accepted pool", "")).when(http).page(root);
    DiscoverSeasonSources discovery =
        new DiscoverSeasonSources(
            http,
            http,
            new FfvbDiscovery(),
            new LnvDiscovery(),
            backend,
            lifecycle,
            Clock.systemUTC());
    FfvbAcquisition collector = mock(FfvbAcquisition.class);
    FfvbAcquisition.Resource publication = mock(FfvbAcquisition.Resource.class);
    when(collector.resourceUrl(any()))
        .thenAnswer(call -> call.<CollectionBackend.Target>getArgument(0).url());
    when(collector.read(any())).thenReturn(publication);
    when(publication.calendar(any()))
        .thenReturn(new ProviderObservation<>(calendar("M1", LocalDate.of(2026, 10, 24)), NOW));
    when(publication.standings(any()))
        .thenReturn(
            new ProviderObservation<>(
                new SportingObservation.Standings(
                    StandingsPublicationStateEnum.NOT_PUBLISHED, List.of(), List.of()),
                NOW));
    CollectPassage passage = passage(collector, discovery);

    passage.execute(admitManualCatalogue());
    Map<String, Object> initialCatalog = retainedCatalogue();
    assertThat(initialCatalog).containsEntry("complete", true);
    assertThat(discoveryAcquisitionOutcome()).isEqualTo("SUCCESS");
    assertThat(knownPool())
        .containsEntry("catalog_eligible", true)
        .containsEntry("source_name", "Accepted pool");
    UUID match =
        runtime.sql.queryForObject(
            "SELECT id FROM sporting_match WHERE pool_id=?", UUID.class, POOL);
    assertThat(match).isNotNull();

    doReturn(ffvbMenu(root, "NEW", "New pool", roundLink)).when(http).page(root);
    passage.execute(admitManualCatalogue());
    assertThat(discoveryAcquisitionOutcome()).isEqualTo("PARTIAL");
    assertThat(retainedCatalogue())
        .containsEntry("complete", false)
        .containsEntry("last_complete_read_at", initialCatalog.get("last_complete_read_at"));
    assertThat(knownPool())
        .containsEntry("catalog_eligible", true)
        .containsEntry("source_name", "Accepted pool");
    assertThat(
            runtime.sql.queryForMap(
                "SELECT catalog_eligible, setting_division_id FROM sporting_pool WHERE reference='NEW'"))
        .containsEntry("catalog_eligible", true)
        .containsEntry("setting_division_id", null);

    doThrow(new UncheckedIOException(new IOException("Unavailable synthetic FFVB root")))
        .when(http)
        .page(root);
    passage.execute(admitManualCatalogue());
    assertThat(discoveryAcquisitionOutcome()).isEqualTo("FAILED");
    assertThat(retainedCatalogue())
        .containsEntry("complete", false)
        .containsEntry("last_complete_read_at", initialCatalog.get("last_complete_read_at"));
    assertThat(knownPool()).containsEntry("catalog_eligible", true);
    verify(collector, times(3)).read(any());

    doReturn(ffvbMenu(root, "NEW", "New pool", "")).when(http).page(root);
    CollectorLifecycle.AdmittedCycle removal = admitManualCatalogue();
    assertThat(backend.targets(removal.getCycle().id(), 0).items())
        .anyMatch(
            target ->
                POOL.equals(target.poolId()) && target.kind() == CollectionTargetKindEnum.CALENDAR);
    passage.execute(removal);
    assertThat(discoveryAcquisitionOutcome()).isEqualTo("SUCCESS");
    assertThat(retainedCatalogue()).containsEntry("complete", true);
    assertThat(knownPool()).containsEntry("catalog_eligible", false);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT id FROM sporting_match WHERE pool_id=?", UUID.class, POOL))
        .isEqualTo(match);
    verify(collector, times(3)).read(any());

    CollectorLifecycle.AdmittedCycle next = admitManualCatalogue();
    assertThat(backend.targets(next.getCycle().id(), 0).items())
        .noneMatch(target -> POOL.equals(target.poolId()));
    passage.execute(next);
  }

  private ProviderResponse ffvbMenu(URI root, String pool, String label, String extraOption) {
    return providerPage(
        root,
        """
        <span>PACK</span><select>
          <option value='vbspo_calendrier.php?saison=2026/2027&codent=SYNTHETIC&coddiv=COMP&poule=%s'>%s</option>
          %s
        </select>
        """
            .formatted(pool, label, extraOption));
  }

  private CollectorLifecycle.AdmittedCycle admitManualCatalogue() {
    UUID request = UUID.randomUUID();
    long revision =
        runtime.sql.queryForObject(
            "UPDATE collection_control SET request_id=?,requested_mode='MANUAL',revision=revision+1 WHERE id=? RETURNING revision",
            Long.class,
            request,
            CONTROL);
    return lifecycle.admit(CONTROL, null, revision, request);
  }

  private Map<String, Object> retainedCatalogue() {
    return runtime.sql.queryForMap(
        "SELECT complete,last_complete_read_at FROM sporting_catalog WHERE source_id=?", SOURCE);
  }

  private Map<String, Object> knownPool() {
    return runtime.sql.queryForMap(
        "SELECT catalog_eligible,source_name FROM sporting_pool WHERE id=?", POOL);
  }

  private String discoveryAcquisitionOutcome() {
    return runtime.sql.queryForObject(
        "SELECT outcome FROM collection_result WHERE scope_id=? AND stage='DISCOVERY' AND phase='ACQUISITION'",
        String.class,
        SOURCE);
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
    return new ProviderResponse(html.getBytes(StandardCharsets.UTF_8), url, true);
  }

  @Test
  @DisplayName("Uses acknowledged admission and allocates the sporting order before the provider")
  void admitsBeforeReading() {
    // Given
    lostPath = "/ingestion/collection-cycles";
    CollectorLifecycle.AdmittedCycle context = lifecycle.admit(CONTROL, null, 0, null);
    FfvbAcquisition provider = mock(FfvbAcquisition.class);
    FfvbAcquisition.Resource resource = mock(FfvbAcquisition.Resource.class);
    when(provider.resourceUrl(any()))
        .thenAnswer(call -> ((CollectionBackend.Target) call.getArgument(0)).url());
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
    when(provider.resourceUrl(any()))
        .thenAnswer(call -> ((CollectionBackend.Target) call.getArgument(0)).url());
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
    when(provider.resourceUrl(any()))
        .thenAnswer(call -> ((CollectionBackend.Target) call.getArgument(0)).url());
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
    when(provider.resourceUrl(any()))
        .thenAnswer(call -> ((CollectionBackend.Target) call.getArgument(0)).url());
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
    DiscoverSeasonSources discovery = mock(DiscoverSeasonSources.class);
    when(discovery.catalog(any(), anyBoolean(), any(), any()))
        .thenThrow(new FfvbAcquisitionException("Synthetic unavailable discovery"));
    return passage(provider, discovery);
  }

  private CollectPassage passage(FfvbAcquisition provider, DiscoverSeasonSources discovery) {
    return new CollectPassage(
        backend,
        sporting,
        provider,
        mock(LnvAcquisition.class),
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

  /**
   * One recorded native exchange; JSON is decoded only by assertions that inspect a payload.
   *
   * @param method actual HTTP method
   * @param path canonical resource path, without credentials
   * @param body synthetic request bytes supplied by the native interceptor
   */
  private record Request(HttpMethod method, String path, byte[] body) {}
}
