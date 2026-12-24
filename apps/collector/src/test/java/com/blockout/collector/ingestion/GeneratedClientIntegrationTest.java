package com.blockout.collector.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendClient;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendMapperImpl;
import com.blockout.collector.generated.ingestion.ApiClient;
import com.blockout.collector.generated.ingestion.api.CollectionApi;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.generated.ingestion.api.FfvbDispatchApi;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.CollectionWorkInternalResponse;
import com.blockout.collector.generated.ingestion.model.CollectorRuntimeInternalResponse;
import com.blockout.collector.generated.ingestion.model.FfvbDemandInternalResponse;
import com.blockout.collector.generated.ingestion.model.FfvbHoldEnum;
import com.blockout.collector.generated.ingestion.model.FfvbOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.FfvbPurposeEnum;
import com.blockout.collector.generated.ingestion.model.FfvbReservationInternalResponse;
import com.blockout.collector.generated.ingestion.model.FfvbRoleInternalRequest;
import com.blockout.collector.generated.ingestion.model.RegisterCollectorRuntimeInternalRequest;
import com.blockout.collector.generated.ingestion.model.ReportFfvbOutcomeInternalRequest;
import com.blockout.collector.generated.ingestion.model.ReserveFfvbInternalRequest;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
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
import tools.jackson.databind.JsonNode;

/** Exercises real generated serialization and decoding against an isolated HTTP server. */
@DisplayName("Generated ingestion client boundary")
class GeneratedClientIntegrationTest {
  private enum Acknowledgement {
    EVIDENCE,
    COMPLETION
  }

  private HttpServer server;
  private CollectorOperationsApi api;
  private volatile String body;
  private volatile byte[] received;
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
          received = exchange.getRequestBody().readAllBytes();
          if (stall) {
            try {
              releaseResponse.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
              Thread.currentThread().interrupt();
            }
            exchange.close();
            return;
          }
          if (body == null) {
            exchange.sendResponseHeaders(204, -1);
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
  @DisplayName("Reads the FFVB hold without inventing a deadline or access")
  void readsSuspendedDemand() {
    // Given
    body =
        """
        {
          "evaluatedAt": "2026-10-16T12:00:00Z",
          "access": {
            "startsUntilBackground": 1,
            "reserved": false,
            "hold": "rate-limited",
            "probe": false
          },
          "controls": [],
          "validations": []
        }
        """;

    // When
    FfvbDemandInternalResponse demand =
        new FfvbDispatchApi(api.getApiClient()).getFfvbDemand(UUID.randomUUID());

    // Then
    assertThat(demand.getNextDueAt()).isNull();
    assertThat(demand.getAccess().getHold()).isEqualTo(FfvbHoldEnum.RATE_LIMITED);
    assertThat(demand.getAccess().getRetryAfter()).isNull();
    assertThat(demand.getAccess().getStartsUntilBackground()).isOne();
    assertThat(demand.getAccess().getProbe()).isFalse();
  }

  @Test
  @DisplayName("Transmits the selected FFVB role and reads its granted observation order")
  void exchangesPublicationGrant() {
    // Given
    UUID source = UUID.randomUUID();
    UUID reservation = UUID.randomUUID();
    URI url = URI.create("https://example.invalid/catalogue");
    ReserveFfvbInternalRequest request =
        new ReserveFfvbInternalRequest()
            .incarnationId(UUID.randomUUID())
            .purpose(FfvbPurposeEnum.PUBLICATION)
            .controlId(UUID.randomUUID())
            .revision(7L)
            .url(url)
            .addRolesItem(
                new FfvbRoleInternalRequest()
                    .sourceBindingId(source)
                    .scopeId(source)
                    .kind(CollectionTargetKindEnum.DISCOVERY));
    body =
        """
        {
          "reservationId": "%s",
          "grants": [{
            "cycleId": "%s",
            "cycleOrder": 8,
            "readOrdinal": 12,
            "optional": false,
            "target": {
              "scopeId": "%s",
              "kind": "discovery",
              "sourceBindingId": "%s",
              "url": "%s"
            }
          }]
        }
        """
            .formatted(reservation, UUID.randomUUID(), source, source, url);

    // When
    FfvbReservationInternalResponse result =
        new FfvbDispatchApi(api.getApiClient()).reserveFfvbRequest(request);

    // Then
    JsonNode sent = api.getApiClient().getJsonMapper().readTree(received);
    assertThat(sent.get("purpose").asText()).isEqualTo("publication");
    assertThat(sent.at("/roles/0/sourceBindingId").asText()).isEqualTo(source.toString());
    assertThat(sent.at("/roles/0/kind").asText()).isEqualTo("discovery");
    assertThat(sent.has("previousReservationId")).isFalse();
    assertThat(result.getReservationId()).isEqualTo(reservation);
    assertThat(result.getGrants().getFirst().getReadOrdinal()).isEqualTo(12L);
    assertThat(result.getGrants().getFirst().getTarget().getUrl()).isEqualTo(url);
  }

  @Test
  @DisplayName("Reports a pre-send refusal once without an invented start or delay")
  void reportsUnusedReservation() {
    // Given
    UUID reservation = UUID.randomUUID();
    ReportFfvbOutcomeInternalRequest outcome =
        new ReportFfvbOutcomeInternalRequest()
            .incarnationId(UUID.randomUUID())
            .reservationId(reservation)
            .outcome(FfvbOutcomeEnum.LOCAL_REFUSAL);

    // When
    new FfvbDispatchApi(api.getApiClient()).reportFfvbOutcome(outcome);

    // Then
    JsonNode sent = api.getApiClient().getJsonMapper().readTree(received);
    assertThat(sent.get("reservationId").asText()).isEqualTo(reservation.toString());
    assertThat(sent.get("outcome").asText()).isEqualTo("local-refusal");
    assertThat(sent.has("startedAt")).isFalse();
    assertThat(sent.has("retryAfter")).isFalse();
    assertThat(calls).hasValue(1);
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

  @ParameterizedTest(name = "{0} preserves an undecodable response as unconfirmed")
  @EnumSource(Acknowledgement.class)
  @DisplayName("An invalid successful acknowledgement still requires generated decoding")
  void reportsUndecodableAcknowledgement(Acknowledgement operation) {
    // Given
    body = "{";
    UUID cycle = UUID.fromString("00000000-0000-4000-8000-000000000001");
    UUID pool = UUID.fromString("00000000-0000-4000-8000-000000000002");
    Instant observedAt = Instant.parse("2026-10-16T12:00:00Z");
    CollectionBackend backend =
        new CollectionBackendClient(
            api, new CollectionApi(api.getApiClient()), new CollectionBackendMapperImpl());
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
