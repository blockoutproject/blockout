package com.blockout.backend.notifications.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.blockout.backend.notifications.application.PushProvider;
import com.blockout.backend.notifications.application.PushProvider.Message;
import com.blockout.backend.notifications.application.PushProvider.Status;
import com.blockout.backend.notifications.application.PushSubscriptionStore.Target;
import com.blockout.backend.notifications.domain.NotificationFamily;
import com.blockout.backend.notifications.domain.NotificationMessage;
import com.niamedtech.expo.exposerversdk.ExpoPushNotificationClient;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.slf4j.LoggerFactory;
import org.springframework.boot.http.client.HttpClientSettings;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Actual SDK, production native transport and serialization against disposable loopback HTTP. */
@DisplayName("Expo Java SDK single native HTTP attempt")
class ExpoPushTransportIntegrationTest {
  private static final UUID SUBSCRIPTION = UUID.fromString("00000000-0000-4000-8000-000000002801");
  private static final UUID OWNER = UUID.fromString("00000000-0000-4000-8000-000000002802");
  private static final UUID NOTIFICATION = UUID.fromString("00000000-0000-4000-8000-000000002803");
  private static final UUID MATCH = UUID.fromString("00000000-0000-4000-8000-000000002804");

  @ParameterizedTest
  @CsvSource({"send,429", "send,503", "getReceipts,429", "getReceipts,503"})
  @DisplayName("A native refusal never replays a send or receipt POST")
  void refusesNativeReplay(String operation, int refusal) throws Exception {
    // Given
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    AtomicInteger requests = new AtomicInteger();
    AtomicReference<String> body = new AtomicReference<>();
    AtomicReference<String> authorization = new AtomicReference<>();
    server.createContext(
        "/push/",
        exchange -> {
          body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
          int attempt = requests.incrementAndGet();
          // The SDK cannot classify an empty refusal body; it remains ordinary unknown evidence.
          byte[] response =
              attempt == 1 ? new byte[0] : "{\"data\":[]}".getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(attempt == 1 ? refusal : 200, response.length);
          exchange.getResponseBody().write(response);
          exchange.close();
        });
    server.start();
    try (CloseableHttpClient http =
        new PushDeliveryConfiguration()
            .pushHttpClient(
                HttpClientSettings.defaults()
                    .withConnectTimeout(Duration.ofSeconds(3))
                    .withReadTimeout(Duration.ofSeconds(5)))) {
      PushProvider provider = provider(http, server);
      Message message =
          new Message(
              new Target(SUBSCRIPTION, 1, "ExponentPushToken[synthetic]"),
              OWNER,
              NOTIFICATION,
              MATCH,
              NotificationMessage.render(
                  NotificationFamily.ENRICHED_RESULT, "Nantes - Tours", "3-1"));

      // When
      Status outcome =
          operation.equals("send")
              ? provider.send(List.of(message)).getFirst().status()
              : provider.receipts(List.of("ticket")).get("ticket").status();

      // Then
      assertThat(requests.get()).isEqualTo(1);
      assertThat(outcome).isEqualTo(Status.UNKNOWN);
      assertThat(authorization.get()).isEqualTo("Bearer synthetic-not-a-credential");
      JsonNode payload = JsonMapper.builder().build().readTree(body.get());
      if (operation.equals("send")) {
        JsonNode notification = payload.get(0);
        assertThat(notification.size()).isEqualTo(4);
        assertThat(notification.path("to").size()).isEqualTo(1);
        assertThat(notification.path("to").get(0).asString()).isEqualTo(message.target().address());
        assertThat(notification.path("title").asString()).isEqualTo("Résultat et rediffusion");
        assertThat(notification.path("body").asString())
            .isEqualTo("Nantes - Tours. Score final : 3-1. Rediffusion disponible.");
        assertThat(notification.path("data").size()).isEqualTo(3);
        assertThat(notification.path("data").path("ownerAccountId").asString())
            .isEqualTo(message.ownerAccountId().toString());
        assertThat(notification.at("/data/notificationId").asString())
            .isEqualTo(NOTIFICATION.toString());
        assertThat(notification.at("/data/matchId").asString()).isEqualTo(MATCH.toString());
        assertThat(notification.has("badge")).isFalse();
        assertThat(notification.has("ttl")).isFalse();
        assertThat(notification.has("expiration")).isFalse();
      } else {
        assertThat(payload.path("ids").get(0).asString()).isEqualTo("ticket");
      }
    } finally {
      server.stop(0);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"send", "getReceipts"})
  @DisplayName("Reports each invalid credential result while preserving individual SDK outcomes")
  void mapsNativePartialEvidence(String operation) throws Exception {
    // Given
    Logger logger = (Logger) LoggerFactory.getLogger(ExpoPushClient.class);
    ListAppender<ILoggingEvent> events = new ListAppender<>();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    AtomicInteger requests = new AtomicInteger();
    server.createContext(
        "/push/",
        exchange -> {
          exchange.getRequestBody().readAllBytes();
          requests.incrementAndGet();
          String response =
              operation.equals("send")
                  ? """
                    {"data":[
                      {"status":"ok","id":"accepted"},
                      {"status":"error","details":{"error":"DeviceNotRegistered"}},
                      {"status":"error","details":{"error":"InvalidCredentials"}},
                      {"status":"error","details":{"error":"InvalidCredentials"}}
                    ]}
                    """
                  : """
                    {"data":{
                      "other":{"status":"error","details":{"error":"MismatchSenderId"}},
                      "invalid":{"status":"error","details":{"error":"DeviceNotRegistered"}},
                      "first":{"status":"error","details":{"error":"InvalidCredentials"}},
                      "second":{"status":"error","details":{"error":"InvalidCredentials"}}
                    }}
                    """;
          byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
    try (CloseableHttpClient http =
        new PushDeliveryConfiguration().pushHttpClient(HttpClientSettings.defaults())) {
      PushProvider provider = provider(http, server);
      Message message =
          new Message(
              new Target(SUBSCRIPTION, 1, "ExponentPushToken[synthetic]"),
              OWNER,
              NOTIFICATION,
              MATCH,
              new NotificationMessage("Sport", "Faits actuels"));
      events.start();
      logger.addAppender(events);

      // When
      List<PushProvider.Outcome> outcomes;
      if (operation.equals("send")) {
        outcomes = provider.send(List.of(message, message, message, message));
      } else {
        List<String> ids = List.of("other", "invalid", "first", "second", "missing");
        Map<String, PushProvider.Outcome> receipts = provider.receipts(ids);
        outcomes = ids.stream().map(receipts::get).toList();
      }

      // Then
      assertThat(requests.get()).isEqualTo(1);
      if (operation.equals("send")) {
        assertThat(outcomes.getFirst())
            .isEqualTo(new PushProvider.Outcome(Status.ACCEPTED, "accepted"));
        assertThat(outcomes)
            .extracting(PushProvider.Outcome::status)
            .containsExactly(
                Status.ACCEPTED, Status.DEVICE_NOT_REGISTERED, Status.REJECTED, Status.REJECTED);
      } else {
        assertThat(outcomes)
            .extracting(PushProvider.Outcome::status)
            .containsExactly(
                Status.REJECTED,
                Status.DEVICE_NOT_REGISTERED,
                Status.REJECTED,
                Status.REJECTED,
                Status.UNKNOWN);
      }
      assertThat(events.list)
          .hasSize(2)
          .allSatisfy(
              event -> {
                assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                assertThat(event.getFormattedMessage())
                    .isEqualTo(
                        "Push credentials or project configuration require authorized manual correction");
                assertThat(event.getThrowableProxy()).isNull();
                assertThat(event.getKeyValuePairs())
                    .extracting(pair -> pair.key, pair -> pair.value)
                    .containsExactlyInAnyOrder(
                        tuple("operation", "sporting_push_configuration"),
                        tuple("provider", "expo"),
                        tuple("outcome", "invalid"),
                        tuple("reason", "credentials_or_project"));
              });
    } finally {
      logger.detachAppender(events);
      events.stop();
      server.stop(0);
    }
  }

  private static PushProvider provider(CloseableHttpClient http, HttpServer server) {
    ExpoPushNotificationClient sdk =
        new PushDeliveryConfiguration()
            .expoPushSdkBuilder(
                http,
                new PushProperties(
                    true,
                    UUID.fromString("00000000-0000-4000-8000-000000000001"),
                    "synthetic-not-a-credential"))
            .setBaseUri("http://127.0.0.1:" + server.getAddress().getPort())
            .build();
    return new ExpoPushClient(sdk, Mappers.getMapper(ExpoPushMapper.class));
  }
}
