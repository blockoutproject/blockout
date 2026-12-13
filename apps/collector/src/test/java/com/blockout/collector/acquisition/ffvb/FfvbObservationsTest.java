package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.collector.acquisition.application.FfvbAcquisitionException;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.generated.ingestion.model.ContextSlotKindEnum;
import com.blockout.collector.generated.ingestion.model.ResultStateEnum;
import com.blockout.collector.generated.ingestion.model.StandingsPublicationStateEnum;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openapitools.jackson.nullable.JsonNullable;

/** Qualifies contextual interpretation using synthetic fixtures and native CSV/HTML parsers. */
@DisplayName("FFVB contextual calendar and official standings interpretation")
class FfvbObservationsTest {
  private static final URI URL =
      URI.create("https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?calend=COMPLET");
  private static final FfvbScope SCOPE =
      new FfvbScope("2026/2027", "ABCCS", "TEST", "TST", null, null);
  private final FfvbCalendarParser calendars = new FfvbCalendarParser();
  private final FfvbStandingsParser standings = new FfvbStandingsParser();

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "Keeps published round groups independent even when another group's row is malformed")
  void followsPublishedGroups(boolean invalidOtherGroup) throws IOException {
    // Given
    String form =
        fixture("calendar.html")
            .substring(0, fixture("calendar.html").indexOf("<table>"))
            .replace("name=\"cal_codpoule\" value=\"TST\"", "name=\"cal_codpoule\" value=\"\"")
            .replace("name=\"cal_coddiv\" value=\"\"", "name=\"cal_coddiv\" value=\"TEST\"")
            .replace("name=\"cal_codtour\" value=\"\"", "name=\"cal_codtour\" value=\"02\"");
    String html =
        form
            + "<table><tr><td><input name=poule value=GROUP-A></td></tr></table>"
            + "<table><tr><td>Tour 02</td></tr><tr><td>TST002</td><td></td><td></td><td>B</td><td></td><td>xxxxx</td></tr></table>"
            + "<table><tr><td><input name=poule value=GROUP-B></td></tr></table>"
            + "<table><tr><td>Tour 02</td></tr><tr><td>TST001</td><td></td><td></td><td>A</td><td></td><td>B</td></tr></table></body></html>";
    FfvbScope scope = new FfvbScope("2026/2027", "ABCCS", "TEST", "GROUP-A", "02", "GROUP-A");
    String csv = fixture("calendar.csv").replace("ABCCS;02;", "ABCCS;01;");
    if (invalidOtherGroup) {
      String otherRow =
          csv.lines().filter(line -> line.contains(";TST001;")).findFirst().orElseThrow();
      csv = csv.replace(otherRow, "ABCCS;01;TST001;malformed");
    }

    // When
    SportingObservation.Calendar result =
        calendars.parse(bytes(csv), new FfvbPage(bytes(html), URL, scope));

    // Then
    assertThat(result.complete()).isTrue();
    assertThat(result.matches()).isEmpty();
    assertThat(result.contextSlots())
        .singleElement()
        .satisfies(slot -> assertThat(slot.sourceReference()).isEqualTo("TST002"));
  }

  @Test
  @DisplayName("Accepts a header-only export when the full page explicitly publishes an empty pool")
  void qualifiesEmptyPool() throws IOException {
    // Given
    String source = fixture("calendar.html");
    String html =
        source.substring(0, source.indexOf("<table>"))
            + "<table><tr><td>TST - Synthetic pool</td></tr><tr><td colspan=11></td></tr></table></body></html>";
    byte[] header = bytes(fixture("calendar.csv").lines().findFirst().orElseThrow() + "\n");
    FfvbPage context = page(html);

    // When
    SportingObservation.Calendar calendar = calendars.parse(header, context);

    // Then
    assertThat(calendar.complete()).isTrue();
    assertThat(calendar.matches()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"Tournoi 01", "Phase 01", "POULE 1", "Brassage Elite"})
  @DisplayName("Refuses unsupported sections even with empty layout markup and no CSV rows")
  void refusesUnsupportedCalendarFormat(String title) throws IOException {
    String source = fixture("calendar.html");
    FfvbPage context =
        page(
            source.substring(0, source.indexOf("<table>"))
                + "<table><tr><td>TST - Synthetic pool</td></tr></table>"
                + fixture("unsupported-calendar-section.html").replace("Phase 02", title)
                + "</body></html>");
    String csv = fixture("calendar.csv");
    byte[] emptyExport = bytes(csv.lines().findFirst().orElseThrow() + "\n");

    assertThat(context.qualifiedEmpty()).isFalse();
    assertThat(context.references()).isEmpty();
    assertThatThrownBy(() -> calendars.parse(bytes(csv), context))
        .isInstanceOf(FfvbAcquisitionException.class)
        .hasMessage("Unsupported FFVB calendar format");
    assertThatThrownBy(() -> calendars.parse(emptyExport, context))
        .isInstanceOf(FfvbAcquisitionException.class)
        .hasMessage("Unsupported FFVB calendar format");
  }

  @Test
  @DisplayName("An empty custom section does not reject matches under a standard heading")
  void ignoresUnsupportedTitleWithoutItsOwnMatches() throws IOException {
    String source = fixture("calendar.html");
    int end = source.lastIndexOf("</table>");
    FfvbPage context =
        page(
            source.substring(0, end).replace("<td>TST001", "<td class=lienquestion_pt>TST001")
                + "<tr><td class=lienblanc_pt colspan=12>Phase 02</td></tr>"
                + source.substring(end));

    assertThat(calendars.parse(bytes(fixture("calendar.csv")), context).acquisitionSuccessful())
        .isTrue();
  }

  @Test
  @DisplayName("Leaves standings unpublished when the qualified empty pool has no table")
  void preservesUnpublishedEmptyStandings() throws IOException {
    // Given
    String source = fixture("calendar.html");
    FfvbPage context =
        page(
            source.substring(0, source.indexOf("<table>"))
                + "<table><tr><td>TST - Synthetic pool</td></tr><tr><td colspan=11></td></tr></table></body></html>");

    // When
    SportingObservation.Standings table = standings.parse(context);

    // Then
    assertThat(table.publicationState()).isEqualTo(StandingsPublicationStateEnum.NOT_PUBLISHED);
  }

  @Test
  @DisplayName("Rejects export matches contradicting an explicitly empty pool")
  void rejectsMatchesForEmptyPool() throws IOException {
    // Given
    String source = fixture("calendar.html");
    FfvbPage context =
        page(
            source.substring(0, source.indexOf("<table>"))
                + "<table><tr><td>TST - Synthetic pool</td></tr><tr><td colspan=11></td></tr></table></body></html>");
    byte[] export = bytes(fixture("calendar.csv"));

    // When / Then
    assertThatThrownBy(() -> calendars.parse(export, context))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("Rejects an unavailable page before interpreting a calendar")
  void rejectsUnavailablePage() {
    // Given
    byte[] html = bytes("<html><body>Temporarily unavailable</body></html>");

    // When / Then
    assertThatThrownBy(() -> new FfvbPage(html, URL, SCOPE))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("Refuses a header-only calendar without positive empty-pool evidence")
  void refusesHeaderOnlyCalendar() throws IOException {
    // Given
    String html = fixture("calendar.html");
    String incomplete =
        html.substring(0, html.indexOf("<table>"))
            + "<table><tr><td>Journée 01</td></tr></table></body></html>";
    byte[] header = bytes(fixture("calendar.csv").lines().findFirst().orElseThrow() + "\n");
    FfvbPage context = page(incomplete);

    // When / Then
    assertThatThrownBy(() -> calendars.parse(header, context))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("Isolates a locally malformed row without discarding an unrelated context slot")
  void isolatesMalformedRow() throws IOException {
    // Given
    String csv = fixture("calendar.csv");
    String first = csv.lines().skip(1).findFirst().orElseThrow();
    csv = csv.replace(first, "ABCCS;01;TST001;unreadable");

    // When
    SportingObservation.Calendar calendar =
        calendars.parse(bytes(csv), page(fixture("calendar.html")));

    // Then
    assertThat(calendar.complete()).isFalse();
    assertThat(calendar.contextSlots()).hasSize(1);
    assertThat(calendar.failures())
        .singleElement()
        .satisfies(failure -> assertThat(failure.sourceReference()).isEqualTo("TST001"));
  }

  @Test
  @DisplayName("Keeps recognized future qualifiers as context instead of inventing a team")
  void preservesFutureQualifier() throws IOException {
    // Given
    String csv = fixture("calendar.csv").replace("xxxxx", "A déterminer");

    // When
    SportingObservation.Calendar result =
        calendars.parse(bytes(csv), page(fixture("calendar.html")));

    // Then
    assertThat(result.matches()).hasSize(1);
    assertThat(result.contextSlots())
        .singleElement()
        .satisfies(
            slot -> assertThat(slot.kind()).isEqualTo(ContextSlotKindEnum.UNDETERMINED_QUALIFIER));
  }

  @Test
  @DisplayName("Preserves Windows-1252 labels, quoted semicolons and leading-zero identifiers")
  void preservesNativeCalendarValues() throws IOException {
    // Given
    FfvbPage page = page(fixture("calendar.html"));

    // When
    SportingObservation.Calendar result = calendars.parse(bytes(fixture("calendar.csv")), page);

    // Then
    assertThat(result.complete()).isTrue();
    assertThat(result.matches())
        .singleElement()
        .satisfies(
            match -> {
              assertThat(match.home().sourceName()).isEqualTo("Équipe A; espoirs");
              assertThat(match.home().clubReference()).isEqualTo("0012345");
              assertThat(match.facts().result().get())
                  .isEqualTo(new SportingObservation.Result(ResultStateEnum.FINAL, 3, 0, null));
              assertThat(match.facts().sets().get()).hasSize(3);
              assertThat(match.facts().informationSheet()).isNull();
            });
    assertThat(result.contextSlots())
        .singleElement()
        .satisfies(slot -> assertThat(slot.kind()).isEqualTo(ContextSlotKindEnum.BYE));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        """
        <form method=post action="../resu/ffvolley_fdme.php?codmatch=TST001&amp;codent=ABCCS&amp;saison=2026%2F2027">
          <td><input type=image src="../images/ffvolley_fdme_ico.jpg"></td>
        </form>
        """
      })
  @DisplayName("Qualifies both documents from the published scoresheet for the exact match")
  void readsPublishedScoresheet(String repeatedForm) throws IOException {
    // Given
    FfvbPage context =
        calendarWithDocumentForm(
            """
            <form method=post action="../resu/ffvolley_fdme.php?saison=2026/2027&amp;codent=ABCCS&amp;codmatch=TST001">
              <td><input type=image src="../images/ffvolley_fdme_ico.jpg"></td>
            </form>
            """
                + repeatedForm);

    // When
    SportingObservation.Calendar result = calendars.parse(bytes(fixture("calendar.csv")), context);

    // Then
    URI expected =
        URI.create(
            "https://www.ffvbbeach.org/ffvbapp/resu/ffvolley_fdme.php?saison=2026/2027&codent=ABCCS&codmatch=TST001");
    assertThat(result.matches())
        .singleElement()
        .satisfies(
            match -> {
              assertThat(match.facts().scoresheetUrl()).isEqualTo(JsonNullable.of(expected));
              assertThat(match.facts().informationSheet())
                  .isEqualTo(
                      JsonNullable.of(
                          new SportingObservation.InformationSheet(
                              "2026/2027", "ABCCS", "TST001")));
            });
  }

  @Test
  @DisplayName("Keeps the published information-sheet form without requiring a result")
  void readsPublishedInformationBeforeResult() throws IOException {
    // Given
    FfvbPage context =
        calendarWithDocumentForm(
            """
            <form method=post action="../adressier/fiche_match_ffvb.php">
              <td>
                <input type=hidden name=wss_saison value="2026/2027">
                <input type=hidden name=codent value=ABCCS>
                <input type=hidden name=codmatch value=TST001>
                <input type=image src="../images/fiche.jpg">
              </td>
            </form>
            """);
    String csv = fixture("calendar.csv").replace("3/0;25-22,25-18,25-16;75-56", ";;");

    // When
    SportingObservation.Calendar result = calendars.parse(bytes(csv), context);

    // Then
    assertThat(result.matches())
        .singleElement()
        .satisfies(
            match -> {
              assertThat(match.facts().result()).isNull();
              assertThat(match.facts().informationSheet())
                  .isEqualTo(
                      JsonNullable.of(
                          new SportingObservation.InformationSheet(
                              "2026/2027", "ABCCS", "TST001")));
            });
  }

  @Test
  @DisplayName("Omits both documents when the scoresheet supplies contradictory POST data")
  void omitsScoresheetWithPostData() throws IOException {
    // Given
    FfvbPage context =
        calendarWithDocumentForm(
            """
            <form method=post action="../resu/ffvolley_fdme.php?saison=2026/2027&amp;codent=ABCCS&amp;codmatch=TST001">
              <td><input type=hidden name=codmatch value=TST002></td>
            </form>
            """);

    // When
    SportingObservation.Calendar result = calendars.parse(bytes(fixture("calendar.csv")), context);

    // Then
    assertThat(result.complete()).isTrue();
    assertThat(result.matches())
        .singleElement()
        .satisfies(
            match -> {
              assertThat(match.facts().scoresheetUrl()).isNull();
              assertThat(match.facts().informationSheet()).isNull();
            });
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://documents.example.invalid/ffvbapp/resu/ffvolley_fdme.php?saison=2026/2027&amp;codent=ABCCS&amp;codmatch=TST001",
        "../resu/ffvolley_fdme.php?saison=2026/2027&amp;codent=ABCCS&amp;codmatch=TST002",
        "../resu/ffvolley_fdme.php?saison=2026/2027&amp;codent=ABCCS&amp;codmatch=TST001&amp;codmatch=TST002"
      })
  @DisplayName("Omits both documents for an unqualified scoresheet and keeps the published result")
  void omitsUnqualifiedScoresheets(String action) throws IOException {
    // Given
    FfvbPage context =
        calendarWithDocumentForm("<form method=post action=\"" + action + "\"><td></td></form>");

    // When
    SportingObservation.Calendar result = calendars.parse(bytes(fixture("calendar.csv")), context);

    // Then
    assertThat(result.complete()).isTrue();
    assertThat(result.matches())
        .singleElement()
        .satisfies(
            match -> {
              assertThat(match.facts().scoresheetUrl()).isNull();
              assertThat(match.facts().informationSheet()).isNull();
              assertThat(match.facts().result().get().state()).isEqualTo(ResultStateEnum.FINAL);
            });
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "F", "P", "F/P", "3/F", "3/P", "F/F", "2/F", "P/3", "P/2", "1/P", "P/1", "P/P", "2/P",
        "F/2", "P/F"
      })
  @DisplayName("Accepts official F and P notations as exact final results")
  void preservesSpecialNotation(String notation) throws IOException {
    // Given
    String csv = fixture("calendar.csv").replace("3/0;25-22,25-18,25-16;75-56", notation + ";;");

    // When
    SportingObservation.Calendar observation =
        calendars.parse(bytes(csv), page(fixture("calendar.html")));
    SportingObservation.Result result = observation.matches().getFirst().facts().result().get();

    // Then
    assertThat(observation.acquisitionSuccessful()).isTrue();
    assertThat(result.state()).isEqualTo(ResultStateEnum.FINAL);
    assertThat(result.specialLabel()).isEqualTo(notation);
    assertThat(result.homeSets()).isNull();
    assertThat(result.awaySets()).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"X", "3/X", "X/2", "F/X", "FP", "3/FP", "4/P", "P/99", "01/F"})
  @DisplayName("Refuses other letters and malformed administrative scores")
  void refusesUnrecognizedResultNotation(String notation) throws IOException {
    String csv = fixture("calendar.csv").replace("3/0;25-22,25-18,25-16;75-56", notation + ";;");

    SportingObservation.Calendar observation =
        calendars.parse(bytes(csv), page(fixture("calendar.html")));

    assertThat(observation.acquisitionSuccessful()).isFalse();
    assertThat(observation.matches().getFirst().facts().result()).isNull();
    assertThat(observation.failures())
        .extracting(SportingObservation.Failure::reasonType)
        .containsExactly(URI.create("urn:blockout:acquisition:invalid-result"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"X/X", "X", "3/X", "X/2", "F/X"})
  @DisplayName("Unknown score tokens remain diagnostic even after another failure")
  void keepsUnknownNotation(String token) throws IOException {
    String csv =
        fixture("calendar.csv")
            .replace("2026-10-01", "invalid")
            .replace("3/0;25-22,25-18,25-16;75-56", token + ";;");

    SportingObservation.Calendar calendar =
        calendars.parse(bytes(csv), page(fixture("calendar.html")));

    assertThat(calendar.complete()).isFalse();
    assertThat(calendar.failures()).hasSize(2);
    assertThat(calendar.acquisitionReason())
        .isEqualTo("urn:blockout:acquisition:invalid-date (unknown notation " + token + ")");
  }

  @ParameterizedTest
  @ValueSource(strings = {"X/X extra", "private@example.invalid", "AB/CD", "X/X/X", "4/P", "3/FP"})
  @DisplayName("Free text and malformed scores stay out of operator diagnostics")
  void omitsUnsafeNotation(String value) throws IOException {
    String csv = fixture("calendar.csv").replace("3/0;25-22,25-18,25-16;75-56", value + ";;");

    SportingObservation.Calendar calendar =
        calendars.parse(bytes(csv), page(fixture("calendar.html")));

    assertThat(calendar.acquisitionReason()).isEqualTo("urn:blockout:acquisition:invalid-result");
  }

  @Test
  @DisplayName("Repeated unknown scores keep their counts and a bounded distinct sample")
  void boundsUnknownNotations() {
    List<SportingObservation.Failure> failures =
        List.of("X", "X", "Y", "Z", "Q", "R", "V").stream()
            .map(
                token ->
                    new SportingObservation.Failure(
                        "TEST", URI.create("urn:blockout:acquisition:invalid-result"), true, token))
            .toList();
    var calendar = new SportingObservation.Calendar(false, List.of(), List.of(), failures);

    assertThat(calendar.failures()).hasSize(7);
    assertThat(calendar.acquisitionReason())
        .isEqualTo("urn:blockout:acquisition:invalid-result (unknown notation X, Y, Z, Q, R, ...)");
  }

  @Test
  @DisplayName("Collapses identical repeated match rows")
  void collapsesDuplicateMatch() throws IOException {
    // Given
    String csv = fixture("calendar.csv");
    String row = csv.lines().skip(1).findFirst().orElseThrow();
    FfvbPage context = page(fixture("calendar.html"));

    // When
    SportingObservation.Calendar result = calendars.parse(bytes(csv + row + "\n"), context);

    // Then
    assertThat(result.matches()).hasSize(1);
    assertThat(result.complete()).isTrue();
  }

  @Test
  @DisplayName("Isolates conflicting versions of the same match")
  void isolatesContradictoryMatch() throws IOException {
    // Given
    String csv = fixture("calendar.csv");
    String row = csv.lines().skip(1).findFirst().orElseThrow();
    FfvbPage context = page(fixture("calendar.html"));

    // When
    SportingObservation.Calendar result =
        calendars.parse(bytes(csv + row.replace("3/0", "0/3") + "\n"), context);

    // Then
    assertThat(result.matches()).isEmpty();
    assertThat(result.complete()).isFalse();
    assertThat(result.failures())
        .extracting(SportingObservation.Failure::sourceReference)
        .containsExactly("TST001");
  }

  @Test
  @DisplayName("Keeps the valid match when another participant is invalid")
  void keepsUsablePartialCalendar() throws IOException {
    // Given
    String source = fixture("calendar.html");
    String html =
        source.substring(0, source.indexOf("<table>"))
            + """
        <table><tr><td>Journée 01</td></tr>
        <tr><td>M1</td><td>01/10/26</td><td></td><td>A</td><td></td><td>B</td></tr>
        <tr><td>M2</td><td>01/10/26</td><td></td><td>A</td><td></td><td>B</td></tr>
        </table></body></html>
        """;
    String csv =
        fixture("calendar.csv").lines().findFirst().orElseThrow()
            + "\n"
            + """
        ABCCS;01;M1;2026-10-01;00:00;001;A;002;B;;;;;;;
        ABCCS;01;M2;2026-10-01;00:00;001;A;;B;;;;;;;
        """;

    // When
    SportingObservation.Calendar result = calendars.parse(bytes(csv), page(html));

    // Then
    assertThat(result.matches())
        .extracting(SportingObservation.Match::nativeMatchReference)
        .containsExactly("M1");
    assertThat(result.failures())
        .extracting(SportingObservation.Failure::sourceReference)
        .containsExactly("M2");
    assertThat(result.complete()).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "0000-00-00"})
  @DisplayName("An explicit unknown date keeps the calendar complete and the score usable")
  void readsUnknownDate(String date) throws IOException {
    String csv = fixture("calendar.csv").replace("2026-10-01", date);

    SportingObservation.Calendar result =
        calendars.parse(bytes(csv), page(fixture("calendar.html")));

    assertThat(result.acquisitionSuccessful()).isTrue();
    SportingObservation.Facts facts = result.matches().getFirst().facts();
    assertThat(facts.localDate()).isEqualTo(JsonNullable.of(null));
    assertThat(facts.result().get())
        .isEqualTo(new SportingObservation.Result(ResultStateEnum.FINAL, 3, 0, null));
  }

  @Test
  @DisplayName("Distinguishes unknown time from an invalid date without dropping the match")
  void isolatesInvalidSecondaryValue() throws IOException {
    // Given
    String csv = fixture("calendar.csv").replace("2026-10-01;20:00", "not-a-date;00:00");

    // When
    SportingObservation.Calendar result =
        calendars.parse(bytes(csv), page(fixture("calendar.html")));

    // Then
    assertThat(result.matches())
        .singleElement()
        .satisfies(
            match -> {
              assertThat(match.facts().localDate()).isNull();
              assertThat(match.facts().localTime()).isEqualTo(JsonNullable.of(null));
              assertThat(match.facts().timeZone()).isNull();
            });
    assertThat(result.complete()).isFalse();
    assertThat(result.failures())
        .extracting(SportingObservation.Failure::reasonType)
        .containsExactly(URI.create("urn:blockout:acquisition:invalid-date"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "unreadable"})
  @DisplayName("Unavailable set points leave the official result and match coverage usable")
  void keepsCoverageWithUnavailablePoints(String points) throws IOException {
    String csv = fixture("calendar.csv").replace("25-22,25-18,25-16", points);

    SportingObservation.Calendar result =
        calendars.parse(bytes(csv), page(fixture("calendar.html")));

    assertThat(result.complete()).isTrue();
    assertThat(result.matches())
        .singleElement()
        .satisfies(
            match -> {
              assertThat(match.facts().result().get())
                  .isEqualTo(new SportingObservation.Result(ResultStateEnum.FINAL, 3, 0, null));
              assertThat(match.facts().sets()).isNull();
            });
    assertThat(result.failures())
        .extracting(SportingObservation.Failure::reasonType)
        .containsExactlyElementsOf(
            points.isEmpty()
                ? List.of()
                : List.of(URI.create("urn:blockout:acquisition:invalid-sets")));
  }

  @ParameterizedTest
  @ValueSource(ints = {1000, 1001})
  @DisplayName("Only submitted calendar entries count against the observation limit")
  void boundsSubmittedEntries(int entries) throws IOException {
    StringBuilder export =
        new StringBuilder(fixture("calendar.csv").replace("25-22,25-18,25-16", "unreadable"));
    StringBuilder rows = new StringBuilder();
    for (int index = 2; index < entries; index++) {
      String reference = "SYN" + index;
      rows.append(
          "<tr><td>%s</td><td></td><td></td><td>A</td><td></td><td>B</td></tr>"
              .formatted(reference));
      export.append(
          "ABCCS;01;%s;2026-10-01;20:00;0012345;A;0098765;B;;;;;;;\n".formatted(reference));
    }
    String html =
        fixture("calendar.html")
            .replace("</body>", "<table><tr><td>Journée 02</td></tr>" + rows + "</table></body>");
    FfvbPage pool = page(html);
    byte[] csv = bytes(export.toString());

    if (entries == 1000) {
      SportingObservation.Calendar result = calendars.parse(csv, pool);
      assertThat(result.complete()).isTrue();
      assertThat(result.matches()).hasSize(999);
      assertThat(result.contextSlots()).hasSize(1);
    } else {
      assertThatThrownBy(() -> calendars.parse(csv, pool))
          .isInstanceOf(FfvbAcquisitionException.class)
          .hasMessage("FFVB calendar exceeds the observation item bound");
    }
  }

  @Test
  @DisplayName("Rejects a published season contradicting the admitted context")
  void rejectsWrongSeason() throws IOException {
    // Given
    byte[] html = bytes(fixture("calendar.html").replace("2026/2027", "2025/2026"));

    // When / Then
    assertThatThrownBy(() -> new FfvbPage(html, URL, SCOPE))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "?calend=COMPLET&calend="})
  @DisplayName("Requires an unambiguous full calendar URL before producing observations")
  void requiresCompleteCalendar(String query) throws IOException {
    // Given
    byte[] html = bytes(fixture("calendar.html"));
    URI url = URI.create("https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php" + query);

    // When / Then
    assertThatThrownBy(() -> new FfvbPage(html, url, SCOPE))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("A header-only export cannot erase matches still published in the full calendar")
  void refusesFalseEmpty() throws IOException {
    // Given
    String header = fixture("calendar.csv").lines().findFirst().orElseThrow() + "\n";

    // When
    SportingObservation.Calendar result =
        calendars.parse(bytes(header), page(fixture("calendar.html")));

    // Then
    assertThat(result.complete()).isFalse();
    assertThat(result.failures()).hasSize(2);
  }

  @Test
  @DisplayName(
      "Keeps official order, positions and special statistics without filling blanks with zero")
  void preservesOfficialStandings() throws IOException {
    // Given
    FfvbPage page = page(fixture("calendar.html"));

    // When
    SportingObservation.Standings result = standings.parse(page);

    // Then
    assertThat(result.columns()).containsExactly("Points", "Jou.", "Coeff.S");
    assertThat(result.rows())
        .extracting(SportingObservation.Standing::position)
        .containsExactly(2, 1);
    assertThat(result.rows().getFirst().statistics()).containsEntry("Coeff.S", "MAX");
    assertThat(result.rows().get(1).statistics()).doesNotContainKey("Points");
  }

  /**
   * Loads synthetic source text before applying provider transport encoding.
   *
   * @param name synthetic UTF-8 fixture
   * @return its source text before transport encoding
   */
  private String fixture(String name) throws IOException {
    try (InputStream input = getClass().getResourceAsStream("/acquisition/ffvb/" + name)) {
      return new String(input.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  /**
   * Encodes synthetic text using the provider format.
   *
   * @param text synthetic source
   * @return actual FFVB transport encoding
   */
  private byte[] bytes(String text) {
    return text.getBytes(FfvbPage.CHARSET);
  }

  /**
   * Qualifies a synthetic full calendar against the admitted scope.
   *
   * @param html synthetic full calendar
   * @return context qualified against the admitted scope
   */
  private FfvbPage page(String html) {
    return new FfvbPage(bytes(html), URL, SCOPE);
  }

  /** Puts the provider form inside the first match row using FFVB's table/form markup. */
  private FfvbPage calendarWithDocumentForm(String form) throws IOException {
    return page(
        fixture("calendar.html")
            .replace("<td>Équipe B</td>\n      </tr>", "<td>Équipe B</td>\n" + form + "</tr>"));
  }
}
