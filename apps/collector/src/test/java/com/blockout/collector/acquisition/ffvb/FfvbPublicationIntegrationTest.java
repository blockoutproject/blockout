package com.blockout.collector.acquisition.ffvb;

import static com.blockout.collector.config.AcquisitionFixture.acquisitionConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.acquisition.application.ProviderObservation;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
import com.blockout.collector.acquisition.application.SportingObservation.Match;
import com.blockout.collector.acquisition.application.SportingObservation.Standings;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.ResultStateEnum;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.apache.hc.client5.http.HttpResponseException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Local HTTP and parsing with immediate synthetic grants. Stops before backend acceptance. */
@DisplayName("FFVB simultaneous results on shared and individual pages")
class FfvbPublicationIntegrationTest {
  private final Clock clock = Clock.systemUTC();
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final FfvbRequestBudget budget = FfvbBudgetFixture.budget(clock, meters);
  private final Map<String, byte[]> responses = new HashMap<>();
  private final ConcurrentLinkedQueue<String> requests = new ConcurrentLinkedQueue<>();
  private final AtomicReference<String> heldDivision = new AtomicReference<>();
  private final CountDownLatch firstStart = new CountDownLatch(1);
  private final CountDownLatch release = new CountDownLatch(1);

  private record Read(UUID pool, long ordinal, String level, boolean held) {}

  private Read source(Target target, long ordinal) {
    return new Read(
        target.poolId(),
        ordinal,
        target.organizerReference(),
        target.competitionReference().equals(heldDivision.get()));
  }

  @Test
  @DisplayName("A long 429 stops later grants without recording unsent observations")
  void refusesPendingPagesLocally() throws Exception {
    // Given
    InetAddress loopback = InetAddress.getLoopbackAddress();
    HttpServer peer = HttpServer.create(new InetSocketAddress(loopback, 0), 0);
    URI origin =
        new URI(
            "http", null, loopback.getHostAddress(), peer.getAddress().getPort(), null, null, null);
    peer.createContext(
        "/",
        exchange -> {
          try (exchange) {
            requests.add(exchange.getRequestMethod());
            exchange.getResponseHeaders().add("Retry-After", "120");
            exchange.sendResponseHeaders(429, -1);
          }
        });
    PassageObservations observations = mock(PassageObservations.class);
    peer.start();
    try (ProviderHttpClient transport = client(origin)) {
      FfvbPassage passage =
          new FfvbPassage(localRoute(transport, origin), clock, meters, new HashMap<>());
      Map.Entry<URI, List<Grant>> first = prepareWave(4, false, false).firstEntry();

      // When
      assertThatThrownBy(() -> transport.currentEntryPage(origin.resolve("/entry")))
          .hasRootCauseInstanceOf(HttpResponseException.class);
      List<List<UUID>> confirmations = new ArrayList<>();
      assertThatThrownBy(
              () ->
                  passage.begin(
                      first.getKey(),
                      first.getValue(),
                      Set.of(),
                      ignored -> observations,
                      confirmations::add))
          .isInstanceOf(PermitUnavailable.class);
      assertThat(confirmations).isEmpty();
    } finally {
      peer.stop(0);
    }

    // Then
    assertThat(requests).containsExactly("GET");
    assertThat(meters.get("collection.ffvb.throttled").counter().count()).isOne();
    assertThat(
            meters
                .get("collection.provider.fetch.duration")
                .tags("provider", "ffvb", "outcome", "permit_refused")
                .timer()
                .count())
        .isOne();
    verifyNoInteractions(observations);
  }

  @ParameterizedTest(name = "{0} pages, missing clubs {1}, active need {2}, {3} requests")
  @CsvSource({"25,false,false,25", "25,true,true,50", "100,false,true,100", "100,true,false,200"})
  @DisplayName("One slow transfer holds the next start without losing scores or set points")
  void collectsOneHundredResults(int pages, boolean missingClubs, boolean active, int exchanges)
      throws Exception {
    // Given
    InetAddress loopback = InetAddress.getLoopbackAddress();
    HttpServer peer = HttpServer.create(new InetSocketAddress(loopback, 0), 0);
    URI origin =
        new URI(
            "http", null, loopback.getHostAddress(), peer.getAddress().getPort(), null, null, null);
    Map<Read, Instant> scores = new ConcurrentHashMap<>();
    Map<Read, Instant> tables = new ConcurrentHashMap<>();
    CountDownLatch progress = new CountDownLatch(100 / pages);
    PassageObservations observations = mock(PassageObservations.class);
    when(observations.submitCalendar(any(), anyLong(), any(), any(), any(), isNull(), isNull()))
        .thenAnswer(
            call -> {
              Target target = call.getArgument(0);
              Calendar calendar = call.getArgument(2);
              assertThat(calendar.acquisitionSuccessful()).isTrue();
              assertThat(calendar.matches()).hasSize(1);
              Match match = calendar.matches().getFirst();
              assertThat(match.nativeMatchReference())
                  .isEqualTo("M" + target.poolId().getLeastSignificantBits());
              assertThat(match.facts().result().get().state()).isEqualTo(ResultStateEnum.FINAL);
              assertThat(match.facts().result().get().homeSets()).isEqualTo(3);
              assertThat(match.facts().result().get().awaySets()).isZero();
              assertThat(match.facts().sets().get()).hasSize(3);
              Read source = source(target, call.getArgument(1));
              assertThat(scores.put(source, call.getArgument(3))).isNull();
              progress.countDown();
              return null;
            });
    doAnswer(
            call -> {
              Target target = call.getArgument(0);
              Function<Target, ProviderObservation<Standings>> read = call.getArgument(2);
              ProviderObservation<Standings> table = read.apply(target);
              assertThat(table.observation().rows())
                  .extracting(row -> row.sourceName())
                  .containsExactly("Home", "Away");
              Read source = source(target, call.getArgument(1));
              assertThat(tables.put(source, table.observedAt())).isNull();
              return null;
            })
        .when(observations)
        .collectStandings(any(), anyLong(), any(), isNull());

    Instant available;
    List<List<UUID>> confirmations = new ArrayList<>();
    try (ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
        ProviderHttpClient client = client(origin)) {
      FfvbPassage passage =
          new FfvbPassage(localRoute(client, origin), clock, meters, new HashMap<>());
      Map<URI, List<Grant>> wave = prepareWave(100 / pages, missingClubs, active);
      peer.createContext("/", this::respond);
      peer.setExecutor(workers);
      peer.start();

      // When
      available = clock.instant();
      Future<?> collection =
          workers.submit(
              () ->
                  wave.forEach(
                      (url, grants) -> {
                        Runnable export =
                            passage.begin(
                                url, grants, Set.of(), ignored -> observations, confirmations::add);
                        if (export != null) {
                          export.run();
                        }
                      }));
      try {
        assertThat(firstStart.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(progress.await(300, TimeUnit.MILLISECONDS)).isFalse();
        assertThat(requests).hasSize(1);
        assertThat(collection.isDone()).isFalse();
      } finally {
        release.countDown();
      }
      collection.get(20, TimeUnit.SECONDS);
    } finally {
      peer.stop(0);
    }

    // Then
    assertThat(confirmations).hasSize(pages).allMatch(List::isEmpty);
    assertThat(scores).hasSize(100);
    assertThat(scores.keySet()).filteredOn(Read::held).hasSize(100 / pages);
    assertThat(tables.keySet()).containsExactlyInAnyOrderElementsOf(scores.keySet());
    assertThat(scores.keySet().stream().map(Read::pool).distinct().count()).isEqualTo(100);
    assertThat(scores.keySet().stream().map(Read::ordinal).distinct().count()).isEqualTo(pages);
    assertThat(requests).hasSize(exchanges).containsExactlyInAnyOrderElementsOf(responses.keySet());
    assertThat(
            meters.get("collection.provider.exchange").tag("provider", "ffvb").counters().stream()
                .mapToDouble(Counter::count)
                .sum())
        .isEqualTo(exchanges);
    assertThat(
            meters
                .get("collection.ffvb.publication")
                .tag("grouped", Boolean.toString(pages == 25))
                .counter()
                .count())
        .isEqualTo(pages);
    assertThat(
            meters.find("collection.ffvb.export").tag("outcome", "success").counters().stream()
                .mapToDouble(Counter::count)
                .sum())
        .isEqualTo(exchanges - pages);
    reportDelays(exchanges, "scores", available, scores);
    reportDelays(exchanges, "standings", available, tables);
  }

  @Test
  @DisplayName("A missing shared export form prevents calendar proof without losing the table")
  void withholdsUnverifiableCalendars() {
    // Given
    Map.Entry<URI, List<Grant>> first = prepareWave(4, true, true).firstEntry();
    Target target = first.getValue().getFirst().target();
    String group =
        FfvbCalendarFixture.group(target.poolReference(), "M0")
            .replaceAll("<input type=hidden name=id_club value=[0-9]+>", "");
    URI shared = first.getKey();

    // When
    FfvbComparison unavailable =
        new FfvbCalendar(FfvbPage.parse(group.getBytes(FfvbPage.CHARSET), shared), shared)
            .comparison(target.url(), target.poolReference());
    FfvbComparison eligible =
        new FfvbCalendar(FfvbPage.parse(responses.get("GET D0"), shared), shared)
            .comparison(target.url(), target.poolReference());

    // Then
    assertThat(unavailable.rows()).isEmpty();
    assertThat(unavailable.table()).isEqualTo(eligible.table()).isNotNull();
    assertThat(eligible.rows()).extracting(FfvbFacts.Row::reference).containsExactly("M0");
    assertThat(requests).isEmpty();
  }

  /** Source availability to complete local response. No backend or device timing is inferred. */
  private static void reportDelays(
      int exchanges, String role, Instant available, Map<Read, Instant> readings) {
    for (String level : List.of("NAT", "REG", "DEP")) {
      long[] delays =
          readings.entrySet().stream()
              .filter(entry -> entry.getKey().level().equals(level))
              .mapToLong(entry -> Duration.between(available, entry.getValue()).toMillis())
              .sorted()
              .toArray();
      assertThat(delays).hasSize(level.equals("DEP") ? 36 : 32);
      long held =
          readings.keySet().stream()
              .filter(read -> read.level().equals(level) && read.held())
              .count();
      System.out.printf(
          "FFVB loopback requests=%d %s %s n=%d includingHeld=%d p50=%dms p95=%dms%n",
          exchanges,
          role,
          level,
          delays.length,
          held,
          delays[(delays.length - 1) / 2],
          delays[(int) Math.ceil(delays.length * 0.95) - 1]);
    }
  }

  /** Keep exactly the same 32 national, 32 regional and 36 departmental pools in every run. */
  private LinkedHashMap<URI, List<Grant>> prepareWave(
      int width, boolean missingClubs, boolean active) {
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

  private void respond(HttpExchange exchange) throws IOException {
    try (exchange) {
      boolean export = exchange.getRequestMethod().equals("POST");
      URI selection =
          export
              ? URI.create(
                  "?" + new String(exchange.getRequestBody().readAllBytes(), FfvbPage.CHARSET))
              : exchange.getRequestURI();
      String division = FfvbPage.fields(selection).get(export ? "cal_coddiv" : "division");
      String request = exchange.getRequestMethod() + " " + division;
      requests.add(request);
      if (heldDivision.compareAndSet(null, division)) {
        firstStart.countDown();
        release.await();
      }
      byte[] body = responses.get(request);
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
  }

  /**
   * Only rewrite the origin for the HTTP exchange. Keep the synthetic official scope for parsing.
   */
  private ProviderHttpClient localRoute(ProviderHttpClient client, URI origin) {
    ProviderHttpClient route = mock(ProviderHttpClient.class);
    when(route.page(any()))
        .thenAnswer(
            call -> {
              URI url = call.getArgument(0);
              return new ProviderResponse(
                  client.page(origin.resolve(url.getRawPath() + "?" + url.getRawQuery())).body(),
                  url);
            });
    when(route.postExport(any(), anyList(), any()))
        .thenAnswer(
            call -> {
              URI url = call.getArgument(0);
              ProviderResponse response =
                  client.postExport(
                      origin.resolve(url.getRawPath()), call.getArgument(1), call.getArgument(2));
              return new ProviderResponse(response.body(), url);
            });
    return route;
  }

  private ProviderHttpClient client(URI origin) {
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
    return acquisitionConfiguration(meters)
        .ffvbProviderClient(properties, mock(CollectorLifecycle.class), budget);
  }
}
