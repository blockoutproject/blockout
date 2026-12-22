package com.blockout.collector.acquisition.ffvb;

import static com.blockout.collector.config.AcquisitionFixture.acquisitionConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.AcquisitionFailure;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.PassageObservations;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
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
            null,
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
  @DisplayName("Four selected division pools share one export and preserve their own tables")
  void readsDivisionOnceForSelectedPools() {
    // Given
    division();
    List<CollectionBackend.Target> selected =
        List.of("A", "B", "C", "D").stream().map(code -> target(code, null, null)).toList();
    when(clock.instant()).thenReturn(HTML_TIME, EXPORT_TIME);

    // When
    FfvbAcquisition.Resource resource = reader.read(url);
    resource.prepareExport(selected);

    // Then
    for (CollectionBackend.Target pool : selected) {
      ProviderObservation<SportingObservation.Calendar> calendar = resource.calendar(pool);
      assertThat(calendar.observedAt()).isEqualTo(EXPORT_TIME);
      assertThat(calendar.observation().complete()).isTrue();
      String reference = "M" + pool.poolReference();
      assertThat(calendar.observation().matches())
          .singleElement()
          .satisfies(
              match -> {
                assertThat(match.nativeMatchReference()).isEqualTo(reference);
                assertThat(match.facts().informationSheet().get())
                    .isEqualTo(
                        new SportingObservation.InformationSheet("2026/2027", "ABCCS", reference));
              });
      assertThat(resource.standings(pool).observation().rows())
          .extracting(SportingObservation.Standing::sourceName)
          .containsExactly("Team " + pool.poolReference());
    }
    assertThat(htmlReads).hasValue(1);
    assertThat(exportReads).hasValue(1);
    assertThat(submittedExport.get()).contains("cal_codpoule=&cal_coddiv=DIVISION&cal_codtour=&");
  }

  @Test
  @DisplayName("Two passages submit only the granted calendars and apply a later score correction")
  void refreshesAdmittedDivisionPools() {
    // Given
    division();
    List<CollectionBackend.Target> selected =
        List.of("A", "B", "C", "D").stream().map(code -> target(code, null, null)).toList();
    when(clock.instant())
        .thenReturn(HTML_TIME, EXPORT_TIME, HTML_TIME.plusSeconds(60), EXPORT_TIME.plusSeconds(60));
    // When
    List<SportingObservation.Calendar> before = collectCalendars(selected, EXPORT_TIME);
    csv = csv.replaceFirst("25-22,25-18,25-16", "25-21,25-18,25-16");
    List<SportingObservation.Calendar> after =
        collectCalendars(selected, EXPORT_TIME.plusSeconds(60));
    // Then
    SportingObservation.Match original = before.getFirst().matches().getFirst();
    SportingObservation.Match corrected = after.getFirst().matches().getFirst();
    assertThat(original.nativeMatchReference()).isEqualTo("MA");
    assertThat(corrected.nativeMatchReference()).isEqualTo(original.nativeMatchReference());
    assertThat(original.facts().sets().get().getFirst().away()).isEqualTo(22);
    assertThat(corrected.facts().sets().get().getFirst().away()).isEqualTo(21);
    assertThat(after.subList(1, 4)).isEqualTo(before.subList(1, 4));
    assertThat(htmlReads).hasValue(2);
    assertThat(exportReads).hasValue(2);
  }

  private List<SportingObservation.Calendar> collectCalendars(
      List<CollectionBackend.Target> selected, Instant observedAt) {
    PassageObservations submissions = mock(PassageObservations.class);
    FfvbPublications publications =
        new FfvbPublications(reader, submissions, () -> {}, () -> 1L, new FfvbPassageActivity());
    selected.forEach(publications::add);
    publications.collect(true, target -> true);
    ArgumentCaptor<CollectionBackend.Target> targets =
        ArgumentCaptor.forClass(CollectionBackend.Target.class);
    ArgumentCaptor<SportingObservation.Calendar> calendars =
        ArgumentCaptor.forClass(SportingObservation.Calendar.class);
    verify(submissions, times(selected.size()))
        .submitCalendar(
            targets.capture(), eq(1L), calendars.capture(), eq(observedAt), eq(false), any());
    verifyNoMoreInteractions(submissions);
    assertThat(targets.getAllValues()).containsExactlyElementsOf(selected);
    return calendars.getAllValues();
  }

  @Test
  @DisplayName("A missing group, an ambiguous match and a truncated export cannot imply absence")
  void isolatesDivisionCoverage() {
    // Given
    division();
    html = html.replace(">MB<", ">MA<");
    omitCsvRow("MB");
    omitCsvRow("MC");
    CollectionBackend.Target first = target("A", null, null);
    CollectionBackend.Target missing = target("MISSING", null, null);
    CollectionBackend.Target partial = target("C", null, null);
    CollectionBackend.Target usable = target("D", null, null);
    when(clock.instant()).thenReturn(HTML_TIME, EXPORT_TIME);

    // When
    FfvbAcquisition.Resource resource = reader.read(url);
    resource.prepareExport(List.of(first, missing, partial, usable));

    // Then
    assertThatThrownBy(() -> resource.calendar(missing))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThatThrownBy(() -> resource.standings(missing))
        .isInstanceOf(FfvbAcquisitionException.class);
    for (CollectionBackend.Target pool : List.of(first, partial)) {
      SportingObservation.Calendar read = resource.calendar(pool).observation();
      assertThat(read.matches()).isEmpty();
      assertThat(read.complete()).isFalse();
      assertThat(resource.standings(pool).observation().rows()).hasSize(1);
    }
    assertThat(resource.calendar(usable).observation().complete()).isTrue();
    assertThat(exportReads).hasValue(1);
  }

  @Test
  @DisplayName("An ambiguous division table leaves the independently identified calendar usable")
  void isolatesDivisionStandingsFailure() {
    // Given
    division();
    html =
        html.replace(
            "<input name=poule value=B>",
            "Points</td><td>Jou.</td></tr></table><table><tr><td><input name=poule value=B>");
    CollectionBackend.Target first = target("A", null, null);
    when(clock.instant()).thenReturn(HTML_TIME, EXPORT_TIME);
    // When
    FfvbAcquisition.Resource resource = read(first);
    // Then
    assertThatThrownBy(() -> resource.standings(first))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThat(resource.calendar(first).observation().matches())
        .extracting(SportingObservation.Match::nativeMatchReference)
        .containsExactly("MA");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "Team A", "MA", "Team B"})
  @DisplayName("A missing separator cannot attribute the following pool to its neighbor")
  void refusesAmbiguousDivisionBoundary(String missingTableCell) {
    // Given
    division();
    Document page = FfvbPage.document(html.getBytes(FfvbPage.CHARSET), url);
    page.select("input[name=poule][value=B]").remove();
    if (!missingTableCell.isEmpty()) {
      page.select("table:has(td:containsOwn(" + missingTableCell + "))").remove();
    }
    html = page.outerHtml();
    CollectionBackend.Target first = target("A", null, null);
    CollectionBackend.Target second = target("B", null, null);
    CollectionBackend.Target third = target("C", null, null);
    when(clock.instant()).thenReturn(HTML_TIME, EXPORT_TIME);
    // When
    FfvbAcquisition.Resource resource = reader.read(url);
    resource.prepareExport(List.of(first, third));
    // Then
    for (CollectionBackend.Target ambiguous : List.of(first, second)) {
      assertThatThrownBy(() -> resource.calendar(ambiguous))
          .isInstanceOf(FfvbAcquisitionException.class);
      assertThatThrownBy(() -> resource.standings(ambiguous))
          .isInstanceOf(FfvbAcquisitionException.class);
    }
    assertThat(resource.calendar(third).observation().matches())
        .extracting(SportingObservation.Match::nativeMatchReference)
        .containsExactly("MC");
    assertThat(exportReads).hasValue(1);
  }

  @Test
  @DisplayName("Consecutive matchdays belong to the same explicitly marked pool")
  void keepsDistinctMatchdays() {
    // Given
    division();
    Document page = FfvbPage.document(html.getBytes(FfvbPage.CHARSET), url);
    page.select("table:has(td:containsOwn(MA))")
        .after(
            """
            <table><tr><td>Journée 02</td></tr>
            <tr><td>MA2</td><td></td><td></td><td>A</td><td></td><td>B</td></tr></table>
            """);
    html = page.outerHtml();
    csv += csv.lines().skip(1).findFirst().orElseThrow().replace(";MA;", ";MA2;") + "\n";
    CollectionBackend.Target first = target("A", null, null);
    when(clock.instant()).thenReturn(HTML_TIME, EXPORT_TIME);

    // When
    SportingObservation.Calendar calendar = read(first).calendar(first).observation();

    // Then
    assertThat(calendar.complete()).isTrue();
    assertThat(calendar.matches())
        .extracting(SportingObservation.Match::nativeMatchReference)
        .containsExactly("MA", "MA2");
  }

  @ParameterizedTest
  @CsvSource({
    "true, lienquestion_pt, 5", "false, lienquestion_pt, 5",
    "true, '', 5", "false, '', 5",
    "true, '', 1", "false, '', 1"
  })
  @DisplayName("A truncated match row cannot grant a reference to its pool or a sibling")
  void blocksTruncatedDivisionRows(boolean collision, String cellClass, int cellCount) {
    // Given
    division();
    Document page = FfvbPage.document(html.getBytes(FfvbPage.CHARSET), url);
    page.select("tr:has(td:containsOwn(MB))")
        .html("<td>" + (collision ? "MA" : "MB") + "</td>" + "<td></td>".repeat(cellCount - 1))
        .select("td:first-child")
        .attr("class", cellClass);
    html = page.outerHtml();
    if (collision) {
      omitCsvRow("MB");
    }
    CollectionBackend.Target first = target("A", null, null);
    CollectionBackend.Target second = target("B", null, null);
    CollectionBackend.Target third = target("C", null, null);
    when(clock.instant()).thenReturn(HTML_TIME, EXPORT_TIME);

    // When
    FfvbAcquisition.Resource resource = reader.read(url);
    resource.prepareExport(List.of(first, second, third));

    // Then
    SportingObservation.Calendar calendar = resource.calendar(first).observation();
    assertThat(calendar.complete()).isEqualTo(!collision);
    assertThat(calendar.matches())
        .extracting(SportingObservation.Match::nativeMatchReference)
        .containsExactlyElementsOf(collision ? List.of() : List.of("MA"));
    SportingObservation.Calendar truncated = resource.calendar(second).observation();
    assertThat(truncated.complete()).isFalse();
    assertThat(truncated.matches()).isEmpty();
    assertThat(resource.calendar(third).observation().complete()).isTrue();
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("An unsupported sibling still contributes references for division attribution")
  void accountsForUnsupportedDivisionPool(boolean collision) throws IOException {
    // Given
    division();
    String unsupported =
        new ClassPathResource("acquisition/ffvb/unsupported-calendar-section.html")
            .getContentAsString(StandardCharsets.UTF_8)
            .replace("TST003", collision ? "MA" : "MB");
    Document page = FfvbPage.document(html.getBytes(FfvbPage.CHARSET), url);
    page.select("table:has(td:containsOwn(MB))").before(unsupported).remove();
    html = page.outerHtml();
    if (collision) {
      omitCsvRow("MB");
    }
    CollectionBackend.Target first = target("A", null, null);
    CollectionBackend.Target second = target("B", null, null);
    when(clock.instant()).thenReturn(HTML_TIME, EXPORT_TIME);

    // When
    FfvbAcquisition.Resource resource = read(first);
    SportingObservation.Calendar calendar = resource.calendar(first).observation();

    // Then
    assertThatThrownBy(() -> resource.calendar(second))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThat(calendar.complete()).isEqualTo(!collision);
    assertThat(calendar.matches())
        .extracting(SportingObservation.Match::nativeMatchReference)
        .containsExactlyElementsOf(collision ? List.of() : List.of("MA"));
    assertThat(exportReads).hasValue(1);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("A division cannot redirect to an individual pool even if that pool is admitted")
  void refusesRedirectedDivision(boolean empty) {
    // Given
    if (empty) {
      html =
          html.substring(0, html.indexOf("<table>"))
              + "<table><tr><td>TST - Synthetic pool</td></tr><tr><td colspan=11></td></tr></table></body></html>";
      csv = csv.lines().findFirst().orElseThrow() + "\n";
    }
    server.createContext(
        "/division.php",
        exchange -> {
          exchange
              .getResponseHeaders()
              .add("Location", "/vbspo_calendrier.php?poule=TST&calend=COMPLET");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    url =
        url.resolve(
            "/division.php?saison=2026%2F2027&codent=ABCCS&division=DIVISION&calend=COMPLET");
    CollectionBackend.Target target = target("TST", null, null);
    when(clock.instant()).thenReturn(HTML_TIME, EXPORT_TIME);

    // When
    FfvbAcquisition.Resource resource = read(target);

    // Then
    assertThatThrownBy(() -> resource.calendar(target))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThatThrownBy(() -> resource.standings(target))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThat(exportReads).hasValue(0);
  }

  @ParameterizedTest
  @CsvSource({"DIVISION,OTHER", "2026/2027,2025/2026", "ABCCS,OTHER"})
  @DisplayName("The division, season and organizer must match the granted route before an export")
  void refusesUnqualifiedDivision(String expected, String wrong) {
    // Given
    division();
    html = html.replace(expected, wrong);
    CollectionBackend.Target first = target("A", null, null);

    // When
    FfvbAcquisition.Resource resource = read(first);

    // Then
    assertThatThrownBy(() -> resource.calendar(first)).isInstanceOf(FfvbAcquisitionException.class);
    assertThatThrownBy(() -> resource.standings(first))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThat(exportReads).hasValue(0);
  }

  private void omitCsvRow(String reference) {
    csv =
        csv.lines()
            .filter(line -> !line.contains(";" + reference + ";"))
            .collect(java.util.stream.Collectors.joining("\n"));
  }

  private void division() {
    url =
        url.resolve(
            "/vbspo_calendrier.php?saison=2026%2F2027&codent=ABCCS&division=DIVISION&calend=COMPLET");
    String form =
        html.substring(0, html.indexOf("<table>"))
            .replace("name=\"cal_codpoule\" value=\"TST\"", "name=\"cal_codpoule\" value=\"\"")
            .replace("name=\"cal_coddiv\" value=\"\"", "name=\"cal_coddiv\" value=\"DIVISION\"");
    StringBuilder body = new StringBuilder(form);
    StringBuilder rows = new StringBuilder(csv.lines().findFirst().orElseThrow()).append("\n");
    String row = csv.lines().skip(1).findFirst().orElseThrow();
    for (String code : List.of("A", "B", "C", "D", "UNSELECTED")) {
      body.append(
          """
          <table><tr><td><input name=poule value=%1$s></td></tr></table>
          <table><tr><td></td><td></td><td>Points</td><td>Jou.</td></tr>
          <tr><td>1.</td><td>Team %1$s</td><td>9</td><td>3</td></tr></table>
          <table><tr><td>Journée 01</td></tr>
          <tr><td>M%1$s</td><td></td><td></td><td>A</td><td></td><td>B</td><td>
            <form method=post action="https://www.ffvbbeach.org/ffvbapp/adressier/fiche_match_ffvb.php">
              <input name=wss_saison value="2026/2027">
              <input name=codent value=ABCCS>
              <input name=codmatch value=M%1$s>
            </form>
          </td></tr></table>
          """
              .formatted(code));
      rows.append(row.replace("TST001", "M" + code)).append("\n");
    }
    html = body.append("</body></html>").toString();
    csv = rows.toString();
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
