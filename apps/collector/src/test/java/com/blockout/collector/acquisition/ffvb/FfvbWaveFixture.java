package com.blockout.collector.acquisition.ffvb;

import static com.blockout.collector.config.AcquisitionFixture.acquisitionConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectPassage;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.Facts;
import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.ReportExchange;
import com.blockout.collector.acquisition.application.CollectionBackend.ReserveExchange;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.QualifySource;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.ExchangePurposeEnum;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;
import org.springframework.scheduling.TaskScheduler;

/** The same eligible roles and HTTP bytes for both transfer counts and paired acceptance. */
public final class FfvbWaveFixture {
  private final Clock clock = Clock.systemUTC();
  final Map<String, byte[]> responses = new HashMap<>();

  /** Keep exactly the same 32 national, 32 regional and 36 departmental pools in every run. */
  LinkedHashMap<URI, List<Grant>> prepareWave(int width, boolean missingClubs, boolean active) {
    LinkedHashMap<URI, List<Grant>> wave = new LinkedHashMap<>();
    UUID cycle = UUID.randomUUID();
    Instant due = clock.instant();
    for (int first = 0; first < 100; first += width) {
      String organizer = first < 32 ? "NAT" : first < 64 ? "REG" : "DEP";
      String division = "D" + first;
      URI url =
          FfvbPage.complete(
              URI.create(
                  "https://www.ffvbbeach.org"
                      + FfvbPage.CALENDAR
                      + "?saison=2026/2027&codent="
                      + organizer
                      + "&division="
                      + division));
      StringBuilder html = new StringBuilder(FfvbCalendarFixture.form(organizer, division));
      List<String> matches = new ArrayList<>();
      List<Grant> grants = new ArrayList<>();
      long ordinal = wave.size() + 1L;
      for (int i = first; i < first + width; i++) {
        UUID pool = new UUID(1, i);
        // A shared reference is authorized separately. Each grant still names its own pool link.
        URI individual =
            width == 1
                ? url
                : URI.create(
                    url.toString()
                        .replace("division=" + division, "poule=P" + i + "&coddiv=" + division));
        Target calendar =
            Target.builder()
                .scopeId(pool)
                .poolId(pool)
                .url(individual)
                .sourceBindingId(UUID.nameUUIDFromBytes(organizer.getBytes(FfvbPage.CHARSET)))
                .kind(CollectionTargetKindEnum.CALENDAR)
                .provider(CollectionProviderEnum.FFVB)
                .organizerReference(organizer)
                .seasonLabel("2026/2027")
                .poolReference("P" + i)
                .competitionReference(division)
                .dueAt(due)
                .intervalMinutes(active ? 4 : 60)
                .active(active)
                .build();
        Target table =
            calendar.toBuilder()
                .kind(CollectionTargetKindEnum.STANDINGS)
                .intervalMinutes(60)
                .active(false)
                .build();
        grants.add(new Grant(cycle, 1, ordinal, calendar, false));
        grants.add(new Grant(cycle, 1, ordinal, table, false));
        matches.add("M" + i);
        html.append(FfvbCalendarFixture.group(calendar.poolReference(), matches.getLast()));
      }
      String body = html.toString();
      if (missingClubs) {
        body = body.replaceAll("<input type=hidden name=id_club value=[0-9]+>", "");
        responses.put(
            "POST " + division,
            FfvbCalendarFixture.export(organizer, matches.toArray(String[]::new)));
      }
      responses.put("GET " + division, body.getBytes(FfvbPage.CHARSET));
      wave.put(url, List.copyOf(grants));
    }
    return wave;
  }

  /**
   * Only rewrite the origin for the HTTP exchange. Keep the synthetic official scope for parsing.
   */
  static ProviderHttpClient localRoute(ProviderHttpClient client, URI origin) {
    ProviderHttpClient route = mock(ProviderHttpClient.class);
    when(route.page(any()))
        .thenAnswer(
            call -> {
              URI url = call.getArgument(0);
              ProviderResponse response =
                  client.page(origin.resolve(url.getRawPath() + "?" + url.getRawQuery()));
              return new ProviderResponse(response.body(), url, response.receivedAt());
            });
    when(route.postExport(any(), anyList(), any()))
        .thenAnswer(
            call -> {
              URI url = call.getArgument(0);
              ProviderResponse response =
                  client.postExport(
                      origin.resolve(url.getRawPath()), call.getArgument(1), call.getArgument(2));
              return new ProviderResponse(response.body(), url, response.receivedAt());
            });
    return route;
  }

  static ProviderHttpClient client(
      URI origin,
      SimpleMeterRegistry meters,
      FfvbRequestBudget budget,
      CollectorLifecycle lifecycle) {
    List<String> origins = List.of(origin.toString());
    AcquisitionProperties properties =
        new AcquisitionProperties(
            origins,
            origins,
            origins,
            Duration.ofSeconds(15),
            32_768,
            0,
            null,
            1,
            null,
            Duration.ofSeconds(5),
            null,
            null,
            List.of(),
            null,
            null,
            null);
    return acquisitionConfiguration(meters).ffvbProviderClient(properties, lifecycle, budget);
  }

  static String division(HttpExchange exchange) throws IOException {
    boolean export = exchange.getRequestMethod().equals("POST");
    URI selection =
        export
            ? URI.create(
                "?" + new String(exchange.getRequestBody().readAllBytes(), FfvbPage.CHARSET))
            : exchange.getRequestURI();
    return FfvbPage.fields(selection).get(export ? "cal_coddiv" : "division");
  }

  /** Wait out the preceding local scenario without changing persisted access. */
  public static CollectionBackend.Access awaitAccess(
      CollectionBackend backend, CollectorLifecycle lifecycle) {
    return await()
        .atMost(Duration.ofSeconds(20))
        .until(
            () -> backend.access(lifecycle.getIncarnationId(), CollectionProviderEnum.FFVB),
            access -> access.nextStart() == null || !access.nextStart().isAfter(Instant.now()));
  }

  /** A fresh budget for every attempt leaves the durable restriction as the only authority. */
  public static void directory(
      CollectionBackend backend,
      CollectorLifecycle lifecycle,
      SimpleMeterRegistry meters,
      URI origin)
      throws Exception {
    FfvbRequestBudget budget = new FfvbRequestBudget(Clock.systemUTC(), meters);
    ReserveExchange request =
        new ReserveExchange(
            lifecycle.getIncarnationId(),
            CollectionProviderEnum.FFVB,
            ExchangePurposeEnum.DIRECTORY,
            null,
            null,
            null,
            null,
            null,
            null);
    try (ProviderHttpClient transport = client(origin, meters, budget, lifecycle)) {
      budget
          .reserve(
              backend,
              backend.access(request.incarnationId(), request.provider()),
              request,
              null,
              new UUID(0, 17))
          .run(turn -> transport.currentEntryPage(origin.resolve("/entry")));
    }
  }

  /** Drive the ordinary single wake and real grants, stopping at first coverage of every role. */
  public void scan(
      String profile,
      CollectorLifecycle lifecycle,
      CollectionBackend backend,
      CollectPassage passages,
      SimpleMeterRegistry meters,
      BiConsumer<Target, URI> seed,
      Consumer<Instant> checkVisibility)
      throws Exception {
    int width = profile.startsWith("25-") ? 4 : 1;
    boolean csv = profile.endsWith("-csv");
    prepareWave(width, csv, false)
        .forEach(
            (url, grants) ->
                grants.stream()
                    .map(Grant::target)
                    .filter(t -> t.kind() == CollectionTargetKindEnum.CALENDAR)
                    .forEach(t -> seed.accept(t, url)));
    ConcurrentLinkedQueue<String> requests = new ConcurrentLinkedQueue<>();
    InetAddress loopback = InetAddress.getLoopbackAddress();
    HttpServer peer = HttpServer.create(new InetSocketAddress(loopback, 0), 0);
    URI origin =
        new URI(
            "http", null, loopback.getHostAddress(), peer.getAddress().getPort(), null, null, null);
    peer.createContext(
        "/",
        exchange -> {
          try (exchange) {
            String key = exchange.getRequestMethod() + " " + division(exchange);
            requests.add(key);
            byte[] body = responses.get(key);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
          }
        });
    FfvbRequestBudget budget = new FfvbRequestBudget(clock, meters);
    peer.start();
    try (ProviderHttpClient transport = client(origin, meters, budget, lifecycle)) {
      FfvbSourceDiscovery source =
          spy(new FfvbSourceDiscovery(localRoute(transport, origin), lifecycle, clock, meters));
      doReturn(List.of()).when(source).directories(any(), any());
      DiscoverSeasonSources discovery = mock(DiscoverSeasonSources.class);
      CollectionBackend isolated = firstScan(backend);
      FfvbCollector collector =
          new FfvbCollector(
              lifecycle,
              isolated,
              source,
              discovery,
              new QualifySource(discovery, lifecycle, clock),
              passages,
              mock(FfvbClubSheets.class),
              budget,
              meters,
              mock(TaskScheduler.class),
              Runnable::run,
              clock);
      long before =
          backend.access(lifecycle.getIncarnationId(), CollectionProviderEnum.FFVB).starts();
      Instant available = clock.instant();
      Instant wake = available;
      while (requests.size() < responses.size()) {
        // The real scheduler supplies the wall-clock deadline, including previous reservations.
        Thread.sleep(Duration.between(clock.instant(), wake));
        wake = collector.step();
        assertThat(wake).isBefore(clock.instant().plusSeconds(30));
        checkVisibility.accept(available);
      }
      ArgumentCaptor<ReportExchange> reports = ArgumentCaptor.captor();
      verify(isolated, times(requests.size())).report(reports.capture());
      Instant previous = null;
      for (ReportExchange report : reports.getAllValues()) {
        assertThat(report.startedAt()).isNotNull();
        if (previous != null) {
          assertThat(report.startedAt()).isAfterOrEqualTo(previous.plusSeconds(14));
        }
        previous = report.startedAt();
      }
      assertThat(requests).containsExactlyInAnyOrderElementsOf(responses.keySet());
      assertThat(
              meters.get("collection.provider.exchange").tag("provider", "ffvb").counters().stream()
                  .mapToDouble(Counter::count)
                  .sum())
          .isEqualTo(requests.size());
      assertThat(backend.access(lifecycle.getIncarnationId(), CollectionProviderEnum.FFVB).starts())
          .isEqualTo(before + requests.size());
    } finally {
      peer.stop(0);
    }
  }

  /** Isolate A62 from discovery and recurring confirmations. Never substitute grants or starts. */
  private static CollectionBackend firstScan(CollectionBackend backend) {
    Answer<Facts> read = delegatesTo(backend);
    CollectionBackend isolated = mock(CollectionBackend.class, delegatesTo(backend));
    doAnswer(
            call -> {
              Facts page = read.answer(call);
              return new Facts(
                  page.items().stream()
                      .filter(
                          fact ->
                              fact.target().kind() != CollectionTargetKindEnum.DISCOVERY
                                  && fact.lastVerifiedStart() == null)
                      .toList(),
                  page.nextAfterId());
            })
        .when(isolated)
        .facts(any(), any(), anyLong(), any(), any(), any(), any(), nullable(UUID.class));
    return isolated;
  }
}
