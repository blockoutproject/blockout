package com.blockout.collector.acquisition.lnv;

import static com.blockout.collector.acquisition.lnv.LnvDocumentFixture.calendarHtml;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.collector.acquisition.application.AcquisitionFailure;
import com.blockout.collector.acquisition.application.ProviderReadAttempt;
import com.blockout.collector.acquisition.application.SportingObservation;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Synthetic DataProject fields isolate calendar and detail clocks from future provider
 * qualification.
 */
@DisplayName("Qualified LNV sporting page interpretations")
class LnvObservationsTest {
  private static final URI CALENDAR =
      URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902");

  @Test
  @DisplayName("Calendar detail anchors retain the HTML document base")
  void resolvesDetailDocumentBase() throws Exception {
    // Given
    Document page = LnvPage.parse(bytes(calendarHtml()), CALENDAR);
    page.head().appendElement("base").attr("href", "https://lnv-web.dataproject.com/published/");
    for (Element row : page.select("[id$=_MatchRow]")) {
      row.select("[onclick]").removeAttr("onclick");
      row.appendElement("a")
          .attr("href", "MatchStatistics.aspx?mID=990&ID=901&CID=903&PID=902")
          .text("Details");
    }

    // When
    LnvCalendarParser.Read read =
        calendarParser(bytes(page.html())).parse("901", "902", "903", "2026/2027");

    // Then
    assertThat(read.calendar().matches())
        .singleElement()
        .satisfies(
            match ->
                assertThat(match.detailUrl())
                    .isEqualTo(
                        URI.create(
                            "https://lnv-web.dataproject.com/published/MatchStatistics.aspx?mID=990&ID=901&CID=903&PID=902")));
  }

  @ParameterizedTest
  @CsvSource({
    "https://foreign.example/MatchStatistics.aspx?mID=991&ID=901&CID=903&PID=902, row-2",
    "MatchStatistics.aspx?ID=901&CID=903&PID=902, row-2",
    "MatchStatistics.aspx?mID=&ID=901&CID=903&PID=902, row-2",
    "MatchStatistics.aspx?mID=%20&ID=901&CID=903&PID=902, row-2",
    "MatchStatistics.aspx?mID=991&ID=901&CID=903&PID=999, 991"
  })
  @DisplayName("An invalid detail link isolates its row and preserves the neighboring match")
  void isolatesInvalidDetailLink(String link, String failureReference) throws Exception {
    // Given
    Document page = LnvPage.parse(bytes(calendarHtml()), CALENDAR);
    Element valid = page.select("[id$=_MatchRow]").getFirst();
    Element invalid = valid.clone().id("other_MatchRow");
    invalid.select("[onclick]").remove();
    invalid.appendElement("a").attr("href", link).text("Details");
    valid.after(invalid);

    // When
    LnvCalendarParser.Read read =
        calendarParser(bytes(page.html())).parse("901", "902", "903", "2026/2027");

    // Then
    assertThat(read.calendar().complete()).isFalse();
    assertThat(read.calendar().matches())
        .extracting(SportingObservation.Match::nativeMatchReference)
        .containsExactly("990");
    assertThat(read.calendar().failures())
        .containsExactly(
            new SportingObservation.Failure(
                failureReference, URI.create("urn:blockout:acquisition:invalid-match")));
  }

  @Test
  @DisplayName("An oversized LNV group is a structural refusal even when most rows are unusable")
  void refusesOversizedGroup() throws Exception {
    // Given one usable match and a thousand blocking row failures
    Document page = LnvPage.parse(bytes(calendarHtml()), CALENDAR);
    page.select("[id$=_MatchRow]").getFirst().after("<div id=other_MatchRow></div>".repeat(1000));
    LnvCalendarParser parser = calendarParser(bytes(page.html()));

    // When / Then
    assertThatThrownBy(() -> parser.parse("901", "902", "903", "2026/2027"))
        .isInstanceOfSatisfying(
            SportingObservation.CalendarTooLargeException.class,
            failure ->
                assertThat(AcquisitionFailure.reasonType(failure))
                    .isEqualTo(URI.create("urn:blockout:acquisition:structure")));
  }

  @ParameterizedTest
  @ValueSource(strings = {"Alterna VOLSTAR", "Saforelle VOLSTAR", "VOLSTAR Masculine 2"})
  @DisplayName("Each supported championship requires actual season evidence")
  void qualifiesChampionship(String championship) {
    // Given
    String html =
        "<title>"
            + championship
            + " 2026\u20132027</title><a href='CompetitionMatches.aspx?ID=901&PID=902'>Regular</a>";

    // When
    String season =
        new LnvDiscovery().root(LnvPage.parse(bytes(html), CALENDAR), CALENDAR, "901").season();

    // Then
    assertThat(season).isEqualTo("2026/2027");
  }

  @Test
  @DisplayName("Unrelated ambiguous or malformed roster logos do not discard usable matches")
  void isolatesUnrelatedRosterImages() throws Exception {
    // Given
    String html = calendarHtml();
    html +=
        "<div id=unused1_DIV_Team><input id=a_HF_TeamID value=003><img src='https://images.dataproject.com/lnv/TeamLogo/placeholder.png'></div>"
            + "<div id=unused2_DIV_Team><input id=b_HF_TeamID value=004><img src='https://images.dataproject.com/lnv/TeamLogo/placeholder.png'></div>"
            + "<div id=unused3_DIV_Team><input id=c_HF_TeamID value=005><img src='http://[malformed'></div>";

    // When
    LnvCalendarParser.Read read =
        calendarParser(bytes(html)).parse("901", "902", "903", "2026/2027");

    // Then
    assertThat(read.calendar().complete()).isTrue();
    assertThat(read.calendar().matches()).hasSize(1);
  }

  @Test
  @DisplayName("A foreign roster logo with the same filename leaves the participant ambiguous")
  void refusesAmbiguousRosterLogo() throws Exception {
    // Given
    Document page = LnvPage.parse(bytes(calendarHtml()), CALENDAR);
    Element team = page.select("[id$=_DIV_Team]").getFirst();
    Element foreign = team.clone().id("foreign_DIV_Team");
    String path = URI.create(team.select("img[src]").getFirst().absUrl("src")).getRawPath();
    foreign.select("img[src]").attr("src", "https://foreign.example" + path);
    team.after(foreign);

    // When
    LnvCalendarParser.Read read =
        calendarParser(bytes(page.html())).parse("901", "902", "903", "2026/2027");

    // Then
    assertThat(read.calendar().complete()).isFalse();
    assertThat(read.calendar().matches()).isEmpty();
    assertThat(read.calendar().failures()).hasSize(1);
  }

  @Test
  @DisplayName("A local calendar clock without the confirmed offset-zero flag is omitted")
  void omitsUnqualifiedCalendarClock() throws Exception {
    // Given
    String html = calendarHtml().replace("value=\"True\"", "value=\"False\"");

    // When
    SportingObservation.Facts facts =
        calendarParser(bytes(html))
            .parse("901", "902", "903", "2026/2027")
            .calendar()
            .matches()
            .getFirst()
            .facts();

    // Then
    assertThat(facts.localDate().get()).isEqualTo(LocalDate.of(2026, 10, 17));
    assertThat(facts.localTime()).isNull();
  }

  @Test
  @DisplayName("A title alone cannot establish a usable empty calendar")
  void refusesFalseEmptyCalendar() {
    // Given
    String html = "<div id=Content_Main_903><span id=group_lbl_title>Alterna VOLSTAR</span></div>";

    // When / Then
    assertThatThrownBy(() -> calendarParser(bytes(html)).parse("901", "902", "903", "2026/2027"))
        .isInstanceOf(LnvAcquisitionException.class);
  }

  @Test
  @DisplayName("Official grouped columns retain source order and nonnumeric values")
  void readsGroupedStandings() {
    // Given
    String html =
        """
        <div id=Content_Main_903><table class=rgMasterTable><thead>
        <tr><th>Equipe</th><th>Points</th><th colspan=2>Matchs</th></tr>
        <tr><th></th><th></th><th>Joués</th><th>Gagnés</th></tr></thead><tbody>
        <tr><td><input id=HF_TeamID value=001><span id=TeamName>Home</span></td><td>9</td><td>3</td><td>3</td></tr>
        <tr><td><input id=HF_TeamID value=002><span id=TeamName>Away</span></td><td>-</td><td>0</td><td>0</td></tr>
        </tbody></table></div>
        """;

    // When
    SportingObservation.Standings table =
        new LnvStandingsParser().parse(LnvPage.parse(bytes(html), CALENDAR), "903");

    // Then
    assertThat(table.rows())
        .extracting(SportingObservation.Standing::nativeTeamReference)
        .containsExactly("001", "002");
    assertThat(table.rows().get(1).statistics()).containsEntry("Points", "-");
    assertThat(table.columns()).containsExactly("Points", "Matchs / Joués", "Matchs / Gagnés");
  }

  @Test
  @DisplayName("A confirmed offset-zero detail clock crosses the Paris date boundary")
  void convertsDetailClock() {
    // Given
    String html =
        """
        <span id="Content_Main_LB_DateTime">samedi 17 octobre 2026 - 23:30</span>
        <span id="Content_Main_LB_SetsPartials">25/19 25/20 25/21</span>
        """;

    // When
    LnvDetailParser.Read read =
        new LnvDetailParser()
            .inspect(
                LnvPage.parse(
                    bytes(html),
                    URI.create(
                        "https://lnv-web.dataproject.com/MatchStatistics.aspx?mID=990&ID=901&CID=903&PID=902")));

    // Then
    assertThat(read.complete()).isTrue();
    SportingObservation.Facts facts = read.facts();
    assertThat(facts.localDate().get()).isEqualTo(LocalDate.of(2026, 10, 18));
    assertThat(facts.localTime().get()).isEqualTo("01:30");
    assertThat(facts.timeZone()).isEqualTo("Europe/Paris");
    assertThat(facts.sets().get())
        .containsExactly(
            new SportingObservation.SetScore(25, 19),
            new SportingObservation.SetScore(25, 20),
            new SportingObservation.SetScore(25, 21));
  }

  @Test
  @DisplayName("A detail page carries its independently published aggregate correction")
  void readsDetailAggregate() {
    // Given
    String html =
        "<span id=Content_Main_LB_DateTime>samedi 17 octobre 2026</span>"
            + "<span id=Content_Main_LBL_WonSetHome>3</span><span id=Content_Main_LBL_WonSetGuest>2</span>";

    // When
    LnvDetailParser.Read read =
        new LnvDetailParser()
            .inspect(
                LnvPage.parse(
                    bytes(html),
                    URI.create(
                        "https://lnv-web.dataproject.com/MatchStatistics.aspx?mID=990&ID=901")));

    // Then
    assertThat(read.complete()).isTrue();
    SportingObservation.Facts facts = read.facts();
    assertThat(facts.result()).isNotNull();
    assertThat(facts.result().get().homeSets()).isEqualTo(3);
    assertThat(facts.result().get().awaySets()).isEqualTo(2);
  }

  @ParameterizedTest
  @CsvSource({"'', true", "invalid - 18:00, false", "17/10/2026 - 24:00, false"})
  @DisplayName("Missing or malformed schedule fields preserve identified calendar participants")
  void isolatesCalendarSchedule(String schedule, boolean complete) throws Exception {
    // Given
    String html = calendarHtml().replace("17/10/2026 - 23:30", schedule);

    // When
    LnvCalendarParser.Read read =
        calendarParser(bytes(html)).parse("901", "902", "903", "2026/2027");

    // Then
    assertThat(read.calendar().matches()).hasSize(1);
    assertThat(read.calendar().matches().getFirst().facts().result().get().homeSets()).isEqualTo(3);
    assertThat(read.calendar().complete()).isEqualTo(complete);
    if (!complete) {
      assertThat(read.calendar().failures())
          .containsExactly(
              new SportingObservation.Failure(
                  "990", URI.create("urn:blockout:acquisition:invalid-schedule")));
      assertThat(read.calendar().matches().getFirst().facts().localDate()).isNull();
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("A readable date can contradict the phase even with an invalid clock")
  void rejectsOffSeasonPhaseDate(boolean siblingGroup) throws Exception {
    // Given
    String html = calendarHtml();
    if (siblingGroup) {
      html +=
          """
          <div class='rmpView' id='Content_Main_904'>
            <span id='group_lbl_title'>Other group in this phase</span>
            <div id='other_MatchRow'><span id='other_LB_DataOra'>18/10/2023 - 24:00</span></div>
          </div>
          """;
    } else {
      html =
          html.replace(" class=\"rmpView\"", "")
              .replace("17/10/2026 - 23:30", "18/10/2023 - 24:00");
    }
    byte[] page = bytes(html);

    // When / Then
    assertThatThrownBy(() -> calendarParser(page).parse("901", "902", "903", "2026/2027"))
        .isInstanceOf(LnvAcquisitionException.class)
        .hasMessage("LNV phase match dates contradict the season");
  }

  @ParameterizedTest
  @ValueSource(strings = {"3/F", "P/3", "F/3", "3/X"})
  @DisplayName("A native special or uninterpreted notation reaches F02 without invented scores")
  void retainsForfeitNotation(String notation) throws Exception {
    // Given
    String html =
        calendarHtml()
            .replace(
                "id=\"fixture_LB_SetCasa\">3",
                "id=\"fixture_LB_SetCasa\">" + notation.split("/")[0])
            .replace(
                "id=\"fixture_LB_SetOspiti\">1",
                "id=\"fixture_LB_SetOspiti\">" + notation.split("/")[1]);

    // When
    SportingObservation.Result result =
        calendarParser(bytes(html))
            .parse("901", "902", "903", "2026/2027")
            .calendar()
            .matches()
            .getFirst()
            .facts()
            .result()
            .get();

    // Then
    assertThat(result.specialLabel()).isEqualTo(notation);
    assertThat(result.homeSets()).isNull();
    assertThat(result.awaySets()).isNull();
  }

  @Test
  @DisplayName("A date-only detail never becomes a midnight instant")
  void preservesUnknownTime() {
    // Given
    byte[] html = bytes("<span id=Content_Main_LB_DateTime>samedi 17 octobre 2026</span>");

    // When
    LnvDetailParser.Read read =
        new LnvDetailParser()
            .inspect(
                LnvPage.parse(
                    html,
                    URI.create(
                        "https://lnv-web.dataproject.com/MatchStatistics.aspx?mID=990&ID=901&CID=903&PID=902")));

    // Then
    assertThat(read.complete()).isTrue();
    SportingObservation.Facts facts = read.facts();
    assertThat(facts.localDate().get()).isEqualTo(LocalDate.of(2026, 10, 17));
    assertThat(facts.localTime().get()).isNull();
    assertThat(facts.timeZone()).isNull();
  }

  @Test
  @DisplayName("Changing native phase IDs is discovered from published links")
  void followsPhaseLinks() {
    // Given
    String html =
        """
        <title>Marmara SpikeLigue</title>
        <a href="CompetitionMatches.aspx?ID=901&PID=902">Regular</a>
        <a href="CompetitionMatches.aspx?ID=901&PID=904">Playoffs</a>
        <a href="CompetitionMatches.aspx?ID=901&PID=905">Final</a>
        <a href="CompetitionMatches.aspx?ID=999&PID=999">Other competition</a>
        """;
    // When
    List<LnvDiscovery.Phase> phases =
        new LnvDiscovery().root(LnvPage.parse(bytes(html), CALENDAR), CALENDAR, "901").phases();

    // Then
    assertThat(phases)
        .extracting(LnvDiscovery.Phase::url)
        .extracting(URI::toString)
        .containsExactly(
            "https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902",
            "https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=904",
            "https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=905");
  }

  @Test
  @DisplayName("Arbitrary successful HTML is refused even with the admitted match context")
  void rejectsUnavailableDetail() {
    // Given
    LnvDetailParser parser = new LnvDetailParser();
    URI detail = URI.create("https://lnv-web.dataproject.com/MatchStatistics.aspx?mID=990&ID=901");
    byte[] html = bytes("<h1>Error</h1>");

    // When / Then
    assertThatThrownBy(() -> parser.inspect(LnvPage.parse(html, detail)))
        .isInstanceOf(LnvAcquisitionException.class);
  }

  @ParameterizedTest
  @CsvSource({"17/10/2026 - 23:30, 2026-10-18", "30/06/2027 - 23:30, 2027-07-01"})
  @DisplayName("Season evidence uses the native date while match facts use the Paris date")
  void parsesCalendar(String schedule, LocalDate parisDate) throws Exception {
    // Given
    byte[] html = bytes(calendarHtml().replace("17/10/2026 - 23:30", schedule));

    // When
    LnvCalendarParser.Read read = calendarParser(html).parse("901", "902", "903", "2026/2027");

    // Then
    assertThat(read.calendar().matches()).hasSize(1);
    SportingObservation.Match match = read.calendar().matches().getFirst();
    assertThat(match.nativeMatchReference()).isEqualTo("990");
    assertThat(match.home().nativeTeamReference()).isEqualTo("001");
    assertThat(match.home().clubReference()).isNull();
    assertThat(match.facts().localDate().get()).isEqualTo(parisDate);
    assertThat(match.facts().localTime().get()).isEqualTo("01:30");
    assertThat(read.calendar().complete()).isTrue();
  }

  @Test
  @DisplayName("Broken standings are refused instead of inventing an unpublished table")
  void rejectsBrokenStandings() {
    // Given
    byte[] html = bytes("<h1>Error</h1>");
    LnvStandingsParser parser = new LnvStandingsParser();

    // When / Then
    assertThatThrownBy(() -> parser.parse(LnvPage.parse(html, CALENDAR), "903"))
        .isInstanceOf(LnvAcquisitionException.class);
  }

  private LnvCalendarParser calendarParser(byte[] bytes) {
    Document page = LnvPage.parse(bytes, CALENDAR);
    return new LnvCalendarParser(
        page, CALENDAR, ProviderReadAttempt.capture(() -> LnvPage.seasonHeading(page)));
  }

  /**
   * Encodes a synthetic native HTML fixture as UTF-8.
   *
   * @param html synthetic native fragment
   * @return provider encoding without stored raw payloads
   */
  private byte[] bytes(String html) {
    return html.getBytes(StandardCharsets.UTF_8);
  }
}
