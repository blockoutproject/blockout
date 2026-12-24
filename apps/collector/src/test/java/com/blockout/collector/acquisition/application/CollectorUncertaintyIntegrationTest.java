package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.CollectionCycleFixture.poll;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.ffvb.FfvbWaveFixture;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.ResultStateEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import com.blockout.collector.ingestion.IngestionTestClient;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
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
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.scheduling.TaskScheduler;

/**
 * F01 T050 response loss at a local HTTP peer, with real generated collector clients, a packaged
 * backend and F02 commits on explicitly selected disposable migrated PostgreSQL. Synthetic
 * observations enter at the passage boundary. All HTTP peers run on loopback.
 */
@EnabledIfSystemProperty(named = "blockout.qualify-collector-sporting", matches = "true")
@DisplayName("Collector uncertainty before and after actual backend commits")
class CollectorUncertaintyIntegrationTest {
  private static final UUID SEASON = UUID.fromString("00000000-0000-4000-8000-000000000192");
  private static final UUID POOL = UUID.fromString("00000000-0000-4000-8000-000000000195");
  private static final UUID SOURCE = UUID.fromString("00000000-0000-4000-8000-000000000196");
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000197");
  private static final UUID REQUEST = UUID.fromString("00000000-0000-4000-8000-000000000198");
  private static final UUID GEOCODING = UUID.fromString("00000000-0000-4000-8000-000000000199");
  private static final String WORK = "/ingestion/collection-work";
  private static final String ADMISSION = "/ingestion/collection-cycles";
  private static final String VALIDATION = "/ingestion/source-bindings/" + SOURCE + "/validation";
  private static final String CALENDAR = "/ingestion/pools/" + POOL + "/calendar-observations";
  private static CollectorSportingRuntime runtime;
  private final List<Exchange> exchanges = new CopyOnWriteArrayList<>();
  private final AtomicBoolean drop = new AtomicBoolean();
  private final AtomicReference<LateAdmission> lateAdmission = new AtomicReference<>();
  private final AtomicReference<HeldAcknowledgement> heldAcknowledgement = new AtomicReference<>();
  private HttpServer peer;
  private ExecutorService workers;
  private HttpClient forwarding;
  private IngestionTestClient transport;
  private CollectionBackend backend;
  private CollectorLifecycle lifecycle;
  private FfvbControlFixture ffvb;
  private volatile Predicate<String> lostPath = path -> false;
  private volatile Predicate<String> unavailable = path -> false;
  private volatile boolean afterCommit;

  /** Starts the existing suite-owned executable and local signing endpoint. */
  @BeforeAll
  static void startBackend() throws Exception {
    runtime = new CollectorSportingRuntime();
  }

  /** Stops only the executable and signing endpoint owned by this suite. */
  @AfterAll
  static void stopBackend() throws Exception {
    if (runtime != null) {
      runtime.close();
    }
  }

  /** Resets only the explicitly selected disposable database and installs a local fault peer. */
  @BeforeEach
  void connectThroughPeer() throws Exception {
    runtime.resetSportingDatabase();
    forwarding = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    workers = Executors.newFixedThreadPool(2);
    peer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    peer.setExecutor(workers);
    peer.createContext("/", this::forward);
    peer.start();
    transport =
        runtime.connect(
            (request, body, execution) -> {
              ClientHttpResponse response = execution.execute(request, body);
              HeldAcknowledgement held =
                  request.getURI().getPath().equals(ADMISSION)
                      ? heldAcknowledgement.getAndSet(null)
                      : null;
              if (held != null) {
                // The real response has arrived. Delay handing it to the lifecycle without a socket
                // timeout.
                held.received().countDown();
                try {
                  awaitGate(held.release());
                } catch (IOException failure) {
                  response.close();
                  throw failure;
                }
              }
              return response;
            });
    transport.api().setBasePath("http://127.0.0.1:" + peer.getAddress().getPort());
    backend = transport.collectionBackend();
    lifecycle = new CollectorLifecycle(backend);
    lifecycle.start();
    ffvb = new FfvbControlFixture(backend, lifecycle);
  }

  /** Releases this scenario's connection pools, listener and workers. */
  @AfterEach
  void closePeer() throws Exception {
    if (transport != null) {
      transport.close();
    }
    if (peer != null) {
      peer.stop(0);
    }
    if (workers != null) {
      workers.shutdownNow();
    }
    if (forwarding != null) {
      forwarding.close();
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("A lost physical outcome never permits a replay after replacement")
  void separatesUnconfirmedOutcomeFromCommit(boolean committed) throws Exception {
    // Given
    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    AtomicInteger starts = new AtomicInteger();
    peer.createContext(
        "/entry",
        exchange -> {
          try (exchange) {
            starts.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
          }
        });
    URI origin = URI.create(transport.api().getBasePath());
    UUID initial = lifecycle.getIncarnationId();
    long before = FfvbWaveFixture.awaitAccess(backend, lifecycle).starts();
    lose("/ingestion/collection-outcomes", committed);

    try {
      // When
      Instant earliest = Instant.now().plusSeconds(14);
      assertThatThrownBy(() -> FfvbWaveFixture.directory(backend, lifecycle, meters, origin))
          .isInstanceOfSatisfying(
              CollectionBackendFailure.class,
              failure ->
                  assertThat(failure.getKind())
                      .isEqualTo(CollectionBackendFailure.Kind.UNCONFIRMED));
      lifecycle.stop();
      lifecycle = new CollectorLifecycle(backend);
      lifecycle.start();

      // Then
      CollectionBackend.Access access =
          backend.access(lifecycle.getIncarnationId(), CollectionProviderEnum.FFVB);
      assertThat(access.reserved()).isEqualTo(!committed);
      assertThat(access.starts()).isEqualTo(committed ? before + 1 : before);
      if (committed) {
        assertThat(access.nextStart()).isAfterOrEqualTo(earliest);
      }
      assertThatThrownBy(() -> FfvbWaveFixture.directory(backend, lifecycle, meters, origin))
          .isInstanceOf(ProviderException.PermitUnavailable.class);
      assertLostExchange();
      assertThat(received("/ingestion/collection-reservations")).hasSize(1);
      assertThat(starts).hasValue(1);
    } finally {
      // Remove only this test's unresolved reservation. Keep spacing for the next local case.
      runtime.sql.update(
          """
          UPDATE collection_provider_access
          SET reservation_id=NULL, incarnation_id=NULL, reserved_at=NULL,
              next_start=CURRENT_TIMESTAMP + INTERVAL '14 seconds'
          WHERE provider='FFVB' AND incarnation_id=? AND reservation_id IS NOT NULL
          """,
          initial);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("The next minute closes only a committed unconfirmed admission")
  void separatesUnconfirmedAdmissionFromCommit(boolean committed) throws Exception {
    CollectPassage passages = completingPassages();
    Runnable minute = minutePoll(passages);
    lose(ADMISSION, committed);

    runControl(passages::execute);

    assertLostExchange();
    UUID attempted = cycleId(matching().getFirst());
    verify(passages, never()).execute(any());
    assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM collection_cycle", Integer.class))
        .isEqualTo(committed ? 1 : 0);
    assertThat(exchanges).noneMatch(exchange -> exchange.path().startsWith(ADMISSION + "/"));

    if (committed) {
      minute.run();
      assertInterrupted(attempted);
    }
    assertThat(received(interruption(attempted))).hasSize(committed ? 1 : 0);
    verify(passages, never()).execute(any());
    assertThat(currentControl().runningCycleId()).isNull();
    runControl(passages::execute);
    assertThat(received(ADMISSION)).hasSize(2);
    UUID later = cycleId(received(ADMISSION).getLast());
    assertThat(later).isNotEqualTo(attempted);
    assertThat(completed(later)).isTrue();
  }

  @ParameterizedTest
  @CsvSource({"PERIODIC,false", "PERIODIC,true", "MANUAL,false", "INITIAL_IMPORT,false"})
  @DisplayName("Lost completion preserves accepted facts and never replays the consumed intent")
  void separatesUnconfirmedCompletionFromCommit(CollectionModeEnum mode, boolean committed)
      throws Exception {
    seedScheduledMatch();
    switch (mode) {
      case MANUAL -> {
        grantOperator();
        requestManual();
      }
      case INITIAL_IMPORT -> {
        runtime.sql.update(
            "UPDATE sporting_season SET collection_state='PREPARING' WHERE id=?", SEASON);
        runtime.sql.update(
            "UPDATE collection_control SET request_id=?,requested_mode='INITIAL_IMPORT' WHERE id=?",
            REQUEST,
            CONTROL);
        runtime.sql.update(
            "INSERT INTO collection_request_source(control_id,source_binding_id) VALUES (?,?)",
            CONTROL,
            SOURCE);
      }
      default -> {}
    }
    CollectPassage passage = passage(() -> matchCalendar("M1", true));
    Runnable minute = minutePoll(passage);
    lose(path -> path.endsWith("/completion"), committed);

    assertThatThrownBy(
            () ->
                runControl(
                    cycle -> {
                      ffvb.authorize(cycle);
                      passage.execute(cycle);
                    }))
        .isInstanceOf(CollectionBackendFailure.class);

    assertLostExchange();
    UUID cycle = cycleId(received(ADMISSION).getFirst());
    assertThat(
            runtime.sql.queryForObject(
                "SELECT mode FROM collection_cycle WHERE id=?", String.class, cycle))
        .isEqualTo(mode.name());
    assertThat(completed(cycle)).isEqualTo(committed);
    assertThat(received(interruption(cycle))).isEmpty();
    assertThat(exchanges).noneMatch(exchange -> exchange.path().equals(ADMISSION + "/" + cycle));

    // The ordinary minute poll only reconciles this provider-owned cycle.
    minute.run();
    minute.run();

    assertThat(received(interruption(cycle))).hasSize(committed ? 0 : 1);
    if (committed) {
      assertThat(interruptionReason(cycle)).isNull();
    } else {
      assertInterrupted(cycle);
    }
    assertThat(matching()).hasSize(1);
    assertThat(received(ADMISSION)).hasSize(1);
    assertThat(received(CALENDAR)).hasSize(1);
    assertThat(currentControl().requestId()).isNull();
    assertThat(currentControl().runningCycleId()).isNull();
    assertThat(runtime.sql.queryForList("SELECT reference FROM sporting_match", String.class))
        .containsExactly("M1");
    assertThat(
            runtime.sql.queryForMap(
                "SELECT result_processed,result_composition FROM match_announcement"))
        .containsEntry("result_processed", true)
        .containsEntry(
            "result_composition",
            mode == CollectionModeEnum.INITIAL_IMPORT ? null : "PLAIN_RESULT");
    assertThat(
            runtime.sql.queryForList(
                "SELECT outcome FROM collection_result WHERE scope_id=? AND stage='CALENDAR' ORDER BY phase",
                String.class,
                POOL))
        .containsExactly("SUCCESS", "SUCCESS");
    if (mode == CollectionModeEnum.INITIAL_IMPORT) {
      assertThat(
              runtime.sql.queryForObject(
                  "SELECT status FROM collection_initial_coverage WHERE scope_id=? AND stage='CALENDAR' AND phase='INTEGRATION'",
                  String.class,
                  POOL))
          .isEqualTo("OBTAINED");
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("Candidate result loss neither invents qualification nor requeues the validation")
  void separatesUnconfirmedValidationFromCommit(boolean committed) throws Exception {
    prepareCandidate();
    DiscoverSeasonSources discovery = mock(DiscoverSeasonSources.class);
    when(discovery.qualify(any()))
        .thenAnswer(
            call -> {
              CollectionBackend.Candidate candidate = call.getArgument(0);
              return new DiscoverSeasonSources.Qualification(
                  SourceValidationStateEnum.QUALIFIED, candidate.seasonLabel(), null, null);
            });
    QualifySource qualification = new QualifySource(discovery, lifecycle, Clock.systemUTC());
    Runnable minute = minutePoll(mock(CollectPassage.class), qualification);
    lose(VALIDATION, committed);

    assertThatThrownBy(() -> validate(qualification)).isInstanceOf(CollectionBackendFailure.class);

    assertLostExchange();
    UUID cycle = cycleId(received(ADMISSION).getFirst());
    assertThat(completed(cycle)).isEqualTo(committed);
    assertThat(validationState()).isEqualTo(committed ? "QUALIFIED" : "PENDING");
    assertThat(received(interruption(cycle))).isEmpty();

    minute.run();
    minute.run();

    assertThat(received(ADMISSION)).hasSize(1);
    assertThat(received(VALIDATION)).hasSize(1);
    assertThat(received(interruption(cycle))).hasSize(committed ? 0 : 1);
    if (!committed) {
      assertInterrupted(cycle);
    }
    assertThat(validationState()).isEqualTo(committed ? "QUALIFIED" : "UNVALIDATED");
    assertThat(lifecycle.work().validations()).isEmpty();
    assertThat(exchanges).noneMatch(exchange -> exchange.path().endsWith("/completion"));
  }

  @Test
  @DisplayName(
      "A candidate admitted without acknowledgement is interrupted without a supplier read")
  void reconcilesUnconfirmedCandidateAdmission() throws Exception {
    prepareCandidate();
    QualifySource qualification = mock(QualifySource.class);
    Runnable minute = minutePoll(mock(CollectPassage.class), qualification);
    lose(ADMISSION, true);

    validate(qualification);
    assertLostExchange();
    UUID cycle = cycleId(matching().getFirst());
    assertThat(completed(cycle)).isFalse();
    minute.run();
    minute.run();

    assertInterrupted(cycle);
    assertThat(validationState()).isEqualTo("UNVALIDATED");
    verifyNoInteractions(qualification);
    assertThat(received(ADMISSION)).hasSize(1);
    assertThat(received(VALIDATION)).isEmpty();
  }

  @Test
  @DisplayName("A normal minute poll catches an admission that committed after a prior poll")
  void reconcilesLateAdmission() throws Exception {
    CollectPassage passages = enabledPassages();
    Runnable minute = minutePoll(passages);
    LateAdmission delayed = new LateAdmission(new CountDownLatch(1), new CountDownLatch(1));
    lateAdmission.set(delayed);
    try {
      runControl(passages::execute);
      minute.run();
      assertThat(currentControl().runningCycleId()).isNull();
      assertThat(exchanges).noneMatch(exchange -> exchange.path().endsWith("/interruption"));
    } finally {
      delayed.forward().countDown();
    }
    assertThat(delayed.committed().await(10, TimeUnit.SECONDS)).isTrue();
    UUID late = cycleId(received(ADMISSION).getFirst());
    assertThat(currentControl().runningCycleId()).isEqualTo(late);

    minute.run();

    assertInterrupted(late);
    verify(passages, never()).execute(any());
    assertThat(received(ADMISSION)).hasSize(1);
  }

  @Test
  @DisplayName("Overlapping ticks preserve ownership through the admission response and live work")
  void leavesOwnedAdmissionAndWorkRunning() throws Exception {
    CountDownLatch passageStarted = new CountDownLatch(1);
    CountDownLatch finishPassage = new CountDownLatch(1);
    CollectPassage passages = enabledPassages();
    doAnswer(
            call -> {
              passageStarted.countDown();
              assertThat(finishPassage.await(10, TimeUnit.SECONDS)).isTrue();
              lifecycle.complete(call.getArgument(0), Instant.now());
              return null;
            })
        .when(passages)
        .execute(any());
    Runnable minute = minutePoll(passages);
    HeldAcknowledgement acknowledgement =
        new HeldAcknowledgement(new CountDownLatch(1), new CountDownLatch(1));
    heldAcknowledgement.set(acknowledgement);

    try (ExecutorService ticker = Executors.newSingleThreadExecutor()) {
      Future<?> active = ticker.submit(() -> runControl(passages::execute));
      try {
        assertThat(acknowledgement.received().await(10, TimeUnit.SECONDS)).isTrue();
        UUID cycle = cycleId(received(ADMISSION).getFirst());
        minute.run();
        assertThat(completed(cycle)).isFalse();
        assertThat(received(interruption(cycle))).isEmpty();

        acknowledgement.release().countDown();
        assertThat(passageStarted.await(10, TimeUnit.SECONDS)).isTrue();
        minute.run();
        assertThat(completed(cycle)).isFalse();
        assertThat(received(interruption(cycle))).isEmpty();

        finishPassage.countDown();
        active.get(10, TimeUnit.SECONDS);
        assertThat(completed(cycle)).isTrue();
        assertThat(interruptionReason(cycle)).isNull();
        assertThat(received(ADMISSION)).hasSize(1);
      } finally {
        acknowledgement.release().countDown();
        finishPassage.countDown();
      }
    }
  }

  @Test
  @DisplayName(
      "A backend outage leaves the exact interruption retryable and other work independent")
  void reconcilesAfterBackendOutage() throws Exception {
    CollectPassage passages = completingPassages();
    Runnable minute =
        minutePoll(passages, mock(QualifySource.class), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    lose(ADMISSION, true);
    runControl(passages::execute);
    UUID abandoned = cycleId(received(ADMISSION).getFirst());
    String cyclePath = ADMISSION + "/" + abandoned;
    String interruption = interruption(abandoned);
    UUID incarnation = lifecycle.getIncarnationId();
    int startupRequests = received("/ingestion/collector-runtime").size();

    runtime.sql.update(
        "INSERT INTO collection_control(id,family,enabled) VALUES (?,'GEOCODING',TRUE)", GEOCODING);
    unavailable = WORK::equals;
    minute.run();
    assertThat(received(interruption)).isEmpty();
    assertThat(received(cyclePath)).isEmpty();
    assertThat(completed(abandoned)).isFalse();
    assertThat(received(ADMISSION)).hasSize(1);
    unavailable = interruption::equals;

    minute.run();

    assertThat(completed(abandoned)).isFalse();
    assertThat(received(interruption)).singleElement().extracting(Exchange::status).isEqualTo(503);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT COUNT(*) FROM collection_cycle WHERE control_id=? AND completed_at IS NOT NULL",
                Integer.class,
                GEOCODING))
        .isEqualTo(1);
    unavailable = path -> false;
    lose(interruption, true);
    minute.run();
    assertInterrupted(abandoned);
    // The next ordinary FFVB admission can replace the retained cycle.
    assertThat(
            runtime.sql.queryForObject(
                "SELECT completed_at = started_at FROM collection_cycle WHERE id=?",
                Boolean.class,
                abandoned))
        .isTrue();
    minute.run();
    runControl(passages::execute);

    assertThat(received(cyclePath)).singleElement().extracting(Exchange::status).isEqualTo(200);
    List<Exchange> interruptions = received(interruption);
    assertThat(interruptions).hasSize(2);
    Exchange committed = interruptions.getLast();
    assertThat(committed.forwarded()).isTrue();
    assertThat(committed.responded()).isFalse();
    assertThat(committed.status()).isEqualTo(200);
    assertThat(committed.body()).isEqualTo(interruptions.getFirst().body());
    assertThat(lifecycle.getIncarnationId()).isEqualTo(incarnation);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT incarnation_id FROM collector_runtime WHERE id=1", UUID.class))
        .isEqualTo(incarnation);
    assertThat(received("/ingestion/collector-runtime")).hasSize(startupRequests);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("Only a new useful published result recovers an uncertain sporting passage")
  void separatesUnconfirmedSportingFromCommit(boolean committed) throws Exception {
    // Given
    grantOperator();
    CollectorLifecycle.AdmittedCycle cycle = ffvb.admitCalendar(currentControl(), POOL);
    AtomicReference<String> reference = new AtomicReference<>("POOL001");
    CollectPassage passage = passage(() -> matchCalendar(reference.get(), false));
    lose(CALENDAR, committed);

    // When
    passage.execute(cycle);

    // Then
    assertLostExchange();
    assertThat(received(CALENDAR)).hasSize(1);
    assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Integer.class))
        .isEqualTo(committed ? 1 : 0);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT outcome FROM collection_result WHERE scope_id=? AND stage='CALENDAR' AND phase='INTEGRATION'",
                String.class,
                POOL))
        .isEqualTo("UNCONFIRMED");
    assertThat(
            runtime.sql.queryForObject(
                "SELECT outcome FROM collection_result WHERE scope_id=? AND stage='CALENDAR' AND phase='ACQUISITION'",
                String.class,
                POOL))
        .isEqualTo("SUCCESS");
    assertThat(completed(cycle.getCycle().id())).isTrue();
    assertThat(
            runtime.sql.queryForObject(
                "SELECT last_success_at FROM collection_control WHERE id=?",
                Instant.class,
                CONTROL))
        .isNull();

    // An explicit passage without an eligible calendar cannot recover that calendar's evidence.
    runtime.sql.update(
        "UPDATE sporting_pool SET setting_division_id=NULL,setting_format=NULL,setting_gender=NULL WHERE id=?",
        POOL);
    passage.execute(requestManualPassage());
    assertThat(received(CALENDAR)).hasSize(1);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT outcome FROM collection_result WHERE scope_id=? AND stage='CALENDAR' AND phase='INTEGRATION'",
                String.class,
                POOL))
        .isEqualTo("UNCONFIRMED");

    // A new manual passage submits the current facts once.
    runtime.sql.update(
        "UPDATE sporting_pool SET setting_division_id='00000000-0000-4000-8000-000000000193',setting_format='_6X6',setting_gender='MALE' WHERE id=?",
        POOL);
    reference.set("POOL003");
    passage.execute(requestManualPassage());
    assertThat(matching()).hasSize(2);
    assertThat(
            runtime.sql.queryForList(
                "SELECT reference FROM sporting_match WHERE present=TRUE", String.class))
        .containsExactly("POOL003");
    assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM sporting_match", Integer.class))
        .isEqualTo(committed ? 2 : 1);
    assertThat(
            runtime.sql.queryForMap(
                "SELECT outcome,last_success_at IS NOT NULL AS recovered FROM collection_result WHERE scope_id=? AND stage='CALENDAR' AND phase='INTEGRATION'",
                POOL))
        .containsEntry("outcome", "SUCCESS")
        .containsEntry("recovered", true);
  }

  /**
   * Forwards real requests, closing the connection at one selected boundary without a response.
   *
   * @param exchange peer-owned inbound exchange
   * @throws IOException if the isolated forwarding boundary fails
   */
  private void forward(HttpExchange exchange) throws IOException {
    String path = exchange.getRequestURI().getPath();
    byte[] body = exchange.getRequestBody().readAllBytes();
    if (unavailable.test(path)) {
      exchanges.add(new Exchange(path, body, false, true, 503));
      try (exchange) {
        exchange.sendResponseHeaders(503, -1);
      }
      return;
    }
    boolean selected = lostPath.test(path) && drop.compareAndSet(true, false);
    if (selected && !afterCommit) {
      exchanges.add(new Exchange(path, body, false, false, 0));
      exchange.close();
      return;
    }
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(runtime.baseUrl() + exchange.getRequestURI()))
            .timeout(Duration.ofSeconds(10))
            .method(exchange.getRequestMethod(), HttpRequest.BodyPublishers.ofByteArray(body));
    for (String name : List.of("Authorization", "Content-Type", "Accept")) {
      String value = exchange.getRequestHeaders().getFirst(name);
      if (value != null) {
        request.header(name, value);
      }
    }
    LateAdmission delayed = path.equals(ADMISSION) ? lateAdmission.getAndSet(null) : null;
    boolean discardResponse = selected || delayed != null;
    try {
      if (delayed != null) {
        exchange.close();
        awaitGate(delayed.forward());
      }
      HttpResponse<byte[]> response =
          forwarding.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
      exchanges.add(new Exchange(path, body, true, !discardResponse, response.statusCode()));
      if (delayed != null) {
        delayed.committed().countDown();
      }
      if (discardResponse) {
        exchange.close();
        return;
      }
      response
          .headers()
          .firstValue("Content-Type")
          .ifPresent(value -> exchange.getResponseHeaders().set("Content-Type", value));
      try (exchange) {
        exchange.sendResponseHeaders(response.statusCode(), response.body().length);
        exchange.getResponseBody().write(response.body());
      }
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      exchange.close();
      throw new IOException("Local forwarding interrupted", failure);
    }
  }

  /**
   * Arms one deliberate response loss; all other requests keep their actual backend response.
   *
   * @param path exact mutation route selected by the scenario
   * @param committed whether to obtain the actual successful backend response before closing
   */
  private void lose(String path, boolean committed) {
    lose(path::equals, committed);
  }

  private void lose(Predicate<String> paths, boolean committed) {
    lostPath = paths;
    afterCommit = committed;
    drop.set(true);
  }

  /** Checks one peer receipt, separate backend forwarding and absence of a received response. */
  private void assertLostExchange() {
    assertThat(matching()).hasSize(1);
    assertThat(matching().getFirst().forwarded()).isEqualTo(afterCommit);
    assertThat(matching().getFirst().responded()).isFalse();
    if (afterCommit) {
      assertThat(matching().getFirst().status()).isBetween(200, 299);
    }
  }

  private void grantOperator() {
    UUID operator = UUID.fromString("00000000-0000-4000-8000-000000195001");
    runtime.sql.update(
        "INSERT INTO account(id,issuer,subject,username,email) VALUES (?,?,'qualification-195','Qualification_195','qualification195@example.invalid') ON CONFLICT(id) DO UPDATE SET issuer=excluded.issuer",
        operator,
        runtime.issuer());
    runtime.sql.update(
        "INSERT INTO account_permission(account_id,permission) VALUES (?,'collection.manage') ON CONFLICT DO NOTHING",
        operator);
  }

  private void prepareCandidate() {
    runtime.sql.update(
        "UPDATE sporting_season SET collection_state='PREPARING' WHERE id=?", SEASON);
    runtime.sql.update(
        "UPDATE collection_source_binding SET locked=FALSE,launched=FALSE,accepted_url=NULL,candidate_url='https://www.ffvbbeach.org/ffvbapp/resu/',validation_state='PENDING' WHERE id=?",
        SOURCE);
  }

  private String validationState() {
    return runtime.sql.queryForObject(
        "SELECT validation_state FROM collection_source_binding WHERE id=?", String.class, SOURCE);
  }

  /** The FFVB worker owns admission before the ordinary minute poll can reconcile it. */
  private void runControl(Consumer<CollectorLifecycle.AdmittedCycle> worker) {
    CollectionBackend.ControlWork control = currentControl();
    List<CollectionBackend.Role> selection =
        control.requestId() == null ? ffvb.calendar(control, POOL) : null;
    lifecycle.runCycle(CONTROL, null, control.revision(), control.requestId(), selection, worker);
  }

  private void validate(QualifySource qualification) {
    CollectionBackend.ValidationWork candidate = lifecycle.work().validations().getFirst();
    lifecycle.runCycle(
        null,
        candidate.sourceBindingId(),
        candidate.revision(),
        null,
        cycle -> {
          ffvb.authorize(cycle);
          qualification.execute(cycle);
        });
  }

  private Runnable minutePoll(CollectPassage passages) {
    return minutePoll(passages, mock(QualifySource.class));
  }

  private Runnable minutePoll(CollectPassage passages, QualifySource qualification) {
    return minutePoll(passages, qualification, Clock.systemUTC());
  }

  private Runnable minutePoll(CollectPassage passages, QualifySource qualification, Clock clock) {
    TaskScheduler timer = mock(TaskScheduler.class);
    when(timer.getClock()).thenReturn(clock);
    CompetitionSource reader = mock(CompetitionSource.class);
    when(reader.family()).thenReturn(CollectionFamilyEnum.FFVB);
    when(reader.schedules(CollectionFamilyEnum.FFVB)).thenReturn(true);
    when(reader.schedules(CollectionFamilyEnum.CLUB_SHEETS)).thenReturn(true);
    new AcquisitionScheduler(
            timer,
            Runnable::run,
            lifecycle,
            new DiscoverSeasonSources(
                Map.of(CollectionProviderEnum.FFVB, reader), backend, lifecycle, clock),
            passages,
            qualification)
        .start();
    return poll(timer, "0 * * * * *");
  }

  private static CollectPassage enabledPassages() {
    CollectPassage passages = mock(CollectPassage.class);
    when(passages.supports(any())).thenReturn(true);
    return passages;
  }

  private CollectPassage completingPassages() {
    CollectPassage passages = enabledPassages();
    doAnswer(
            call -> {
              lifecycle.complete(call.getArgument(0), Instant.now());
              return null;
            })
        .when(passages)
        .execute(any());
    return passages;
  }

  private void seedScheduledMatch() {
    CollectorLifecycle.AdmittedCycle planned = ffvb.admitCalendar(currentControl(), POOL);
    transport
        .sportingBackend()
        .calendar(
            POOL,
            new SportingObservation.Context(
                planned.getCycle().id(), planned.nextReadOrdinal(), Instant.now(), null),
            matchCalendar("M1", false));
    lifecycle.complete(planned, Instant.now());
    exchanges.clear();
  }

  private SportingObservation.Calendar matchCalendar(String reference, boolean finalScore) {
    SportingObservation.Match match =
        new SportingObservation.Match(
            reference,
            new SportingObservation.Team("Synthetic home", null, "000192", null),
            new SportingObservation.Team("Synthetic away", null, "000193", null),
            SportingObservation.Facts.builder()
                .localDate(JsonNullable.of(LocalDate.of(2026, 10, 24)))
                .result(
                    finalScore
                        ? JsonNullable.of(
                            new SportingObservation.Result(ResultStateEnum.FINAL, 3, 1, null))
                        : JsonNullable.undefined())
                .build(),
            null);
    return new SportingObservation.Calendar(true, List.of(match), List.of(), List.of());
  }

  private CollectPassage passage(Supplier<SportingObservation.Calendar> calendar) {
    return new CollectPassage(
        backend,
        transport.sportingBackend(),
        CompetitionSourceFixture.synthetic(
            (observations, target, ordinal) -> {
              if (target.kind() == CollectionTargetKindEnum.CALENDAR) {
                observations.submitCalendar(
                    target, ordinal, calendar.get(), Instant.now(), () -> {});
              } else {
                observations.acquisitionFailed(
                    target, ordinal, new IllegalStateException("No synthetic table"));
              }
            }),
        mock(ClubGeocoder.class),
        lifecycle,
        Clock.systemUTC(),
        new CollectionStageMapperImpl(),
        new SimpleMeterRegistry(),
        Tracer.NOOP);
  }

  /**
   * Requests a new ordinary manual passage with an actual local signed operator and current F12
   * grant. This explicit action is separate from the collector's uncertain mutation.
   *
   * @return newly admitted capability for exactly the returned pending request
   * @throws Exception if the isolated administrative HTTP request fails
   */
  private CollectorLifecycle.AdmittedCycle requestManualPassage() throws Exception {
    CollectionBackend.ControlWork pending = requestManual();
    CollectorLifecycle.AdmittedCycle cycle =
        lifecycle.admit(CONTROL, null, pending.revision(), pending.requestId());
    ffvb.authorize(cycle);
    return cycle;
  }

  private CollectionBackend.ControlWork requestManual() throws Exception {
    HttpResponse<String> response =
        forwarding.send(
            HttpRequest.newBuilder(
                    URI.create(
                        runtime.baseUrl()
                            + "/administration/collection-controls/"
                            + CONTROL
                            + "/requests"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + runtime.mobileToken("qualification-195"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).isEqualTo(202);
    CollectionBackend.ControlWork pending = currentControl();
    assertThat(pending.requestId()).isNotNull();
    return pending;
  }

  /** Returns received requests for the exact lost mutation, including an accidental replay. */
  private List<Exchange> matching() {
    return exchanges.stream().filter(exchange -> lostPath.test(exchange.path())).toList();
  }

  /** Reads ordinary current backend eligibility without a terminal confirmation request. */
  private CollectionBackend.ControlWork currentControl() {
    return lifecycle.work().controls().stream()
        .filter(control -> control.id().equals(CONTROL))
        .findFirst()
        .orElseThrow();
  }

  private boolean completed(UUID cycle) {
    return runtime.sql.queryForObject(
        "SELECT completed_at IS NOT NULL FROM collection_cycle WHERE id=?", Boolean.class, cycle);
  }

  private String interruptionReason(UUID cycle) {
    return runtime.sql.queryForObject(
        "SELECT interruption_reason FROM collection_cycle WHERE id=?", String.class, cycle);
  }

  private void assertInterrupted(UUID cycle) {
    assertThat(completed(cycle)).isTrue();
    assertThat(interruptionReason(cycle)).isEqualTo("EXECUTION_FAILED");
  }

  private UUID cycleId(Exchange admission) throws IOException {
    return UUID.fromString(
        transport.api().getJsonMapper().readTree(admission.body()).get("cycleId").asText());
  }

  private String interruption(UUID cycle) {
    return ADMISSION + "/" + cycle + "/interruption";
  }

  private List<Exchange> received(String path) {
    return exchanges.stream().filter(exchange -> exchange.path().equals(path)).toList();
  }

  private static void awaitGate(CountDownLatch latch) throws IOException {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new IOException("Controlled admission gate did not open");
      }
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw new IOException("Controlled admission gate interrupted", failure);
    }
  }

  private record LateAdmission(CountDownLatch forward, CountDownLatch committed) {}

  private record HeldAcknowledgement(CountDownLatch received, CountDownLatch release) {}

  /** One observed HTTP receipt, retaining separate forwarding and client-response facts. */
  private record Exchange(
      String path, byte[] body, boolean forwarded, boolean responded, int status) {}
}
