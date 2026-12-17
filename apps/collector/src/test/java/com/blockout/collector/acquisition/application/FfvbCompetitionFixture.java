package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.CollectionCycleFixture.poll;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.blockout.collector.acquisition.ffvb.FfvbCalendarParser;
import com.blockout.collector.acquisition.ffvb.FfvbDiscovery;
import com.blockout.collector.acquisition.ffvb.FfvbObservationReader;
import com.blockout.collector.acquisition.ffvb.FfvbStandingsParser;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.acquisition.lnv.LnvDiscovery;
import com.blockout.collector.config.AcquisitionConfiguration;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.config.AcquisitionScheduleProperties;
import com.blockout.collector.ingestion.IngestionTestClient;
import com.sun.net.httpserver.HttpExchange;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.TaskScheduler;

/**
 * Real FFVB collection and generated ingestion clients for the scheduled publication checks. The
 * test supplies the timer, worker capacity, provider clocks and loopback limits.
 */
final class FfvbCompetitionFixture implements AutoCloseable {
  static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000197");
  static final UUID SOURCE = UUID.fromString("00000000-0000-4000-8000-000000000196");
  static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("HH:mm");

  private final CollectionBackend backend;
  private final SportingBackend sporting;
  final ProviderHttpClient http;
  private final FfvbPassageActivity activity = new FfvbPassageActivity();
  private final SimpleMeterRegistry meters;
  final CollectorLifecycle lifecycle;

  FfvbCompetitionFixture(
      IngestionTestClient transport, AcquisitionProperties limits, SimpleMeterRegistry meters) {
    backend = transport.collectionBackend();
    sporting = transport.sportingBackend();
    lifecycle = new CollectorLifecycle(backend);
    http = new AcquisitionConfiguration(meters).ffvbProviderClient(limits, activity, lifecycle);
    this.meters = meters;
  }

  @Override
  public void close() throws IOException {
    http.close();
  }

  /** Captures the production callback without running it. Only unrelated families are stubbed. */
  Runnable competitionTick(
      TaskScheduler timer,
      TaskExecutor passages,
      ProviderPages discoveryPages,
      Clock discoveryClock,
      Clock providerClock) {
    DiscoverSeasonSources discovery =
        new DiscoverSeasonSources(
            discoveryPages,
            http,
            new FfvbDiscovery(),
            new LnvDiscovery(),
            backend,
            lifecycle,
            discoveryClock);
    FfvbObservationReader reader =
        new FfvbObservationReader(
            http, new FfvbCalendarParser(), new FfvbStandingsParser(), providerClock);
    CollectPassage collect =
        new CollectPassage(
            backend,
            sporting,
            reader,
            mock(LnvAcquisition.class),
            mock(ClubSheets.class),
            mock(ClubGeocoder.class),
            discovery,
            lifecycle,
            Clock.systemUTC(),
            new CollectionStageMapperImpl(),
            meters,
            Tracer.NOOP,
            activity);
    new AcquisitionScheduler(
            timer,
            passages,
            lifecycle,
            discovery,
            collect,
            mock(QualifySource.class),
            new AcquisitionScheduleProperties(Set.of()))
        .start();
    return poll(timer, "0 */5 * * * *");
  }

  /** Seeds a fast window through a completed admission before any scheduled passage starts. */
  UUID seedKickoff(UUID pool, SportingObservation.Match match) {
    long revision =
        lifecycle.work().controls().stream()
            .filter(control -> control.id().equals(CONTROL))
            .findFirst()
            .orElseThrow()
            .revision();
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, revision, null);
    SportingObservation.CalendarOutcome seeded =
        sporting.calendar(
            pool,
            new SportingObservation.Context(
                cycle.getCycle().id(), cycle.nextReadOrdinal(), Instant.now(), null),
            new SportingObservation.Calendar(true, List.of(match), List.of(), List.of()));
    assertThat(seeded.acceptedCount()).isEqualTo(1);
    lifecycle.complete(cycle, Instant.now());
    return seeded.outcomes().getFirst().resourceId();
  }

  /** Avoids an ambiguous Paris time on the autumn clock change. */
  static ZonedDateTime recentReliableKickoff() {
    ZoneId zone = ZoneId.of("Europe/Paris");
    ZonedDateTime start =
        ZonedDateTime.now(zone).minusHours(2).truncatedTo(ChronoUnit.HOURS).plusMinutes(15);
    return zone.getRules().getValidOffsets(start.toLocalDateTime()).size() == 1
        ? start
        : start.toLocalDateTime().plusHours(1).atZone(zone);
  }

  static int seasonStart(ZonedDateTime kickoff) {
    return kickoff.getYear() - (kickoff.getMonthValue() < 7 ? 1 : 0);
  }

  static SportingObservation.Facts kickoffFacts(ZonedDateTime kickoff) {
    return SportingObservation.Facts.builder()
        .localDate(JsonNullable.of(kickoff.toLocalDate()))
        .localTime(JsonNullable.of(kickoff.format(LOCAL_TIME)))
        .timeZone("Europe/Paris")
        .build();
  }

  double physicalExchanges() {
    return meters.find("collection.provider.exchange").tag("provider", "ffvb").counters().stream()
        .mapToDouble(Counter::count)
        .sum();
  }

  static String catalogue(String season, URI link) {
    String round =
        link == null
            ? ""
            : "<a href=\"" + link.toString().replace("&", "&amp;") + "\">Round 02</a>";
    return """
    <div id="menu">Compétitions
      <input name="saison" value="2026/2027">
      <a href="/candidate/vbspo_calendrier.php?saison=2026/2027&amp;codent=ABCCS&amp;poule=BAD">Pool BAD</a>
      %s
    </div>
    """
        .formatted(round)
        .replace("2026/2027", season);
  }

  static void send(HttpExchange exchange, String text) throws IOException {
    byte[] body = text.getBytes(StandardCharsets.ISO_8859_1);
    exchange.sendResponseHeaders(200, body.length);
    exchange.getResponseBody().write(body);
  }

  static String fixture(String filename) throws IOException {
    return new ClassPathResource("acquisition/ffvb/" + filename)
        .getContentAsString(StandardCharsets.UTF_8);
  }
}
