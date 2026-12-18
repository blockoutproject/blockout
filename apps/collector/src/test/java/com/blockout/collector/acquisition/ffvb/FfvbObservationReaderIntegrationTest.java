package com.blockout.collector.acquisition.ffvb;

import static com.blockout.collector.config.AcquisitionFixture.acquisitionConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.AcquisitionFailure;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.FfvbAcquisition;
import com.blockout.collector.acquisition.application.FfvbAcquisitionException;
import com.blockout.collector.acquisition.application.FfvbPassageActivity;
import com.blockout.collector.acquisition.application.ProviderObservation;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** Actual bounded HTTP reads and parsers against an isolated synthetic FFVB peer. */
@DisplayName("Passage-owned FFVB shared resources")
class FfvbObservationReaderIntegrationTest {
  private static final Instant HTML_TIME = Instant.parse("2026-10-19T12:00:00Z");
  private static final Instant EXPORT_TIME = HTML_TIME.plusSeconds(1);
  private final Clock clock = mock(Clock.class);
  private final AtomicInteger htmlReads = new AtomicInteger();
  private final AtomicInteger exportReads = new AtomicInteger();
  private final AtomicReference<String> submittedExport = new AtomicReference<>();
  private HttpServer server;
  private ProviderHttpClient http;
  private FfvbObservationReader reader;
  private URI url;
  private String html;
  private String csv;
  private int exportStatus = 200;

  /** Serves bounded synthetic documents through the production provider transport. */
  @BeforeEach
  void startPeer() throws IOException {
    html =
        new ClassPathResource("acquisition/ffvb/calendar.html")
            .getContentAsString(StandardCharsets.UTF_8);
    csv =
        new ClassPathResource("acquisition/ffvb/calendar.csv")
            .getContentAsString(StandardCharsets.UTF_8);
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/vbspo_calendrier.php",
        exchange -> {
          htmlReads.incrementAndGet();
          byte[] body = html.getBytes(FfvbPage.CHARSET);
          exchange.sendResponseHeaders(200, body.length);
          try (exchange) {
            exchange.getResponseBody().write(body);
          }
        });
    server.createContext(
        "/vbspo_calendrier_export.php",
        exchange -> {
          exportReads.incrementAndGet();
          submittedExport.set(
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          byte[] body = csv.getBytes(FfvbPage.CHARSET);
          exchange.sendResponseHeaders(exportStatus, body.length);
          try (exchange) {
            exchange.getResponseBody().write(body);
          }
        });
    server.start();
    URI origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    url = origin.resolve("/vbspo_calendrier.php?calend=COMPLET");
    AcquisitionProperties properties =
        new AcquisitionProperties(
            List.of(origin.toString()),
            List.of(origin.toString()),
            List.of(origin.toString()),
            Duration.ofSeconds(3),
            16384,
            1,
            1,
            20,
            Duration.ofMinutes(1),
            Duration.ofMinutes(1),
            Duration.ZERO,
            null,
            null,
            null,
            List.of(),
            null,
            null);
    http =
        acquisitionConfiguration(new SimpleMeterRegistry())
            .ffvbProviderClient(
                properties, new FfvbPassageActivity(), mock(CollectorLifecycle.class));
    reader =
        new FfvbObservationReader(http, new FfvbCalendarParser(), new FfvbStandingsParser(), clock);
  }

  /** Releases the HTTP pool and stops the local server even if pool cleanup fails. */
  @AfterEach
  void stopPeer() throws IOException {
    try {
      if (http != null) {
        http.close();
      }
    } finally {
      if (server != null) {
        server.stop(0);
      }
    }
  }

  @Test
  @DisplayName("Rejects a redirect that removes the full-calendar context")
  void rejectsRedirectedRecentCalendar() {
    // Given
    server.createContext(
        "/redirect.php",
        exchange -> {
          exchange.getResponseHeaders().add("Location", "/vbspo_calendrier.php");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    CollectionBackend.Target target =
        target("TST", null, null).toBuilder()
            .url(url.resolve("/redirect.php?calend=COMPLET"))
            .build();
    when(clock.instant()).thenReturn(HTML_TIME);
    FfvbAcquisition.Resource resource = read(target);

    // When / Then
    assertThatThrownBy(() -> resource.calendar(target))
        .isInstanceOf(FfvbAcquisitionException.class)
        .hasMessage("A complete FFVB calendar is required");
    assertThat(htmlReads).hasValue(1);
    assertThat(exportReads).hasValue(0);
  }

  @Test
  @DisplayName("Resolves a relocated page's relative export against the actual response URL")
  void resolvesRedirectedExport() {
    // Given
    AtomicInteger relocatedExports = new AtomicInteger();
    server.createContext(
        "/redirect.php",
        exchange -> {
          exchange
              .getResponseHeaders()
              .add("Location", "/relocated/vbspo_calendrier.php?calend=COMPLET");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    server.createContext(
        "/relocated/vbspo_calendrier.php",
        exchange -> {
          byte[] body = html.getBytes(FfvbPage.CHARSET);
          exchange.sendResponseHeaders(200, body.length);
          try (exchange) {
            exchange.getResponseBody().write(body);
          }
        });
    server.createContext(
        "/relocated/vbspo_calendrier_export.php",
        exchange -> {
          relocatedExports.incrementAndGet();
          exchange.getRequestBody().readAllBytes();
          byte[] body = csv.getBytes(FfvbPage.CHARSET);
          exchange.sendResponseHeaders(200, body.length);
          try (exchange) {
            exchange.getResponseBody().write(body);
          }
        });
    CollectionBackend.Target target =
        target("TST", null, null).toBuilder()
            .url(url.resolve("/redirect.php?calend=COMPLET"))
            .build();
    when(clock.instant()).thenReturn(HTML_TIME, EXPORT_TIME);

    // When
    ProviderObservation<SportingObservation.Calendar> result = read(target).calendar(target);

    // Then
    assertThat(result.observation().matches()).hasSize(1);
    assertThat(result.observedAt()).isEqualTo(EXPORT_TIME);
    assertThat(relocatedExports).hasValue(1);
    assertThat(exportReads).hasValue(0);
  }

  @Test
  @DisplayName("Reuses one HTML and export for different groups with original read times")
  void sharesGroupedResource() {
    // Given
    html = groupedHtml().replace("</form>", "<input name=type value=OTHER disabled></form>");
    CollectionBackend.Target first = target("A", "02", "A");
    CollectionBackend.Target second = target("B", "02", "B");
    CollectionBackend.Target invalid = first.toBuilder().organizerReference("OTHER").build();
    when(clock.instant()).thenReturn(HTML_TIME, EXPORT_TIME);

    // When
    FfvbAcquisition.Resource resource = reader.read(first.url());
    resource.prepareExport(List.of(invalid, first, second));
    ProviderObservation<SportingObservation.Calendar> firstCalendar = resource.calendar(first);
    ProviderObservation<SportingObservation.Calendar> secondCalendar = resource.calendar(second);
    ProviderObservation<SportingObservation.Standings> firstStandings = resource.standings(first);
    ProviderObservation<SportingObservation.Standings> secondStandings = resource.standings(second);

    // Then
    assertThatThrownBy(() -> resource.calendar(invalid))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThat(htmlReads).hasValue(1);
    assertThat(exportReads).hasValue(1);
    assertThat(submittedExport)
        .hasValue(
            "cal_saison=2026%2F2027&cal_codent=ABCCS&cal_codpoule=&cal_coddiv=TEST"
                + "&cal_codtour=02&typ_edition=E&type=RES&rech_equipe=");
    assertThat(firstCalendar.observation().matches())
        .singleElement()
        .satisfies(match -> assertThat(match.nativeMatchReference()).isEqualTo("TST001"));
    assertThat(secondCalendar.observation().contextSlots())
        .singleElement()
        .satisfies(slot -> assertThat(slot.sourceReference()).isEqualTo("TST002"));
    assertThat(firstCalendar.observedAt()).isEqualTo(EXPORT_TIME);
    assertThat(secondCalendar.observedAt()).isEqualTo(EXPORT_TIME);
    assertThat(firstStandings.observation().rows())
        .extracting(SportingObservation.Standing::sourceName)
        .containsExactly("Group A team");
    assertThat(secondStandings.observation().rows())
        .extracting(SportingObservation.Standing::sourceName)
        .containsExactly("Group B team");
    assertThat(firstStandings.observedAt()).isEqualTo(HTML_TIME);
    assertThat(secondStandings.observedAt()).isEqualTo(HTML_TIME);
  }

  @Test
  @DisplayName("Reuses the interpreted discovery page after the source DOM is released")
  void defersOnlyTheExport() {
    CollectionBackend.Target target = target("TST", null, null);
    URI publication = target.url();
    Document page = FfvbPage.document(html.getBytes(FfvbPage.CHARSET), publication);
    when(clock.instant()).thenReturn(EXPORT_TIME);
    FfvbAcquisition.Resource resource = reader.fromPage(page, publication, HTML_TIME);

    page.select("form").attr("action", "unavailable");
    page.select("tr").remove();
    assertThat(exportReads).hasValue(0);
    resource.prepareExport(List.of(target));

    assertThat(resource.calendar(target).observedAt()).isEqualTo(EXPORT_TIME);
    ProviderObservation<SportingObservation.Standings> table = resource.standings(target);
    assertThat(table.observedAt()).isEqualTo(HTML_TIME);
    assertThat(table.observation().rows()).hasSize(2);
    assertThat(htmlReads).hasValue(0);
    assertThat(exportReads).hasValue(1);
  }

  @Test
  @DisplayName("Refuses an ambiguous submitted export field before posting")
  void refusesDuplicateExportField() {
    // Given
    html = html.replace("</form>", "<input name=cal_codent value=OTHER></form>");
    CollectionBackend.Target target = target("TST", null, null);
    when(clock.instant()).thenReturn(HTML_TIME);
    FfvbAcquisition.Resource resource = read(target);

    // When / Then
    assertThatThrownBy(() -> resource.calendar(target)).isInstanceOf(IllegalStateException.class);
    assertThat(exportReads).hasValue(0);
  }

  @Test
  @DisplayName("Retains export-wide failures without assigning malformed rows to sibling groups")
  void isolatesSharedAndScopedCsvFailures() {
    // Given
    html = groupedHtml();
    String secondRow =
        csv.lines().filter(line -> line.contains(";TST002;")).findFirst().orElseThrow();
    csv = csv.replace(secondRow, "ABCCS;02;TST002;malformed\nABCCS;02;UNATTRIBUTED;malformed");
    CollectionBackend.Target first = target("A", "02", "A");
    CollectionBackend.Target second = target("B", "02", "B");
    when(clock.instant()).thenReturn(HTML_TIME, EXPORT_TIME);
    FfvbAcquisition.Resource resource = reader.read(first.url());
    URI invalid = URI.create("urn:blockout:acquisition:invalid-row");

    // When
    resource.prepareExport(List.of(first, second));
    SportingObservation.Calendar secondCalendar = resource.calendar(second).observation();
    SportingObservation.Calendar firstCalendar = resource.calendar(first).observation();

    // Then
    assertThat(secondCalendar.complete()).isFalse();
    assertThat(secondCalendar.failures())
        .containsExactly(
            new SportingObservation.Failure("UNATTRIBUTED", invalid),
            new SportingObservation.Failure("TST002", invalid));
    assertThat(firstCalendar.complete()).isFalse();
    assertThat(firstCalendar.failures())
        .containsExactly(new SportingObservation.Failure("UNATTRIBUTED", invalid));
    assertThat(firstCalendar.matches())
        .extracting(SportingObservation.Match::nativeMatchReference)
        .containsExactly("TST001");
    assertThat(exportReads).hasValue(1);
  }

  @Test
  @DisplayName("Ambiguous standings leave the qualified calendar export usable")
  void isolatesAmbiguousStandings() {
    // Given
    html = html.replace("</body>", "<table><tr><td>Points</td><td>Jou.</td></tr></table></body>");
    CollectionBackend.Target target = target("TST", null, null);
    when(clock.instant()).thenReturn(HTML_TIME, EXPORT_TIME);

    // When
    FfvbAcquisition.Resource resource = read(target);

    // Then
    assertThat(resource.calendar(target).observation().matches())
        .extracting(SportingObservation.Match::nativeMatchReference)
        .containsExactly("TST001");
    assertThatThrownBy(() -> resource.standings(target))
        .isInstanceOf(FfvbAcquisitionException.class)
        .hasMessage("Ambiguous FFVB standings context");
    assertThat(htmlReads).hasValue(1);
    assertThat(exportReads).hasValue(1);
  }

  @Test
  @DisplayName("Keeps standings usable after one refused export without disclosing its body")
  void preservesStandingsAfterExportFailure() {
    // Given
    exportStatus = 400;
    csv = "PRIVATE_PROVIDER_PAYLOAD";
    CollectionBackend.Target target = target("TST", null, null);
    when(clock.instant()).thenReturn(HTML_TIME);
    FfvbAcquisition.Resource resource = reader.read(target.url());

    // When
    resource.prepareExport(List.of(target));

    // Then
    assertThatThrownBy(() -> resource.calendar(target))
        .isInstanceOf(FfvbAcquisitionException.class)
        .hasMessage("Provider HTTP 400");
    assertThat(resource.standings(target).observation().rows()).hasSize(2);
    assertThat(htmlReads).hasValue(1);
    assertThat(exportReads).hasValue(1);
  }

  @Test
  @DisplayName(
      "Refuses a mixed unsupported calendar before export while keeping official standings")
  void refusesUnsupportedCalendarWithoutReadingExport() throws IOException {
    String custom =
        new ClassPathResource("acquisition/ffvb/unsupported-calendar-section.html")
            .getContentAsString(StandardCharsets.UTF_8);
    html = html.replace("</body>", custom + "</body>");
    exportStatus = 503;
    CollectionBackend.Target target = target("TST", null, null);
    when(clock.instant()).thenReturn(HTML_TIME);

    FfvbAcquisition.Resource resource = read(target);

    assertThatThrownBy(() -> resource.calendar(target))
        .isInstanceOfSatisfying(
            FfvbAcquisitionException.class,
            failure ->
                assertThat(AcquisitionFailure.reasonType(failure))
                    .isEqualTo(
                        URI.create("urn:blockout:acquisition:ffvb-unsupported-calendar-format")));
    assertThat(resource.standings(target).observation().rows()).hasSize(2);
    assertThat(htmlReads).hasValue(1);
    assertThat(exportReads).hasValue(0);
  }

  @Test
  @DisplayName("A later passage reads fresh provider bodies instead of retaining a cache")
  void refreshesNextPassage() {
    // Given
    CollectionBackend.Target target = target("TST", null, null);
    when(clock.instant())
        .thenReturn(HTML_TIME, EXPORT_TIME, HTML_TIME.plusSeconds(60), EXPORT_TIME.plusSeconds(60));
    ProviderObservation<SportingObservation.Calendar> first = read(target).calendar(target);
    csv = csv.replace("Équipe A; espoirs", "Updated team");

    // When
    ProviderObservation<SportingObservation.Calendar> next = read(target).calendar(target);

    // Then
    assertThat(first.observation().matches().getFirst().home().sourceName())
        .isEqualTo("Équipe A; espoirs");
    assertThat(next.observation().matches().getFirst().home().sourceName())
        .isEqualTo("Updated team");
    assertThat(next.observedAt()).isEqualTo(EXPORT_TIME.plusSeconds(60));
    assertThat(htmlReads).hasValue(2);
    assertThat(exportReads).hasValue(2);
  }

  private String groupedHtml() {
    return html.substring(0, html.indexOf("<table>"))
            .replace("name=\"cal_codpoule\" value=\"TST\"", "name=\"cal_codpoule\" value=\"\"")
            .replace("name=\"cal_coddiv\" value=\"\"", "name=\"cal_coddiv\" value=\"TEST\"")
            .replace("name=\"cal_codtour\" value=\"\"", "name=\"cal_codtour\" value=\"02\"")
        + """
          <table><tr><td><input name=poule value=A></td></tr></table>
          <table>
            <tr><td></td><td></td><td>Points</td><td>Jou.</td></tr>
            <tr><td>1.</td><td>Group A team</td><td>9</td><td>3</td></tr>
          </table>
          <table><tr><td>Tour 02</td></tr><tr><td>TST001</td><td></td><td></td><td>A</td><td></td><td>B</td></tr></table>
          <table><tr><td><input name=poule value=B></td></tr></table>
          <table>
            <tr><td></td><td></td><td>Points</td><td>Jou.</td></tr>
            <tr><td>1.</td><td>Group B team</td><td>6</td><td>2</td></tr>
          </table>
          <table><tr><td>Tour 02</td></tr><tr><td>TST002</td><td></td><td></td><td>A</td><td></td><td>xxxxx</td></tr></table>
          </body></html>
          """;
  }

  /**
   * Supplies an admitted native scope served by the same synthetic resource.
   *
   * @param pool native pool reference
   * @param tour optional round
   * @param group optional contextual group
   * @return immutable context without an invented match-code partition
   */
  private CollectionBackend.Target target(String pool, String tour, String group) {
    return CollectionBackend.Target.builder()
        .kind(CollectionTargetKindEnum.CALENDAR)
        .url(url)
        .seasonLabel("2026/2027")
        .organizerReference("ABCCS")
        .competitionReference("TEST")
        .poolReference(pool)
        .tourReference(tour)
        .groupReference(group)
        .build();
  }

  private FfvbAcquisition.Resource read(CollectionBackend.Target target) {
    FfvbAcquisition.Resource resource = reader.read(target.url());
    resource.prepareExport(List.of(target));
    return resource;
  }
}
