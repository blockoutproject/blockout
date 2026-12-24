package com.blockout.collector.acquisition.infrastructure.provider;

import static com.blockout.collector.acquisition.ffvb.FfvbBudgetFixture.budget;
import static com.blockout.collector.config.AcquisitionFixture.acquisitionConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.mockito.Mockito.mock;

import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.config.AcquisitionConfiguration;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.ingestion.IngestionTestClient;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.channels.ServerSocketChannel;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.apache.hc.client5.http.HttpResponseException;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.impl.bootstrap.HttpServer;
import org.apache.hc.core5.http.impl.bootstrap.ServerBootstrap;
import org.apache.hc.core5.http.io.HttpRequestHandler;
import org.apache.hc.core5.http.io.entity.EntityTemplate;
import org.assertj.core.api.AbstractThrowableAssert;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Provider proxy routes")
class ProviderProxyIntegrationTest {
  private static final String CONNECTION_FAILURES = "collection.provider.connection.failures";
  private static final String EXCHANGE = "collection.provider.exchange";

  private final List<String> requests = new CopyOnWriteArrayList<>();
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final AcquisitionConfiguration configuration = acquisitionConfiguration(meters);
  private final CollectorLifecycle lifecycle = mock(CollectorLifecycle.class);

  @ParameterizedTest
  @CsvSource({
    "direct,direct,direct",
    "first,direct,direct",
    "direct,first,direct",
    "direct,direct,first",
    "first,first,direct",
    "first,direct,first",
    "direct,first,first",
    "first,first,first",
    "first,second,second"
  })
  @DisplayName("Each provider uses its selected route for every request")
  void routesProviderReads(String ffvbRoute, String lnvRoute, String ignRoute) throws IOException {
    // Given
    try (HttpServer origin = peer("direct", 200);
        HttpServer first = peer("first", 200);
        HttpServer second = peer("second", 200)) {
      Map<String, String> proxies = Map.of("first", url(first), "second", url(second));
      URI base = URI.create(url(origin));
      AcquisitionProperties settings =
          settings(base, proxies.get(ffvbRoute), proxies.get(lnvRoute), proxies.get(ignRoute));
      try (ProviderHttpClient ffvb =
              configuration.ffvbProviderClient(settings, lifecycle, budget(meters));
          ProviderHttpClient lnv = configuration.lnvProviderClient(settings, lifecycle);
          ProviderHttpClient ign = configuration.ignProviderClient(settings, lifecycle)) {
        // When
        ffvb.currentEntryPage(base.resolve("/entry"));
        ffvb.page(base.resolve("/candidate"));
        ffvb.page(base.resolve("/calendar"));
        ffvb.postExport(base.resolve("/export"), List.of(), StandardCharsets.UTF_8);
        ffvb.postPage(base.resolve("/club"), List.of(), StandardCharsets.UTF_8);
        lnv.page(base.resolve("/menu"));
        lnv.page(base.resolve("/calendar"));
        lnv.postPage(base.resolve("/document"), List.of(), StandardCharsets.UTF_8);
        ign.readStatus(base.resolve("/address"), List.of(), Set.of(200));
        ign.readStatus(base.resolve("/city"), List.of(), Set.of(200));

        // Then
        assertThat(requests)
            .containsExactly(
                ffvbRoute + " GET /entry",
                ffvbRoute + " GET /candidate",
                ffvbRoute + " GET /calendar",
                ffvbRoute + " POST /export",
                ffvbRoute + " POST /club",
                lnvRoute + " GET /menu",
                lnvRoute + " GET /calendar",
                lnvRoute + " POST /document",
                ignRoute + " GET /address",
                ignRoute + " GET /city");
        assertThat(
                meters
                    .get(EXCHANGE)
                    .tags("provider", "ffvb", "operation", "current_entry")
                    .counter()
                    .count())
            .isEqualTo(1);
        assertThat(
                meters
                    .get(EXCHANGE)
                    .tags("provider", "ffvb", "operation", "ordinary", "method", "POST")
                    .counter()
                    .count())
            .isEqualTo(1);
        assertThat(
                meters
                    .get(EXCHANGE)
                    .tags("provider", "ffvb", "operation", "export", "method", "POST")
                    .counter()
                    .count())
            .isEqualTo(1);
      }
    }
  }

  @ParameterizedTest
  @CsvSource({"ign,ordinary", "ffvb,current_entry"})
  @DisplayName("Both providers keep the proxy after a redirect and only IGN retries a 503")
  void keepsRoute(String provider, String operation) throws IOException {
    // Given
    try (HttpServer origin = peer("direct", 200);
        HttpServer proxy =
            peer(
                "proxy",
                response -> {
                  switch (requests.size()) {
                    case 1 -> {
                      response.setCode(302);
                      response.setHeader("Location", url(origin) + "/city");
                    }
                    case 2 -> response.setCode(503);
                    default -> response.setCode(200);
                  }
                })) {
      URI base = URI.create(url(origin));
      boolean discovery = provider.equals("ffvb");
      AcquisitionProperties settings = settings(base, url(proxy), null, url(proxy));
      try (ProviderHttpClient client =
          discovery
              ? configuration.ffvbProviderClient(settings, lifecycle, budget(meters))
              : configuration.ignProviderClient(settings, lifecycle)) {
        // When / Then
        if (discovery) {
          assertThatThrownBy(() -> client.currentEntryPage(base.resolve("/address")))
              .hasRootCauseInstanceOf(HttpResponseException.class);
          assertThat(requests).containsExactly("proxy GET /address", "proxy GET /city");
        } else {
          client.readStatus(base.resolve("/address"), List.of(), Set.of(200));
          assertThat(requests)
              .containsExactly("proxy GET /address", "proxy GET /city", "proxy GET /city");
        }
        assertThat(
                meters.get(EXCHANGE).tags("provider", provider, "operation", operation).counters())
            .extracting(counter -> counter.getId().getTag("status"))
            .containsExactlyInAnyOrderElementsOf(
                discovery ? List.of("302", "503") : List.of("302", "503", "200"));
      }
    }
  }

  @Test
  @DisplayName("A proxied redirect cannot send a second request outside the provider origins")
  void rejectsForeignRedirect() throws IOException {
    // Given
    try (HttpServer origin = peer("direct", 200);
        HttpServer foreign = peer("foreign", 200);
        HttpServer proxy =
            peer(
                "proxy",
                response -> {
                  response.setCode(302);
                  response.setHeader("Location", url(foreign) + "/outside");
                })) {
      URI base = URI.create(url(origin));
      AcquisitionProperties settings = settings(base, null, url(proxy), null);
      try (ProviderHttpClient lnv = configuration.lnvProviderClient(settings, lifecycle)) {
        // When / Then
        assertThatThrownBy(() -> lnv.page(base.resolve("/calendar")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Unsupported provider origin");
        assertThat(requests).containsExactly("proxy GET /calendar");
      }
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {403, 407})
  @DisplayName("A shared proxy refusal fails each provider without a supplier exchange")
  void recordsTunnelRefusal(int status) throws Exception {
    // Given
    try (HttpServer proxy = peer("proxy", status);
        HttpServer internalServer = peer("direct", 200);
        ServerSocketChannel target = ServerSocketChannel.open()) {
      // A direct TLS handshake would leave a TCP connection even without a decoded request.
      target.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
      target.configureBlocking(false);
      URI origin =
          new URI(
              "https",
              null,
              target.socket().getInetAddress().getHostAddress(),
              target.socket().getLocalPort(),
              null,
              null,
              null);
      AcquisitionProperties settings = settings(origin, url(proxy), url(proxy), url(proxy));
      try (ProviderHttpClient ffvb =
              configuration.ffvbProviderClient(settings, lifecycle, budget(meters));
          ProviderHttpClient lnv = configuration.lnvProviderClient(settings, lifecycle);
          ProviderHttpClient ign = configuration.ignProviderClient(settings, lifecycle)) {
        // When / Then
        assertThatThrownBy(() -> ffvb.page(origin.resolve("/calendar")))
            .isInstanceOf(PermitUnavailable.class)
            .hasCauseInstanceOf(UncheckedIOException.class);
        assertThatThrownBy(() -> lnv.page(origin.resolve("/standings")))
            .isInstanceOf(UncheckedIOException.class);
        assertThatThrownBy(() -> ign.readStatus(origin.resolve("/address"), List.of(), Set.of(200)))
            .isInstanceOf(UncheckedIOException.class);
        assertThat(target.accept()).isNull();
        try (IngestionTestClient internal = IngestionTestClient.connect(url(internalServer))) {
          new CollectorOperationsApi(internal.api()).getCollectorRuntime();
        }
        String tunnel = "proxy CONNECT " + origin.getAuthority();
        assertThat(requests)
            .containsExactly(tunnel, tunnel, tunnel, "direct GET /ingestion/collector-runtime");
        assertConnectionFailure("ffvb", "proxy", "tunnel_refused", Integer.toString(status));
        assertConnectionFailure("lnv", "proxy", "tunnel_refused", Integer.toString(status));
        assertConnectionFailure("ign", "proxy", "tunnel_refused", Integer.toString(status));
      }
    }
  }

  @ParameterizedTest
  @CsvSource({
    "lnv,http,407,proxy_auth_required",
    "lnv,https,403,tunnel_refused",
    "lnv,https,407,tunnel_refused",
    "ffvb,http,407,proxy_auth_required",
    "ffvb,https,403,tunnel_refused",
    "ffvb,https,407,tunnel_refused"
  })
  @DisplayName("A proxy refusal aborts without draining an open response body")
  void abortsProxyRefusal(String provider, String scheme, int status, String reason)
      throws IOException {
    // Given
    CountDownLatch release = new CountDownLatch(1);
    EntityTemplate openBody =
        new EntityTemplate(
            ContentType.TEXT_PLAIN,
            output -> {
              output.write('x');
              output.flush();
              try {
                release.await(5, TimeUnit.SECONDS);
              } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
              }
            });
    try (HttpServer origin = peer("direct", 200);
        HttpServer proxy =
            peer(
                "proxy",
                response -> {
                  response.setCode(status);
                  response.setEntity(openBody);
                })) {
      URI base = URI.create(scheme + "://127.0.0.1:" + origin.getLocalPort());
      AcquisitionProperties settings = settings(base, url(proxy), url(proxy), null);
      try (ProviderHttpClient client =
          provider.equals("ffvb")
              ? configuration.ffvbProviderClient(settings, lifecycle, budget(meters))
              : configuration.lnvProviderClient(settings, lifecycle)) {
        // When / Then
        assertTimeout(
            Duration.ofSeconds(2),
            () -> {
              AbstractThrowableAssert<?, ? extends Throwable> refused =
                  assertThatThrownBy(() -> client.page(base.resolve("/calendar")));
              if (provider.equals("ffvb")) {
                refused
                    .isInstanceOfSatisfying(
                        PermitUnavailable.class,
                        failure -> assertThat(failure.isExchangeStarted()).isFalse())
                    .hasCauseInstanceOf(UncheckedIOException.class);
              } else {
                refused.isInstanceOf(UncheckedIOException.class);
              }
            });
        assertThat(requests)
            .containsExactly(
                scheme.equals("https")
                    ? "proxy CONNECT " + base.getAuthority()
                    : "proxy GET /calendar");
        assertConnectionFailure(provider, "proxy", reason, Integer.toString(status));
      } finally {
        release.countDown();
      }
    }
  }

  @Test
  @DisplayName("An origin refusal remains a supplier exchange")
  void recordsOriginRefusal() throws IOException {
    // Given
    try (HttpServer origin = peer("direct", 403)) {
      URI base = URI.create(url(origin));
      AcquisitionProperties settings = settings(base, null, null, null);
      try (ProviderHttpClient lnv = configuration.lnvProviderClient(settings, lifecycle)) {
        // When / Then
        assertThatThrownBy(() -> lnv.page(base.resolve("/calendar")))
            .isInstanceOf(UncheckedIOException.class);
        assertThat(meters.find(CONNECTION_FAILURES).counters()).isEmpty();
        assertThat(meters.get(EXCHANGE).tags("provider", "lnv", "status", "403").counter().count())
            .isEqualTo(1);
      }
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"proxy", "direct"})
  @DisplayName("TCP refusal is attributed to the selected route without fallback")
  void recordsConnectionRefusal(String route) throws IOException {
    // Given
    try (HttpServer origin = peer("direct", 200);
        Socket reservation = new Socket("127.0.0.1", origin.getLocalPort())) {
      // The outgoing connection reserves its local port without listening for new connections.
      String endpoint = "http://127.0.0.1:" + reservation.getLocalPort();
      boolean proxied = route.equals("proxy");
      URI base = URI.create(proxied ? url(origin) : endpoint);
      AcquisitionProperties settings = settings(base, null, proxied ? endpoint : null, null);
      try (ProviderHttpClient lnv = configuration.lnvProviderClient(settings, lifecycle)) {
        // When / Then
        assertThatThrownBy(() -> lnv.page(base.resolve("/calendar")))
            .isInstanceOf(UncheckedIOException.class);
        assertThat(requests).isEmpty();
        assertConnectionFailure("lnv", route, "connect", "no_response");
      }
    }
  }

  private void assertConnectionFailure(
      String provider, String route, String reason, String status) {
    assertThat(meters.find(EXCHANGE).counters()).isEmpty();
    Counter failure = meters.get(CONNECTION_FAILURES).tag("provider", provider).counter();
    assertThat(failure.count()).isEqualTo(1);
    assertThat(failure.getId().getTags())
        .containsExactlyInAnyOrder(
            Tag.of("provider", provider),
            Tag.of("route", route),
            Tag.of("reason", reason),
            Tag.of("status", status));
  }

  /** Local peers answer requests themselves, including CONNECT, without forwarding traffic. */
  private HttpServer peer(String name, int status) throws IOException {
    return peer(name, response -> response.setCode(status));
  }

  private HttpServer peer(String name, Consumer<ClassicHttpResponse> reply) throws IOException {
    HttpRequestHandler handler =
        (request, response, context) -> {
          requests.add(name + " " + request.getMethod() + " " + request.getRequestUri());
          reply.accept(response);
        };
    HttpServer server =
        ServerBootstrap.bootstrap()
            .setLocalAddress(InetAddress.getByName("127.0.0.1"))
            .setRequestRouter((request, context) -> handler)
            .create();
    server.start();
    return server;
  }

  private String url(HttpServer peer) {
    return "http://127.0.0.1:" + peer.getLocalPort();
  }

  private AcquisitionProperties settings(
      URI origin, String ffvbProxy, String lnvProxy, String ignProxy) {
    List<String> origins = List.of(origin.toString());
    return new AcquisitionProperties(
        origins,
        origins,
        origins,
        Duration.ofSeconds(3),
        32,
        1,
        null,
        10,
        null,
        Duration.ZERO,
        null,
        null,
        List.of(),
        ffvbProxy,
        lnvProxy,
        ignProxy);
  }
}
