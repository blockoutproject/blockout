package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
import com.blockout.collector.acquisition.application.SportingObservation.Facts;
import com.blockout.collector.acquisition.application.SportingObservation.InformationSheet;
import com.blockout.collector.acquisition.application.SportingObservation.Match;
import com.blockout.collector.acquisition.application.SportingObservation.Result;
import com.blockout.collector.acquisition.application.SportingObservation.SetScore;
import com.blockout.collector.acquisition.ffvb.FfvbFacts.Row;
import com.blockout.collector.generated.ingestion.model.ContextSlotKindEnum;
import com.blockout.collector.generated.ingestion.model.ResultStateEnum;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openapitools.jackson.nullable.JsonNullable;

@DisplayName("FFVB match attribution and official facts")
class FfvbFactsTest {
  private static final String HTML = FfvbCalendarFixture.fixtures("M01");
  private static final String SCORE_CELLS = "<td>3</td><td>0</td><td>25-20,25-19,25-21</td>";
  private static final String TRAILING_CELLS = "<td></td><td></td><td></td>";
  private static final String EMPTY_SCORE = "<td colspan=3></td>" + TRAILING_CELLS;
  private static final String NO_CODE =
      HTML.replace("<input type=hidden name=id_club value=001>", "");
  private static final String SHEET =
      "/ffvbapp/resu/ffvolley_fdme.php?codent=TEST&saison=2026%2F2027&codmatch=M01";

  @ParameterizedTest
  @ValueSource(strings = {SCORE_CELLS, "<td colspan=2></td><td>Salle 2</td>"})
  @DisplayName("The scoped export supplies missing club codes, results and set points")
  void readsMissingIdentity(String scoreCells) {
    // Given
    Row row =
        read(
            NO_CODE
                .replace(SCORE_CELLS, scoreCells)
                .replace("Home", "Équipe")
                .replace("25-", "25:"));
    String csv = export("M01").replace("Home", "Équipe");

    // When
    Calendar calendar = calendar(parse(csv), row);

    // Then
    assertThat(row.needsExport()).isTrue();
    assertThat(calendar.acquisitionSuccessful()).isTrue();
    Match match = calendar.matches().getFirst();
    assertThat(match.home().sourceName()).isEqualTo("Équipe");
    assertThat(match.home().clubReference()).isEqualTo("001");
    assertThat(match.away().clubReference()).isEqualTo("002");
    assertThat(match.facts().venueName()).isEqualTo(JsonNullable.of("Gym; Est"));
    assertThat(match.facts().result().get())
        .isEqualTo(new Result(ResultStateEnum.FINAL, 3, 0, null));
    assertThat(match.facts().sets().get())
        .containsExactly(new SetScore(25, 20), new SetScore(25, 19), new SetScore(25, 21));
  }

  @ParameterizedTest
  @CsvSource({"002,003", "Home,Away", "3/0,2/1"})
  @DisplayName(
      "Conflicting current evidence excludes the match and preserves independent neighbors")
  void rejectsConflicts(String from, String to) {
    // Given
    Row row = read(NO_CODE);
    Row neighbor = read(HTML.replace("M01", "M02"));
    FfvbExport export = parse(export("M01").replace(from, to));

    // When
    Calendar calendar = calendar(export, row, neighbor);

    // Then
    assertThat(calendar.complete()).isFalse();
    assertThat(calendar.matches()).extracting(Match::nativeMatchReference).containsExactly("M02");
    assertThat(calendar.failures())
        .singleElement()
        .satisfies(failure -> assertThat(failure.sourceReference()).isEqualTo("M01"));
  }

  @Test
  @DisplayName("A missing or contradictory export row cannot establish coverage")
  void isolatesUnresolvedReferences() {
    // Given
    String csv = export("M01", "M01", "M02", "M02").replaceFirst(";001;", ";009;");
    Row first = read(NO_CODE);
    Row second = read(NO_CODE.replace("M01", "M02"));
    Row third = read(NO_CODE.replace("M01", "M03"));

    // When
    Calendar calendar = calendar(parse(csv), first, second, third);

    // Then
    assertThat(calendar.complete()).isFalse();
    assertThat(calendar.matches()).extracting(Match::nativeMatchReference).containsExactly("M02");
    assertThat(calendar.failures())
        .extracting(failure -> failure.sourceReference())
        .containsExactly("M01", "M03");
  }

  @Test
  @DisplayName("An incomplete export cannot turn blank or truncated club identities into a match")
  void rejectsUnprovenClubCodes() {
    // Given
    String csv =
        export("M01", "M02").replace("M01;2026-12-20;14:30;001;", "M01;2026-12-20;14:30; ;");
    FfvbExport partial = parse(csv.substring(0, csv.lastIndexOf(";002;")));

    // When
    Calendar calendar = calendar(partial, read(NO_CODE), read(NO_CODE.replace("M01", "M02")));

    // Then
    assertThat(calendar.complete()).isFalse();
    assertThat(calendar.matches()).isEmpty();
    assertThat(calendar.failures()).hasSize(2);
  }

  @ParameterizedTest
  @ValueSource(strings = {SCORE_CELLS, "<td colspan=2></td><td>25-20,25-19,25-21</td>"})
  @DisplayName(
      "Conflicting point details leave the agreed result intact and the points unconfirmed")
  void rejectsConflictingPoints(String scoreCells) {
    // Given
    Row row = read(NO_CODE.replace(SCORE_CELLS, scoreCells));
    FfvbExport export = parse(export("M01").replace("25-19", "25-18"));

    // When
    Calendar calendar = calendar(export, row);

    // Then
    assertThat(calendar.complete()).isTrue();
    assertThat(calendar.acquisitionSuccessful()).isFalse();
    Facts facts = calendar.matches().getFirst().facts();
    assertThat(facts.result().get()).isEqualTo(new Result(ResultStateEnum.FINAL, 3, 0, null));
    assertThat(facts.sets()).isNull();
  }

  @Test
  @DisplayName("An export without points cannot erase a verified total or invent set details")
  void preservesMissingPoints() {
    // Given
    String points = "25-20,25-19,25-21";
    Row row = read(HTML.replace(points, ""));
    FfvbExport export = parse(export("M01").replace(points, ""));

    // When
    Calendar calendar = calendar(export, row);

    // Then
    assertThat(row.needsExport()).isFalse();
    assertThat(row.needsPoints()).isTrue();
    assertThat(calendar.acquisitionSuccessful()).isTrue();
    Facts facts = calendar.matches().getFirst().facts();
    assertThat(facts.result().get()).isEqualTo(new Result(ResultStateEnum.FINAL, 3, 0, null));
    assertThat(facts.sets()).isNull();
  }

  @ParameterizedTest
  @CsvSource({"EQA_no,EQB_no", "TEST,OTHER"})
  @DisplayName("Unqualified columns and foreign organizers invalidate the export")
  void rejectsUnqualifiedExport(String from, String to) {
    // Given
    String csv = export("M01").replace(from, to);

    // When / Then
    assertThatThrownBy(() -> parse(csv)).isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("Context slots never create participants")
  void isolatesSlots() {
    // Given
    Row bye = read(NO_CODE.replace("Home", "xxxxx").replace(SCORE_CELLS, EMPTY_SCORE));
    Row pending = read(NO_CODE.replace("M01", "M02").replace("Home", "A déterminer"));

    // When
    Calendar calendar = calendar(null, bye, pending);

    // Then
    assertThat(bye.needsExport()).isFalse();
    assertThat(pending.needsExport()).isFalse();
    assertThat(calendar.matches()).isEmpty();
    assertThat(calendar.contextSlots())
        .extracting(slot -> slot.kind())
        .containsExactly(ContextSlotKindEnum.BYE, ContextSlotKindEnum.UNDETERMINED_QUALIFIER);
    assertThat(calendar.failures()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "<td colspan=2></td><td></td>",
        EMPTY_SCORE,
        "<form></form><td colspan=2></td><td>Gymnase annexe</td>" + TRAILING_CELLS
      })
  @DisplayName("Merged empty score cells and unknown dates and times stay unknown")
  void preservesUnknowns(String scoreCells) {
    // Given
    Row row =
        read(
            HTML.replace(SCORE_CELLS, scoreCells)
                .replace("20/12/26", "0000-00-00")
                .replace("14:30", "00:00"));

    // When
    Calendar calendar = calendar(null, row);

    // Then
    assertThat(calendar.acquisitionSuccessful()).isTrue();
    Facts facts = calendar.matches().getFirst().facts();
    assertThat(facts.localDate()).isEqualTo(JsonNullable.of(null));
    assertThat(facts.localTime()).isEqualTo(JsonNullable.of(null));
    assertThat(facts.result()).isNull();
    assertThat(facts.sets()).isNull();
  }

  @Test
  @DisplayName("A nonempty cell spanning the total and points cannot stand for a missing result")
  void rejectsAmbiguousMergedScore() {
    // Given
    Row row = read(HTML.replace(SCORE_CELLS, "<td colspan=3>3/0</td>" + TRAILING_CELLS));

    // When
    Calendar calendar = calendar(null, row);

    // Then
    assertThat(calendar.complete()).isFalse();
    assertThat(calendar.matches()).isEmpty();
    assertThat(calendar.failures()).hasSize(1);
  }

  @Test
  @DisplayName(
      "Malformed set points preserve the result, calendar coverage and document provenance")
  void preservesIndependentProposals() {
    // Given
    Row row =
        read(
            HTML.replace("25-20", "?")
                .replace("25-21", "25-21<form method=post action='" + SHEET + "'></form>"));

    // When
    Calendar calendar = calendar(null, row);

    // Then
    assertThat(calendar.complete()).isTrue();
    assertThat(calendar.acquisitionSuccessful()).isFalse();
    Facts facts = calendar.matches().getFirst().facts();
    assertThat(facts.result().get()).isEqualTo(new Result(ResultStateEnum.FINAL, 3, 0, null));
    assertThat(facts.sets()).isNull();
    assertThat(facts.localDate()).isEqualTo(JsonNullable.of(LocalDate.of(2026, 12, 20)));
    assertThat(facts.localTime()).isEqualTo(JsonNullable.of("14:30"));
    assertThat(facts.timeZone()).isEqualTo("Europe/Paris");
    assertThat(facts.scoresheetUrl().get())
        .isEqualTo(URI.create("https://www.ffvbbeach.org" + SHEET));
    assertThat(facts.informationSheet().get())
        .isEqualTo(new InformationSheet("2026/2027", "TEST", "M01"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"?wrong", "&codmatch=M01", "&extra=1"})
  @DisplayName(
      "Only the separately attributable information sheet survives a wrong scoresheet query")
  void omitsAmbiguousDocument(String suffix) {
    // Given
    String documents =
        """
        <form method=post action='%s'></form>
        <form method=post action='/ffvbapp/adressier/fiche_match_ffvb.php'>
          <input name=wss_saison value='2026/2027'><input name=codent value=TEST>
          <input name=codmatch value=M01>
        </form>
        """
            .formatted(SHEET + suffix);
    Row row = read(HTML.replace("25-21", "25-21" + documents));

    // When
    Facts facts = calendar(null, row).matches().getFirst().facts();

    // Then
    assertThat(facts.scoresheetUrl()).isNull();
    assertThat(facts.informationSheet().get())
        .isEqualTo(new InformationSheet("2026/2027", "TEST", "M01"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"F/P", "P", "3/F", "F/F", "2/P"})
  @DisplayName("Administrative results stay final without inventing a numeric outcome")
  void preservesNotation(String notation) {
    // Given
    Row row = read(HTML.replace("<td>3</td><td>0</td>", "<td colspan=2>" + notation + "</td>"));

    // When
    Facts facts = calendar(null, row).matches().getFirst().facts();

    // Then
    assertThat(facts.result().get())
        .isEqualTo(new Result(ResultStateEnum.FINAL, null, null, notation));
    assertThat(facts.sets().get()).hasSize(3);
  }

  @Test
  @DisplayName(
      "Bad dates, times and unknown verdicts never propose clearing previously accepted values")
  void omitsMalformedFacts() {
    // Given
    Row row =
        read(
            HTML.replace("20/12/26", "31/02/26")
                .replace("14:30", "24:10")
                .replace("<td>0</td>", "<td>X</td>"));

    // When
    Calendar calendar = calendar(null, row);

    // Then
    assertThat(calendar.complete()).isFalse();
    assertThat(calendar.failures()).hasSize(3);
    assertThat(calendar.failures().getLast().unknownNotation().getValue()).isEqualTo("3/X");
    Facts facts = calendar.matches().getFirst().facts();
    assertThat(facts.localDate()).isNull();
    assertThat(facts.localTime()).isNull();
    assertThat(facts.result()).isNull();
  }

  @Test
  @DisplayName("An archived season resolves two-digit years across the century boundary")
  void resolvesHistoricalDates() {
    // Given
    Element row = Jsoup.parse(HTML.replace("20/12/26", "20/12/99")).select("tr").last();

    // When
    Calendar calendar = calendar(null, FfvbFacts.read(row, "Journée 01", "1999/2000", "TEST"));

    // Then
    assertThat(calendar.matches().getFirst().facts().localDate().get())
        .isEqualTo(LocalDate.of(1999, 12, 20));
  }

  @Test
  @DisplayName("An export naming two teams in a pending slot cannot authorize withdrawals")
  void withholdsDisputedSlot() {
    // Given
    Row pending = read(NO_CODE.replace("Home", "A déterminer").replace("25-20,25-19,25-21", ""));
    Row neighbor = read(NO_CODE.replace("M01", "M02"));

    // When
    Calendar calendar = calendar(parse(export("M01", "M02")), pending, neighbor);

    // Then
    assertThat(pending.needsPoints()).isFalse();
    assertThat(calendar.complete()).isFalse();
    assertThat(calendar.matches()).extracting(Match::nativeMatchReference).containsExactly("M02");
    assertThat(calendar.contextSlots()).isEmpty();
    assertThat(calendar.failures())
        .singleElement()
        .satisfies(failure -> assertThat(failure.sourceReference()).isEqualTo("M01"));
  }

  @Test
  @DisplayName("An export can fill a conventional unknown time without changing the agreed day")
  void fillsUnknownTime() {
    // Given
    Row row = read(NO_CODE.replace("14:30", "00:00"));

    // When
    Calendar calendar = calendar(parse(export("M01")), row);

    // Then
    assertThat(calendar.acquisitionSuccessful()).isTrue();
    assertThat(calendar.matches().getFirst().facts().localTime())
        .isEqualTo(JsonNullable.of("14:30"));
  }

  @ParameterizedTest
  @CsvSource({
    "Journée 01, 02, false",
    "Journée 01, 1, true",
    "Tour 01, 02, true",
    "Journée retour, 02, true",
    "Journée 01, '', true"
  })
  @DisplayName("Only two explicit numeric matchdays can contradict an otherwise matched export")
  void checksComparableMatchdays(String heading, String day, boolean compatible) {
    // Given
    Element fixture = Jsoup.parse(NO_CODE).select("tr").last();
    Row row = FfvbFacts.read(fixture, heading, "2026/2027", "TEST");
    Row neighbor = read(HTML.replace("M01", "M02"));
    FfvbExport export = parse(export("M01").replace(";01;", ";" + day + ";"));

    // When
    Calendar calendar = calendar(export, row, neighbor);

    // Then
    assertThat(calendar.complete()).isEqualTo(compatible);
    assertThat(calendar.matches())
        .extracting(Match::nativeMatchReference)
        .containsExactlyElementsOf(compatible ? List.of("M01", "M02") : List.of("M02"));
  }

  @Test
  @DisplayName("A conventional zero date can be completed by an already required agreeing export")
  void fillsUnknownDate() {
    // Given
    Row row = read(NO_CODE.replace("20/12/26", "0000-00-00"));

    // When
    Calendar calendar = calendar(parse(export("M01")), row);

    // Then
    assertThat(calendar.acquisitionSuccessful()).isTrue();
    assertThat(calendar.matches().getFirst().facts().localDate())
        .isEqualTo(JsonNullable.of(LocalDate.of(2026, 12, 20)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "0000-00-00"})
  @DisplayName("An unknown day needs no export and cannot be supplied by a conflicting start time")
  void requiresCompatibleTimeForDay(String day) {
    // Given
    Row row = read(HTML.replace("20/12/26", day));
    FfvbExport differentTime = parse(export("M01").replace("14:30", "15:30"));

    // When
    Calendar unknown = calendar(null, row);
    Calendar conflict = calendar(differentTime, row);

    // Then
    assertThat(row.needsExport()).isFalse();
    assertThat(unknown.acquisitionSuccessful()).isTrue();
    assertThat(unknown.matches().getFirst().facts().localDate()).isEqualTo(JsonNullable.of(null));
    assertThat(conflict.acquisitionSuccessful()).isFalse();
    assertThat(conflict.matches().getFirst().facts().localDate()).isNull();
    assertThat(conflict.matches().getFirst().facts().result().get().homeSets()).isEqualTo(3);
  }

  @Test
  @DisplayName("A rescheduled export cannot supply a start time on the original day")
  void avoidsMixingSchedules() {
    // Given
    Row row = read(NO_CODE.replace("14:30", ""));
    FfvbExport csv = parse(export("M01").replace("2026-12-20", "2026-12-21"));

    // When
    Calendar calendar = calendar(csv, row);

    // Then
    assertThat(calendar.acquisitionSuccessful()).isFalse();
    Facts facts = calendar.matches().getFirst().facts();
    assertThat(facts.localDate()).isNull();
    assertThat(facts.localTime()).isNull();
    assertThat(facts.result().get().homeSets()).isEqualTo(3);
  }

  private static Row read(String html) {
    Element row = Jsoup.parse(html, "https://www.ffvbbeach.org/").select("tr").last();
    return FfvbFacts.read(row, "Journée 01", "2026/2027", "TEST");
  }

  private static Calendar calendar(FfvbExport export, Row... rows) {
    return FfvbFacts.calendar(List.of(rows), export, List.of());
  }

  private static String export(String... references) {
    return new String(FfvbCalendarFixture.export("TEST", references), FfvbPage.CHARSET);
  }

  private static FfvbExport parse(String csv) {
    return FfvbExport.read(csv.getBytes(FfvbPage.CHARSET), "TEST", Set.of("M01", "M02", "M03"));
  }
}
