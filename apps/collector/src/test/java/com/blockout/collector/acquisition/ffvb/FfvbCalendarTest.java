package com.blockout.collector.acquisition.ffvb;

import static com.blockout.collector.acquisition.ffvb.FfvbCalendarFixture.export;
import static com.blockout.collector.acquisition.ffvb.FfvbCalendarFixture.fixtures;
import static com.blockout.collector.acquisition.ffvb.FfvbCalendarFixture.group;
import static com.blockout.collector.acquisition.ffvb.FfvbCalendarFixture.marker;
import static com.blockout.collector.acquisition.ffvb.FfvbCalendarFixture.standings;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
import com.blockout.collector.acquisition.application.SportingObservation.Match;
import com.blockout.collector.acquisition.application.SportingObservation.Standing;
import com.blockout.collector.acquisition.application.SportingObservation.Standings;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.StandingsPublicationStateEnum;
import java.net.URI;
import java.util.List;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("FFVB complete page attribution")
class FfvbCalendarTest {
  private static final String BASE =
      "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?saison=2026/2027&codent=TEST&calend=COMPLET&";
  private static final URI ROUND = URI.create(BASE + "division=DIV&tour=01");
  private static final URI SINGLE = URI.create(BASE + "poule=AX");

  @Test
  @DisplayName("Reused group and match codes in two rounds stay bound to the exact round")
  void separatesRepeatedReferences() {
    // Given
    Target first = pool("AX");
    Target second =
        first.toBuilder()
            .tourReference("02")
            .url(URI.create(BASE + "division=DIV&tour=02"))
            .build();
    FfvbCalendar earlier = page(first.url(), group("AX", "M001"));
    FfvbCalendar later = page(second.url(), group("AX", "M001").replace("value=001", "value=007"));

    // When / Then
    assertThat(earlier.fixtures(first).calendar(null).matches().getFirst().home().clubReference())
        .isEqualTo("001");
    assertThat(later.fixtures(second).calendar(null).matches().getFirst().home().clubReference())
        .isEqualTo("007");
    assertThatThrownBy(() -> earlier.fixtures(second).calendar(null))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThatThrownBy(() -> later.standings(first)).isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("Blank and conventional unknown schedules give identical comparison evidence")
  void normalizesUnknownSchedules() {
    // Given
    String html = group("AX", "M001");
    FfvbCalendar blank = page(SINGLE, html.replace("20/12/26", "").replace("14:30", ""));
    FfvbCalendar zero =
        page(ROUND, html.replace("20/12/26", "0000-00-00").replace("14:30", "00:00"));

    // When / Then
    assertThat(blank.fixtures(single())).isEqualTo(zero.fixtures(pool("AX")));
  }

  @Test
  @DisplayName("An explicit unit span never hides the second fixture or its export requirement")
  void accountsForUnitSpans() {
    // Given
    String second =
        fixtures("M002").replace("Journée 01", "Journée 02").replace("name=id_club", "name=other");
    String html = group("AX", "M001") + second;
    FfvbCalendar plain = page(SINGLE, html);
    FfvbCalendar spanned = page(SINGLE, html.replace("pt>M002", "pt colspan=1>M002"));
    Target target = single();

    // When / Then
    assertThat(spanned.fixtures(target).needsExport()).isTrue();
    assertThat(spanned.fixtures(target)).isEqualTo(plain.fixtures(target));
    assertThat(spanned.fixtures(target).calendar(null).complete()).isFalse();
    assertThat(spanned.standings(target)).isEqualTo(plain.standings(target));
  }

  @ParameterizedTest
  @ValueSource(strings = {"<td colspan=2>M002</td>", "<th>M002</th>"})
  @DisplayName("A truncated fixture prevents withdrawals while its neighbor and table stay usable")
  void retainsUnresolvedRows(String reference) {
    // Given
    String html =
        group("AX", "M001")
            + "<table><tr><td>Journée 02</td></tr><tr><td colspan=12>Note</td></tr>"
            + "<tr>"
            + reference
            + "<td>20/12/26</td></tr></table>";
    FfvbCalendar page = page(SINGLE, html);

    // When
    Calendar calendar = page.fixtures(single()).calendar(null);

    // Then
    assertThat(calendar.complete()).isFalse();
    assertThat(calendar.failures())
        .extracting(failure -> failure.sourceReference())
        .containsExactly("M002");
    assertThat(calendar.matches()).extracting(Match::nativeMatchReference).containsExactly("M001");
    assertThat(page.standings(single()).rows()).hasSize(2);
  }

  @Test
  @DisplayName("A match on two different days is isolated before requesting an export")
  void isolatesConflictingMatchdays() {
    // Given
    String disputed = fixtures("M001").replace("name=id_club", "name=other");
    String html =
        marker("AX")
            + disputed
            + disputed.replace("Journée 01", "Journée 02")
            + fixtures("M002").replace("Journée 01", "Journée 03");
    FfvbCalendar page = page(ROUND, html);

    // When
    Calendar calendar = page.fixtures(pool("AX")).calendar(null);

    // Then
    assertThat(page.fixtures(pool("AX")).needsExport()).isFalse();
    assertThat(calendar.complete()).isFalse();
    assertThat(calendar.matches()).extracting(Match::nativeMatchReference).containsExactly("M002");
    assertThat(calendar.failures())
        .extracting(failure -> failure.sourceReference())
        .containsExactly("M001");
  }

  @Test
  @DisplayName("Identical repeats count once and a later repeat cannot settle a club conflict")
  void isolatesRepeatedReferences() {
    // Given
    String first = fixtures("M001");
    String conflict = first.replace("value=001", "value=008");
    String second = fixtures("M002");
    FfvbCalendar page = page(SINGLE, marker("AX") + first + conflict + first + second + second);

    // When
    Calendar calendar = page.fixtures(single()).calendar(null);

    // Then
    assertThat(calendar.complete()).isFalse();
    assertThat(calendar.matches()).extracting(Match::nativeMatchReference).containsExactly("M002");
    assertThat(calendar.failures())
        .extracting(failure -> failure.sourceReference())
        .containsExactly("M001");
  }

  @Test
  @DisplayName("A missing set breakdown leaves the HTML calendar complete and usable")
  void distinguishesMissingPointsFromAnIdentityCheck() {
    // Given
    FfvbCalendar page =
        page(SINGLE, marker("AX") + fixtures("M001").replace("25-20,25-19,25-21", ""));

    // When / Then
    assertThat(page.fixtures(single()).needsExport()).isFalse();
    Target points = single().toBuilder().pointsFollowUp(true).build();
    assertThat(page.fixtures(points).needsExport()).isFalse();
    Calendar unresolved = page.fixtures(points).calendar(null);
    assertThat(unresolved.complete()).isTrue();
    assertThat(unresolved.acquisitionSuccessful()).isTrue();
    assertThat(unresolved.matches().getFirst().facts().result().get().homeSets()).isEqualTo(3);
  }

  @Test
  @DisplayName("An ambiguous marker interrupts attribution until the next identified pool")
  void isolatesAmbiguousBoundary() {
    // Given
    String ambiguous = marker("BX").replace("</td>", "<input name=poule value=CX></td>");
    FfvbCalendar page =
        page(
            ROUND,
            group("AX", "M001") + ambiguous + standings() + fixtures("M002") + group("DX", "M003"));

    // When / Then
    assertThat(page.fixtures(pool("AX")).calendar(null).matches())
        .extracting(Match::nativeMatchReference)
        .containsExactly("M001");
    assertThatThrownBy(() -> page.fixtures(pool("BX")).calendar(null))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThatThrownBy(() -> page.standings(pool("CX")))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThat(page.fixtures(pool("DX")).calendar(null).matches())
        .extracting(Match::nativeMatchReference)
        .containsExactly("M003");
    assertThatThrownBy(page::groups).isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("A missing group marker never assigns a second table and schedule to a neighbor")
  void rejectsUnmarkedNeighbor() {
    // Given
    FfvbCalendar page = page(ROUND, group("AX", "M001") + standings() + fixtures("M002"));

    // When / Then
    assertThat(page.fixtures(pool("AX")).calendar(null).matches())
        .extracting(Match::nativeMatchReference)
        .containsExactly("M001");
    assertThatThrownBy(() -> page.standings(pool("BX")))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThatThrownBy(page::groups).isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("A restarted schedule without a marker cannot prove complete membership")
  void rejectsUnmarkedRestart() {
    // Given
    FfvbCalendar page = page(ROUND, group("AX", "M001") + fixtures("M002") + group("CX", "M003"));

    // When / Then
    assertThatThrownBy(() -> page.fixtures(pool("AX")).calendar(null))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThat(page.fixtures(pool("CX")).calendar(null).matches())
        .extracting(Match::nativeMatchReference)
        .containsExactly("M003");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " colspan=1", " colspan=2"})
  @DisplayName("An unselected, unsupported group still disqualifies a shared match reference")
  void checksReferencesAcrossTheWholePage(String span) {
    // Given
    String firstDay = group("AX", "M001").replace("name=id_club", "name=other");
    String secondDay = fixtures("M002").replace("Journée 01", "Journée 02");
    String unknown =
        "<table><tr><td class=lienblanc_pt colspan=12>Phase 1</td></tr>"
            + "<tr><td"
            + span
            + ">M001</td><td>20/12/26</td>"
            + "<td></td>".repeat(11)
            + "</tr></table>";
    FfvbCalendar page = page(ROUND, firstDay + secondDay + marker("BX") + unknown);

    // When
    Calendar calendar = page.fixtures(pool("AX")).calendar(null);

    // Then
    assertThat(page.fixtures(pool("AX")).needsExport()).isFalse();
    assertThat(calendar.complete()).isFalse();
    assertThat(calendar.matches()).extracting(Match::nativeMatchReference).containsExactly("M002");
    assertThat(calendar.failures())
        .singleElement()
        .satisfies(failure -> assertThat(failure.sourceReference()).isEqualTo("M001"));
    assertThat(page.standings(pool("AX")).rows()).hasSize(2);
  }

  @ParameterizedTest
  @ValueSource(strings = {"M003", ""})
  @DisplayName(
      "An unassigned export row preserves identified neighbors without establishing coverage")
  void rejectsUnattributedExportRows(String reference) {
    // Given
    FfvbCalendar page =
        page(
            ROUND, group("AX", "M001").replace("name=id_club", "name=other") + group("BX", "M002"));
    FfvbExport csv = page.exportContext().read(export("TEST", "M001", "M002", reference));

    // When
    Calendar calendar = page.fixtures(pool("AX")).calendar(csv);

    // Then
    assertThat(calendar.complete()).isFalse();
    assertThat(calendar.matches()).extracting(Match::nativeMatchReference).containsExactly("M001");
    assertThat(calendar.failures())
        .singleElement()
        .satisfies(
            failure ->
                assertThat(failure.sourceReference())
                    .isEqualTo(reference.isEmpty() ? "row" : reference));
  }

  @Test
  @DisplayName("An auxiliary table before the matchdays does not supply fixtures")
  void ignoresLayoutRows() {
    // Given
    String block =
        "<td>Team</td><td class=lienquestion_pt>Links</td><form></form>"
            + "<td></td><td></td><td></td><td></td>";
    String extra = "<table><tr>" + block.repeat(3) + "</tr></table>";
    FfvbCalendar page = page(SINGLE, marker("AX") + extra + fixtures("M001"));

    // When
    Calendar calendar = page.fixtures(single()).calendar(null);

    // Then
    assertThat(calendar.acquisitionSuccessful()).isTrue();
    assertThat(calendar.matches()).extracting(Match::nativeMatchReference).containsExactly("M001");
  }

  @ParameterizedTest
  @ValueSource(strings = {"<td class=lienquestion_pt>", "<form></form><td>"})
  @DisplayName(
      "An unsupported section is refused before export independently of the official table")
  void preservesTableOnUnsupportedCalendar(String referenceCell) {
    // Given
    String html = group("AX", "M001").replace("Journée", "Phase");
    FfvbCalendar page = page(SINGLE, html.replace("<td class=lienquestion_pt>", referenceCell));

    // When / Then
    assertThatThrownBy(() -> page.fixtures(single()).needsExport())
        .isInstanceOfSatisfying(
            FfvbAcquisitionException.class,
            failure ->
                assertThat(failure.getReasonType())
                    .hasToString("urn:blockout:acquisition:ffvb-unsupported-calendar-format"));
    assertThat(page.standings(single()).rows()).hasSize(2);
  }

  @Test
  @DisplayName("Row forms leave the official order, ranks and statistics intact")
  void preservesOfficialOrder() {
    // Given
    String html =
        """
        <table>
          <tr><td></td><td>Équipe</td><th>Points</th><td>Jou.</td><td></td></tr>
          <tr><td>5.</td><td>Home</td><td>-1</td><td></td><form></form><td></td></tr>
          <tr><td></td><td>Away</td><td></td><td></td><form></form><td></td></tr>
        </table>
        """;
    FfvbCalendar page = page(SINGLE, marker("AX") + html);

    // When
    Standings table = page.standings(single());

    // Then
    assertThat(table.columns()).containsExactly("Points", "Jou.");
    assertThat(table.rows()).extracting(Standing::sourceName).containsExactly("Home", "Away");
    assertThat(table.rows()).extracting(Standing::position).containsExactly(5, null);
    assertThat(table.rows().getFirst().statistics()).containsEntry("Points", "-1");
    assertThat(table.rows().getLast().statistics()).doesNotContainKeys("Points", "Jou.");
  }

  @Test
  @DisplayName("Missing, ambiguous and unreadable tables leave the calendar independently usable")
  void rejectsUnqualifiedTables() {
    // Given
    String truncated = standings().replace("<td>0</td><td>1</td>", "");
    String shifted = standings().replace("<td>0</td>", "<td colspan=2>0</td>");
    String missingCell = standings().replace("Jou.</td>", "Jou.</td><td>G</td>");
    String mergedHeader = standings().replace("<td>Points", "<td colspan=2>Points");
    String malformed = standings().replace(">Away<", "><");
    String conflicting = standings() + standings().replace(">Home<", ">Other<");

    // When / Then
    for (String table :
        new String[] {"", malformed, conflicting, truncated, shifted, missingCell, mergedHeader}) {
      FfvbCalendar page = page(SINGLE, marker("AX") + table + fixtures("M001"));
      assertThatThrownBy(() -> page.standings(single()))
          .isInstanceOf(FfvbAcquisitionException.class);
      assertThat(page.fixtures(single()).calendar(null).complete()).isTrue();
    }
  }

  @Test
  @DisplayName("Only the named empty pool container supplies positive absence evidence")
  void distinguishesAnEmptyPoolFromMissingContent() {
    // Given
    String empty = "<table><tr><td>AX - Pool A</td><td colspan=11></td></tr></table>";
    FfvbCalendar page = page(SINGLE, empty);
    FfvbCalendar unknown = page(SINGLE, empty.replace("AX", "BX"));
    FfvbCalendar unrelated =
        page(SINGLE, empty.replace("</td><td", "</td></tr></table><table><tr><td"));

    // When / Then
    assertThatThrownBy(() -> unrelated.fixtures(single()).calendar(null))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThatThrownBy(() -> unrelated.standings(single()))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThat(page.fixtures(single()).calendar(null).complete()).isTrue();
    assertThat(page.standings(single()).publicationState())
        .isEqualTo(StandingsPublicationStateEnum.NOT_PUBLISHED);
    assertThatThrownBy(() -> unknown.fixtures(single()).calendar(null))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThatThrownBy(() -> unknown.standings(single()))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("An individual link alone cannot qualify an unidentified or filtered response")
  void refusesIncompleteSelections() {
    // Given
    String html = group("AX", "M001");
    FfvbCalendar unmarked = page(SINGLE, fixtures("M001"));

    // When / Then
    assertThatThrownBy(() -> unmarked.fixtures(single()).calendar(null))
        .isInstanceOf(FfvbAcquisitionException.class);
    for (String filter : List.of("journee=01", "jo=2", "club=001", "equipe=Home", "poule=BX")) {
      assertThatThrownBy(() -> page(URI.create(SINGLE + "&" + filter), html))
          .isInstanceOf(FfvbAcquisitionException.class);
    }
  }

  @Test
  @DisplayName("The division remains binding outside a numbered round")
  void refusesUnrelatedDivision() {
    // Given
    URI other = URI.create(BASE + "division=OTHER");
    FfvbCalendar page = page(other, group("AX", "M01"));
    Target target = single().toBuilder().url(other).competitionReference("DIV").build();

    // When / Then
    assertThatThrownBy(() -> page.fixtures(target).calendar(null))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("An explicit competition reference must agree with the admission")
  void refusesAnotherCompetition() {
    // Given
    URI other = URI.create(SINGLE + "&coddiv=OTHER");
    FfvbCalendar page = page(other, group("AX", "M01"));
    Target target = single().toBuilder().url(other).build();

    // When / Then
    assertThatThrownBy(() -> page.fixtures(target).calendar(null))
        .isInstanceOf(FfvbAcquisitionException.class);
    assertThatThrownBy(() -> page.standings(target)).isInstanceOf(FfvbAcquisitionException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"poule", "division", "tour"})
  @DisplayName("An explicit selection for another scope contradicts the admitted calendar")
  void refusesContradictorySelection(String name) {
    // Given
    URI url = name.equals("poule") ? SINGLE : ROUND;
    String html =
        "<select name=" + name + "><option selected value=OTHER></select>" + group("AX", "M1");

    // When / Then
    assertThatThrownBy(() -> page(url, html)).isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("An isolated export field cannot identify a pool on an otherwise unmarked page")
  void rejectsUnboundPoolCode() {
    // Given
    FfvbCalendar page = page(SINGLE, "<input name=cal_codpoule value=AX>" + fixtures("M1"));

    // When / Then
    assertThatThrownBy(() -> page.fixtures(single()).calendar(null))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  private static FfvbCalendar page(URI url, String html) {
    return new FfvbCalendar(Jsoup.parse(html, url.toString()), url);
  }

  private static Target pool(String pool) {
    return Target.builder()
        .provider(CollectionProviderEnum.FFVB)
        .seasonLabel("2026/2027")
        .organizerReference("TEST")
        .competitionReference("DIV")
        .poolReference(pool)
        .groupReference(pool)
        .tourReference("01")
        .url(ROUND)
        .build();
  }

  private static Target single() {
    return pool("AX").toBuilder().url(SINGLE).groupReference(null).tourReference(null).build();
  }
}
