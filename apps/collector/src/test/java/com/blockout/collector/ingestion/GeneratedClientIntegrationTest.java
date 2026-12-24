package com.blockout.collector.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.generated.ingestion.ApiClient;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.CollectionWorkInternalResponse;
import com.blockout.collector.generated.ingestion.model.CollectorRuntimeInternalResponse;
import com.blockout.collector.generated.ingestion.model.ExchangeOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ExchangePurposeEnum;
import com.blockout.collector.generated.ingestion.model.RegisterCollectorRuntimeInternalRequest;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.RestClientException;

/** Exercises real generated serialization and decoding against an isolated HTTP server. */
@DisplayName("Generated ingestion client boundary")
class GeneratedClientIntegrationTest {
  private enum Acknowledgement {
    EVIDENCE,
    COMPLETION
  }

  private HttpServer server;
  private CollectorOperationsApi api;
  private String body;
  private CollectionBackend backend;
  private volatile String request;
  private final AtomicInteger calls = new AtomicInteger();
  private boolean stall;
  private final CountDownLatch releaseResponse = new CountDownLatch(1);
  private HttpComponentsClientHttpRequestFactory factory;
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

  /**
   * Starts a local controlled endpoint; no supplier or business backend is contacted.
   *
   * @throws IOException if the loopback listener cannot be opened
   */
  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/ingestion",
        exchange -> {
          calls.incrementAndGet();
          request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          if (stall) {
            try {
              releaseResponse.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
              Thread.currentThread().interrupt();
            }
            exchange.close();
            return;
          }
          byte[] response = body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.getResponseHeaders().add("Cache-Control", "no-store");
          exchange.sendResponseHeaders(200, response.length);
          exchange.getResponseBody().write(response);
          exchange.close();
        });
    server.start();
    IngestionClientConfiguration configuration = new IngestionClientConfiguration();
    IngestionProperties properties =
        new IngestionProperties(
            "http://127.0.0.1:" + server.getAddress().getPort(),
            "ingestion-test",
            Duration.ofMillis(250));
    factory = configuration.ingestionRequestFactory(properties);
    ObservationRegistry observations = ObservationRegistry.create();
    observations.observationConfig().observationHandler(new DefaultMeterObservationHandler(meters));
    ApiClient client =
        configuration.ingestionApiClient(
            factory,
            observations,
            properties,
            // OAuth has its own real HTTP suite; this boundary supplies controlled credentials.
            (request, body, execution) -> execution.execute(request, body));
    client.setBearerToken("harmless-test-token");
    api = new CollectorOperationsApi(client);
    backend = IngestionTestClient.collectionBackend(client);
  }

  /**
   * Releases the listener, stalled response, client pool and meter registry after each scenario.
   *
   * @throws Exception if the client pool cannot be closed
   */
  @AfterEach
  void stopServer() throws Exception {
    releaseResponse.countDown();
    server.stop(0);
    try {
      if (factory != null) {
        factory.destroy();
      }
    } finally {
      meters.close();
    }
  }

  @Test
  @DisplayName("Accepts a required null and additive response properties")
  void acceptsRequiredNull() {
    // Given
    body = "{\"revision\":0,\"incarnationId\":null,\"future\":true}";

    // When
    CollectorRuntimeInternalResponse result = api.getCollectorRuntime();

    // Then
    assertThat(result.getRevision()).isZero();
    assertThat(result.getIncarnationId()).isNull();
  }

  @Test
  @DisplayName("Records native HTTP metrics without query values or credentials as labels")
  void observesSafeHttpMetrics() {
    // Given
    UUID incarnationId = UUID.fromString("00000000-0000-4000-8000-000000000001");
    body = "{\"controls\":[],\"validations\":[]}";

    // When
    api.getCollectionWork(incarnationId);

    // Then
    Timer request = meters.find("http.client.requests").timer();
    assertThat(request).isNotNull();
    assertThat(request.count()).isEqualTo(1);
    assertThat(request.getId().getTag("method")).isEqualTo("GET");
    assertThat(request.getId().getTag("status")).isEqualTo("200");
    assertThat(request.getId().getTags())
        .allSatisfy(
            tag ->
                assertThat(tag.getValue())
                    .doesNotContain(incarnationId.toString(), "harmless-test-token"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"{\"revision\":0,\"incarnationId\":\"bad-uuid\"}", "{"})
  @DisplayName("Fails decoding malformed JSON or an invalid UUID")
  void rejectsUndecodableRuntime(String response) {
    // Given
    body = response;

    // When / Then
    assertThatThrownBy(() -> api.getCollectorRuntime()).isInstanceOf(RestClientException.class);
  }

  @Test
  @DisplayName(
      "Eligible facts preserve page continuation and actual starts independently of access")
  void readsExchangeFacts() {
    // Given
    UUID runtime = new UUID(0, 1);
    UUID scope = new UUID(0, 2);
    Instant start = Instant.parse("2026-10-16T12:00:00Z");
    body =
        """
        {"items":[{"target":{"scopeId":"%s","kind":"calendar"},
          "readStartedAt":"2026-10-16T14:00:00+02:00","verified":false,
          "hasFixtures":true,"pendingStarts":["2026-10-16T11:00:00Z"],
          "finalChanges":[],"committed":true}],"nextAfterId":"%s"}
        """
            .formatted(scope, scope);

    // When
    CollectionBackend.Facts page =
        backend.facts(
            runtime,
            new UUID(0, 3),
            7,
            start.minusSeconds(4000),
            start,
            start.minusSeconds(800),
            start,
            null);

    // Then
    assertThat(page.nextAfterId()).isEqualTo(scope);
    assertThat(page.items())
        .singleElement()
        .satisfies(
            fact -> {
              assertThat(fact.target().scopeId()).isEqualTo(scope);
              assertThat(fact.pendingStarts()).containsExactly(start.minusSeconds(3600));
              assertThat(fact.readStartedAt()).isEqualTo(start);
              assertThat(fact.lastVerifiedStart()).isNull();
              assertThat(fact.committed()).isTrue();
            });
    assertThat(calls).hasValue(1);
  }

  @Test
  @DisplayName("The generated client preserves provider access bounds without choosing a cadence")
  void readsAccessBounds() {
    // Given
    body =
        """
        {"minimumSpacingMillis":1234,"starts":17,"consecutiveFailures":2,"reserved":true,
         "probe":false,"nextStart":"2026-10-16T14:00:00+02:00",
         "scopeFailures":[{"scopeKey":"%s","failures":2,"failedAt":"2026-10-16T13:59:00+02:00"}]}
        """
            .formatted(new UUID(0, 7));

    // When
    CollectionBackend.Access access = backend.access(new UUID(0, 1), CollectionProviderEnum.LNV);

    // Then
    assertThat(access.minimumSpacingMillis()).isEqualTo(1234);
    assertThat(access.scopeFailures())
        .containsExactly(
            new CollectionBackend.ScopeFailure(
                new UUID(0, 7), 2, Instant.parse("2026-10-16T11:59:00Z")));
    assertThat(access.starts()).isEqualTo(17);
    assertThat(access.nextStart()).isEqualTo(Instant.parse("2026-10-16T12:00:00Z"));
    assertThat(access.reserved()).isTrue();
    assertThat(calls).hasValue(1);
  }

  @Test
  @DisplayName("One reservation carries the ordered grant into a single outcome report")
  void reportsOneReservation() {
    // Given
    UUID runtime = new UUID(0, 1);
    UUID scope = new UUID(0, 2);
    UUID reservation = new UUID(0, 3);
    CollectionBackend.Role role =
        new CollectionBackend.Role(
            scope, CollectionTargetKindEnum.CALENDAR, new UUID(0, 4), "source", false);
    body =
        """
        {"reservationId":"%s","grants":[{"cycleId":"%s","cycleOrder":9,"readOrdinal":4,
          "target":{"scopeId":"%s","kind":"calendar"},"optional":false}]}
        """
            .formatted(reservation, new UUID(0, 5), scope);

    // When
    CollectionBackend.Reservation response =
        backend.reserve(
            new CollectionBackend.ReserveExchange(
                runtime,
                CollectionProviderEnum.LNV,
                ExchangePurposeEnum.PUBLICATION,
                new UUID(0, 6),
                7L,
                null,
                null,
                null,
                List.of(role)));
    String proposal = request;
    body = "";
    backend.report(
        new CollectionBackend.ReportExchange(
            runtime,
            CollectionProviderEnum.LNV,
            response.reservationId(),
            ExchangeOutcomeEnum.VALID,
            Instant.parse("2026-10-16T12:00:00Z"),
            null,
            null,
            false,
            List.of(),
            new UUID(0, 7)));

    // Then
    assertThat(response.grants())
        .singleElement()
        .satisfies(
            grant -> {
              assertThat(grant.readOrdinal()).isEqualTo(4);
              assertThat(grant.target().scopeId()).isEqualTo(scope);
            });
    assertThat(proposal)
        .contains(scope.toString(), "source")
        .doesNotContain("previousReservationId");
    assertThat(request)
        .contains(
            reservation.toString(), "startedAt", "valid", "scopeKey", new UUID(0, 7).toString());
    assertThat(calls).hasValue(2);
  }

  @ParameterizedTest
  @ValueSource(strings = {"{", "{\"reservationId\":\"not-a-uuid\",\"grants\":[]}", ""})
  @DisplayName("Unconfirmed reservations grant no authority and are never replayed")
  void refusesUnconfirmedReservation(String response) {
    // Given
    body = response;
    CollectionBackend.ReserveExchange command =
        new CollectionBackend.ReserveExchange(
            new UUID(0, 1),
            CollectionProviderEnum.LNV,
            ExchangePurposeEnum.DIRECTORY,
            null,
            null,
            null,
            null,
            null,
            null);

    // When / Then
    assertThatThrownBy(() -> backend.reserve(command))
        .isInstanceOfSatisfying(
            CollectionBackendFailure.class,
            failure ->
                assertThat(failure.getKind()).isEqualTo(CollectionBackendFailure.Kind.UNCONFIRMED));
    assertThat(calls).hasValue(1);
  }

  @ParameterizedTest(name = "{0} preserves an undecodable response as unconfirmed")
  @EnumSource(Acknowledgement.class)
  @DisplayName("An invalid successful acknowledgement still requires generated decoding")
  void reportsUndecodableAcknowledgement(Acknowledgement operation) {
    // Given
    body = "{";
    UUID cycle = UUID.fromString("00000000-0000-4000-8000-000000000001");
    UUID pool = UUID.fromString("00000000-0000-4000-8000-000000000002");
    Instant observedAt = Instant.parse("2026-10-16T12:00:00Z");
    Runnable acknowledge =
        switch (operation) {
          case EVIDENCE ->
              () ->
                  backend.record(
                      cycle,
                      new CollectionBackend.Result(
                          pool,
                          CollectionStageEnum.CALENDAR,
                          CollectionPhaseEnum.ACQUISITION,
                          1,
                          observedAt,
                          CollectionOutcomeEnum.SUCCESS,
                          null,
                          null,
                          1L,
                          0L));
          case COMPLETION -> () -> backend.complete(cycle, observedAt);
        };

    // When / Then
    assertThatThrownBy(acknowledge::run)
        .isInstanceOfSatisfying(
            CollectionBackendFailure.class,
            failure ->
                assertThat(failure.getKind()).isEqualTo(CollectionBackendFailure.Kind.UNCONFIRMED));
    assertThat(calls).hasValue(1);
  }

  @ParameterizedTest
  @CsvSource({"future,2026-10-16T12:00:00Z", "ffvb,2026-02-31T12:00:00Z", "ffvb,not-a-date"})
  @DisplayName("Rejects unknown enums or invalid nested dates")
  void rejectsInvalidNestedWork(String family, String date) {
    // Given
    UUID incarnationId = UUID.fromString("00000000-0000-4000-8000-000000000001");
    body =
        """
        {
          "controls": [{
            "id": "00000000-0000-4000-8000-000000000002",
            "family": "%s",
            "revision": 0,
            "enabled": true,
            "lastStartedAt": "%s"
          }],
          "validations": []
        }
        """
            .formatted(family, date);

    // When / Then
    assertThatThrownBy(() -> api.getCollectionWork(incarnationId))
        .isInstanceOf(RestClientException.class);
  }

  @Test
  @DisplayName("Accepts valid nested fields and additive nested response data")
  void acceptsNestedWork() {
    // Given
    UUID incarnationId = UUID.fromString("00000000-0000-4000-8000-000000000001");
    UUID controlId = UUID.fromString("00000000-0000-4000-8000-000000000002");
    body =
        """
        {
          "controls": [{
            "id": "%s",
            "family": "ffvb",
            "revision": 7,
            "enabled": true,
            "lastStartedAt": "2026-10-16T12:00:00Z",
            "future": true
          }],
          "validations": []
        }
        """
            .formatted(controlId);

    // When
    CollectionWorkInternalResponse result = api.getCollectionWork(incarnationId);

    // Then
    assertThat(result.getControls())
        .singleElement()
        .satisfies(
            control -> {
              assertThat(control.getId()).isEqualTo(controlId);
              assertThat(control.getFamily()).isEqualTo(CollectionFamilyEnum.FFVB);
              assertThat(control.getRevision()).isEqualTo(7L);
              assertThat(control.getEnabled()).isTrue();
              assertThat(control.getLastStartedAt())
                  .isEqualTo(OffsetDateTime.parse("2026-10-16T12:00:00Z"));
            });
    assertThat(result.getValidations()).isEmpty();
  }

  @Test
  @DisplayName("Bounds a write waiting for its response without replay")
  void boundsUncertainWrite() {
    // Given
    stall = true;
    RegisterCollectorRuntimeInternalRequest request =
        new RegisterCollectorRuntimeInternalRequest()
            .revision(0L)
            .incarnationId(UUID.fromString("00000000-0000-4000-8000-000000000001"));

    // When
    Throwable failure =
        assertTimeout(
            Duration.ofSeconds(2),
            () -> catchThrowable(() -> api.registerCollectorRuntime(request)));

    // Then
    assertThat(failure).isInstanceOf(RestClientException.class);
    assertThat(calls).hasValue(1);
  }
}
