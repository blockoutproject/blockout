package com.blockout.collector.acquisition.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.blockout.collector.acquisition.infrastructure.CollectorStartup;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.ingestion.IngestionTestClient;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Exercises startup and one-attempt admission through a controlled generated HTTP peer. */
@DisplayName("Collector startup and uncertain admission through the generated client")
class CollectorLifecycleIntegrationTest {
  private HttpServer server;
  private IngestionTestClient transport;
  private final List<String> calls = new ArrayList<>();
  private UUID registered;
  private String cycle;
  private JsonNode selection;
  private boolean loseAdmission;
  private boolean loseRegistration;
  private boolean refuseAdmission;
  private boolean contradictoryPurpose;
  private boolean omitCandidate;
  private CollectorLifecycle lifecycle;
  private CollectionBackend backend;

  /** Starts a native local HTTP peer and a generated client with automatic retries disabled. */
  @BeforeEach
  void startPeer() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    JsonMapper json = JsonMapper.builder().build();
    server.createContext(
        "/ingestion",
        exchange -> {
          String method = exchange.getRequestMethod();
          String path = exchange.getRequestURI().getPath();
          calls.add(method + " " + path);
          String body;
          if (path.endsWith("collection-work")) {
            body =
                """
                {"controls":[{"id":"00000000-0000-4000-8000-000000000183","family":"ffvb",
                "seasonId":"00000000-0000-4000-8000-000000000184","revision":7,"enabled":true,
                "seasonState":"active","requestId":"00000000-0000-4000-8000-000000000185","requestedMode":"manual"}],
                "validations":[{"sourceBindingId":"00000000-0000-4000-8000-000000000186","revision":3,
                "candidateUrl":"https://www.ffvbbeach.org/source","seasonLabel":"2026/2027","provider":"ffvb","organizerReference":"ABCCS"}]}
                """;
          } else if (path.endsWith("collector-runtime")) {
            if (method.equals("PUT")) {
              registered =
                  UUID.fromString(
                      json.readTree(exchange.getRequestBody()).get("incarnationId").asText());
            }
            if (method.equals("PUT") && loseRegistration) {
              exchange.close();
              return;
            }
            body =
                "{\"revision\":1,\"incarnationId\":"
                    + (registered == null ? "null" : "\"" + registered + "\"")
                    + "}";
          } else if (method.equals("POST")) {
            JsonNode command = json.readTree(exchange.getRequestBody());
            selection = command.get("selection");
            UUID admitted = UUID.fromString(command.get("cycleId").asText());
            String purpose;
            if (command.get("sourceBindingId") != null) {
              String source = command.get("sourceBindingId").asText();
              purpose =
                  "\"sourceBindingId\":\""
                      + source
                      + "\",\"candidate\":{"
                      + "\"sourceBindingId\":\""
                      + source
                      + "\",\"revision\":7,"
                      + "\"candidateUrl\":\"https://lnv-web.dataproject.com/CompetitionHome.aspx?ID=901\","
                      + "\"seasonLabel\":\"2026/2027\",\"provider\":\"lnv\",\"organizerReference\":\"901\"}";
              if (omitCandidate) {
                purpose = "\"sourceBindingId\":\"" + source + "\"";
              }
            } else {
              purpose =
                  "\"controlId\":\""
                      + command.get("controlId").asText()
                      + "\",\"mode\":\"periodic\"";
            }
            cycle =
                "{\"id\":\""
                    + admitted
                    + "\",\"incarnationId\":\""
                    + registered
                    + "\","
                    + purpose
                    + ",\"cycleOrder\":3,\"state\":\"running\",\"startedAt\":\"2026-10-19T10:00:00Z\"}";
            if (contradictoryPurpose) {
              cycle =
                  cycle.replace(
                      "\"mode\":\"periodic\"",
                      "\"mode\":\"periodic\",\"sourceBindingId\":\"00000000-0000-4000-8000-000000000002\"");
            }
            if (refuseAdmission) {
              byte[] problem =
                  "{\"type\":\"urn:blockout:problem:invalid-cycle-context\",\"title\":\"Conflict\",\"status\":409}"
                      .getBytes(StandardCharsets.UTF_8);
              exchange.getResponseHeaders().add("Content-Type", "application/problem+json");
              exchange.sendResponseHeaders(409, problem.length);
              exchange.getResponseBody().write(problem);
              exchange.close();
              return;
            }
            if (loseAdmission) {
              exchange.close();
              return;
            }
            body = cycle;
          } else {
            body = cycle;
          }
          byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
    transport = IngestionTestClient.connect("http://127.0.0.1:" + server.getAddress().getPort());
    backend = transport.collectionBackend();
    lifecycle = new CollectorLifecycle(backend);
  }

  /** Releases the listener and the HTTP pool owned by this scenario. */
  @AfterEach
  void closePeer() throws Exception {
    server.stop(0);
    transport.close();
  }

  @Test
  @DisplayName("A selected passage freezes its roles at admission and retains worker ownership")
  void sendsSelectionOnce() {
    // Given
    lifecycle.start();
    UUID scope = new UUID(0, 7);
    CollectionBackend.Role role =
        new CollectionBackend.Role(
            scope, CollectionTargetKindEnum.CALENDAR, new UUID(0, 8), "source", false);

    // When
    lifecycle.runCycle(
        new UUID(0, 9),
        null,
        7,
        null,
        List.of(role),
        admitted -> assertThat(lifecycle.ownsCycle(admitted.getCycle().id())).isTrue());

    // Then
    assertThat(selection.size()).isOne();
    assertThat(selection.get(0).get("scopeId").asText()).isEqualTo(scope.toString());
    assertThat(selection.get(0).get("reference").asText()).isEqualTo("source");
    assertThat(selection.get(0).get("optional").asBoolean()).isFalse();
  }

  @Test
  @DisplayName(
      "Current-work polling maps generated conditional intent without admitting or reading providers")
  void readsGeneratedWork() {
    // Given
    lifecycle.start();

    // When
    CollectionBackend.Work work = backend.work(lifecycle.getIncarnationId());

    // Then
    assertThat(work.controls())
        .singleElement()
        .satisfies(
            control -> {
              assertThat(control.revision()).isEqualTo(7);
              assertThat(control.requestedMode())
                  .isEqualTo(
                      com.blockout.collector.generated.ingestion.model.CollectionModeEnum.MANUAL);
              assertThat(control.requestId())
                  .isEqualTo(UUID.fromString("00000000-0000-4000-8000-000000000185"));
            });
    assertThat(work.validations())
        .singleElement()
        .satisfies(
            candidate -> {
              assertThat(candidate.provider()).isEqualTo(CollectionProviderEnum.FFVB);
              assertThat(candidate.revision()).isEqualTo(3);
              assertThat(candidate.sourceBindingId())
                  .isEqualTo(UUID.fromString("00000000-0000-4000-8000-000000000186"));
            });
    assertThat(calls)
        .containsExactly(
            "GET /ingestion/collector-runtime",
            "PUT /ingestion/collector-runtime",
            "GET /ingestion/collection-work");
  }

  @Test
  @DisplayName("Reads then registers the startup UUID once before accepting work")
  void registersOneStartup() throws Exception {

    // Given
    AcquisitionScheduler scheduler = mock(AcquisitionScheduler.class);

    // When
    new CollectorStartup(lifecycle, scheduler).run(new DefaultApplicationArguments());

    // Then
    verify(scheduler).start();
    assertThat(calls)
        .containsExactly("GET /ingestion/collector-runtime", "PUT /ingestion/collector-runtime");
    assertThat(registered).isEqualTo(lifecycle.getIncarnationId());
    assertThatThrownBy(lifecycle::start).isInstanceOf(IllegalStateException.class);
    assertThat(calls).hasSize(2);
  }

  @Test
  @DisplayName(
      "A lost admission response exposes no provider capability and triggers no confirmation read")
  void refusesLostAdmission() {
    // Given
    lifecycle.start();
    loseAdmission = true;
    UUID control = UUID.fromString("00000000-0000-4000-8000-000000000001");

    // When / Then
    assertThatThrownBy(() -> lifecycle.admit(control, null, 0, null))
        .isInstanceOfSatisfying(
            CollectionBackendFailure.class,
            failure ->
                assertThat(failure.getKind()).isEqualTo(CollectionBackendFailure.Kind.UNCONFIRMED));
    assertThat(calls.subList(2, calls.size())).containsExactly("POST /ingestion/collection-cycles");
  }

  @Test
  @DisplayName("Confirmed admission retains the exact candidate from its original response")
  void retainsConfirmedCandidate() {
    // Given
    lifecycle.start();
    UUID source = UUID.fromString("00000000-0000-4000-8000-000000000151");

    // When
    CollectorLifecycle.AdmittedCycle context = lifecycle.admit(null, source, 7, null);

    // Then
    assertThat(context.getCycle().sourceBindingId()).isEqualTo(source);
    assertThat(context.getCycle().mode()).isNull();
    assertThat(context.getCycle().candidate())
        .isEqualTo(
            new CollectionBackend.Candidate(
                URI.create("https://lnv-web.dataproject.com/CompetitionHome.aspx?ID=901"),
                "2026/2027",
                CollectionProviderEnum.LNV,
                "901"));
    assertThat(calls.subList(2, calls.size())).containsExactly("POST /ingestion/collection-cycles");
    assertThat(context.nextReadOrdinal()).isEqualTo(1);
  }

  @Test
  @DisplayName("A lost startup acknowledgement fails startup without a recovery read")
  void refusesLostRegistration() {
    // Given
    loseRegistration = true;

    // When / Then
    assertThatThrownBy(lifecycle::start).isInstanceOf(CollectionBackendFailure.class);
    assertThat(lifecycle.isActive()).isFalse();
    assertThat(calls)
        .containsExactly("GET /ingestion/collector-runtime", "PUT /ingestion/collector-runtime");
    assertThat(registered).isEqualTo(lifecycle.getIncarnationId());
  }

  @Test
  @DisplayName("Supersession stops new reads and never automatically registers again")
  void stopsSupersededProcess() {
    // Given
    lifecycle.start();
    CollectorLifecycle.AdmittedCycle old =
        lifecycle.admit(UUID.fromString("00000000-0000-4000-8000-000000000151"), null, 0, null);
    registered = UUID.fromString("00000000-0000-4000-8000-000000000099");
    refuseAdmission = true;

    // When / Then
    assertThatThrownBy(
            () ->
                lifecycle.admit(
                    UUID.fromString("00000000-0000-4000-8000-000000000151"), null, 0, null))
        .isInstanceOf(CollectionBackendFailure.class);
    assertThatThrownBy(old::nextReadOrdinal).isInstanceOf(IllegalStateException.class);
    int observedCalls = calls.size();
    assertThatThrownBy(
            () ->
                lifecycle.admit(
                    UUID.fromString("00000000-0000-4000-8000-000000000151"), null, 0, null))
        .isInstanceOf(IllegalStateException.class);
    assertThat(calls).hasSize(observedCalls);
    assertThat(calls.stream().filter(call -> call.startsWith("PUT"))).hasSize(1);
  }

  @Test
  @DisplayName("A validation cycle missing its candidate never becomes provider authorization")
  void refusesMissingCandidate() {
    // Given
    lifecycle.start();
    omitCandidate = true;

    // When / Then
    assertThatThrownBy(
            () ->
                lifecycle.admit(
                    null, UUID.fromString("00000000-0000-4000-8000-000000000151"), 7, null))
        .isInstanceOf(IllegalStateException.class);
    assertThat(calls.subList(2, calls.size())).containsExactly("POST /ingestion/collection-cycles");
  }

  @Test
  @DisplayName("A contradictory generated cycle never becomes provider authorization")
  void refusesContradictoryContext() {
    // Given
    lifecycle.start();
    contradictoryPurpose = true;

    // When / Then
    assertThatThrownBy(
            () ->
                lifecycle.admit(
                    UUID.fromString("00000000-0000-4000-8000-000000000151"), null, 0, null))
        .isInstanceOf(IllegalStateException.class);
  }
}
