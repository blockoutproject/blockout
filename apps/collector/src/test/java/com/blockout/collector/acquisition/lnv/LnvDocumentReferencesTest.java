package com.blockout.collector.acquisition.lnv;

import static com.blockout.collector.acquisition.lnv.LnvDocumentFixture.ASSOCIATIONS;
import static com.blockout.collector.acquisition.lnv.LnvDocumentFixture.MATCH_PAGE;
import static com.blockout.collector.acquisition.lnv.LnvDocumentFixture.documentTabs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.blockout.collector.acquisition.application.LnvAcquisition.DocumentTab;
import com.blockout.collector.acquisition.application.SportingObservation;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.apache.hc.core5.http.NameValuePair;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.parser.Parser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Synthetic published postback state exercises the provider-shape boundary without network I/O. */
@DisplayName("LNV document form state qualification")
class LnvDocumentReferencesTest {
  @ParameterizedTest
  @ValueSource(
      strings = {
        "<p>Fichier non disponible</p>",
        "<div id=x_DIVNoDataAvailableScoresheet><span id=x_LBL_DataNotAvailableScoresheet>Broken page</span></div>",
        "<span id=x_LBL_DataNotAvailableScoresheet>Fichier non disponible</span>"
      })
  @DisplayName("Unqualified text cannot establish normal document unavailability")
  void rejectsUnqualifiedFileAbsence(String html) {
    // Given
    Document document = LnvPage.parse(html.getBytes(StandardCharsets.UTF_8), MATCH_PAGE);

    // When
    boolean unavailable = new LnvDocumentReferences().unavailableFile(document);

    // Then
    assertThat(unavailable).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"[]", "null", "true", "42", "\"opaque\""})
  @DisplayName("Rejects non-object client state as an acquisition refusal")
  void rejectsNonObjectClientState(String state) {
    // Given
    Document document = documentTabs();
    document.getElementById("NativeTabs_State").attr("value", state);
    LnvDocumentReferences references = new LnvDocumentReferences();

    // When / Then
    assertThatThrownBy(() -> references.form(document, MATCH_PAGE, DocumentTab.SCORESHEET))
        .isInstanceOf(LnvAcquisitionException.class);
  }

  @Test
  @DisplayName("A document postback selects controls without changing the shared match page")
  void preservesSubmittedFormControls() {
    // Given
    Document document = documentTabs();

    // When
    LnvDocumentReferences.Form form =
        new LnvDocumentReferences().form(document, MATCH_PAGE, DocumentTab.SCORESHEET);

    // Then
    assertThat(form.fields())
        .extracting(NameValuePair::getName, NameValuePair::getValue)
        .contains(
            tuple("__VIEWSTATE", "synthetic-state"),
            tuple("language", "fr"),
            tuple("confirmed", "yes"))
        .containsSubsequence(tuple("filter", "first"), tuple("filter", "second"));
    assertThat(form.fields())
        .extracting(NameValuePair::getName)
        .doesNotContain(
            "disabled-state",
            "unchecked",
            "previous-image",
            "next-image",
            "image-button",
            "reset-button",
            "submit-button",
            "button-state");
    assertThat(document.select("input[type=submit], input[type=image], input[type=reset], button"))
        .extracting(element -> element.attr("name"))
        .containsExactly(
            "previous-image", "next-image", "image-button", "reset-button", "submit-button");
  }

  @ParameterizedTest
  @ValueSource(strings = {"MatchStatistics.aspx?mID=990&ID=901", "?mID=990&ID=901", ""})
  @DisplayName("The actual tab order and hidden state determine the document form request")
  void resolvesPublishedDocumentForm(String action) {
    // Given
    Document document = documentTabs();
    document.selectFirst("form").attr("action", action);
    LnvDocumentReferences references = new LnvDocumentReferences();

    // When
    LnvDocumentReferences.Form scoresheet =
        references.form(document, MATCH_PAGE, DocumentTab.SCORESHEET);
    LnvDocumentReferences.Form statistics =
        references.form(document, MATCH_PAGE, DocumentTab.DATA_VOLLEY);

    // Then
    assertPostback(scoresheet, "0");
    assertPostback(statistics, "2");
    assertThat(document.getElementById("NativeTabs_State").val())
        .isEqualTo("{\"selectedIndexes\":[\"1\"]}");
  }

  private static void assertPostback(LnvDocumentReferences.Form form, String index) {
    assertThat(form.action()).isEqualTo(MATCH_PAGE);
    assertThat(form.fields())
        .extracting(NameValuePair::getName, NameValuePair::getValue)
        .contains(
            tuple("__VIEWSTATE", "synthetic-state"),
            tuple("__EVENTVALIDATION", "synthetic-validation"),
            tuple("__EVENTTARGET", "actual$Control"));
    assertThat(form.fields())
        .filteredOn(field -> field.getName().equals("Native$Tabs$State"))
        .extracting(NameValuePair::getValue)
        .containsExactly("{\"selectedIndexes\":[\"" + index + "\"]}");
    assertThat(form.fields())
        .filteredOn(field -> field.getName().equals("__EVENTARGUMENT"))
        .singleElement()
        .satisfies(field -> assertThat(field.getValue()).contains("\"index\":\"" + index + "\""));
  }

  @Test
  @DisplayName("Reads the exact published PDF link")
  void readsPublishedPdf() {
    // Given
    byte[] html =
        "<iframe src='https://documents.example.invalid/qualified.pdf'></iframe>"
            .getBytes(StandardCharsets.UTF_8);

    // When
    URI pdf = new LnvDocumentReferences().publishedPdf(LnvPage.parse(html, MATCH_PAGE));

    // Then
    assertThat(pdf).isEqualTo(URI.create("https://documents.example.invalid/qualified.pdf"));
  }

  @Test
  @DisplayName("Reads a document code from exact verified season and team associations")
  void qualifiesDocumentCode() {
    // Given
    Document index = Jsoup.parse(documentIndex(1), "", Parser.xmlParser());

    // When
    SportingObservation.InformationSheet sheet =
        new LnvDocumentReferences()
            .informationSheet(
                index,
                "2026/2027",
                "901",
                "LAM",
                "001",
                "002",
                LocalDate.of(2026, 10, 17),
                ASSOCIATIONS);

    // Then
    assertThat(sheet)
        .isEqualTo(new SportingObservation.InformationSheet("2026/2027", "AALNV", "00AA"));
  }

  @ParameterizedTest
  @CsvSource({"2025/2026, 901", "2026/2027, 902", "2026/2028, 901"})
  @DisplayName(
      "An exact participant and date match still requires the verified season and championship")
  void rejectsForeignAssociation(String season, String championship) {
    // Given
    Document index = Jsoup.parse(documentIndex(1), "", Parser.xmlParser());

    // When
    SportingObservation.InformationSheet sheet =
        new LnvDocumentReferences()
            .informationSheet(
                index,
                season,
                championship,
                "LAM",
                "001",
                "002",
                LocalDate.of(2026, 10, 17),
                ASSOCIATIONS);

    // Then
    assertThat(sheet).isNull();
  }

  @Test
  @DisplayName("Refuses an ambiguous repeated document match")
  void rejectsDuplicateDocumentMatch() {
    // Given
    Document index = Jsoup.parse(documentIndex(2), "", Parser.xmlParser());

    // When
    SportingObservation.InformationSheet sheet =
        new LnvDocumentReferences()
            .informationSheet(
                index,
                "2026/2027",
                "901",
                "LAM",
                "001",
                "002",
                LocalDate.of(2026, 10, 17),
                ASSOCIATIONS);

    // Then
    assertThat(sheet).isNull();
  }

  @Test
  @DisplayName("An XML index cannot supply a document code for another championship")
  void rejectsForeignIndexChampionship() {
    // Given
    Document index =
        Jsoup.parse(
            documentIndex(1).replace("CodeCompetition=\"LAM\"", "CodeCompetition=\"LAF\""),
            "",
            Parser.xmlParser());
    LnvDocumentReferences references = new LnvDocumentReferences();

    // When / Then
    assertThatThrownBy(
            () ->
                references.informationSheet(
                    index,
                    "2026/2027",
                    "901",
                    "LAM",
                    "001",
                    "002",
                    LocalDate.of(2026, 10, 17),
                    ASSOCIATIONS))
        .isInstanceOf(LnvAcquisitionException.class);
  }

  @ParameterizedTest
  @CsvSource({"true, unknown", "false, 002"})
  @DisplayName("A match without an exact association does not qualify unrelated index content")
  void omitsUnassociatedDocument(boolean dated, String away) {
    // Given
    Document index = Jsoup.parse("<Unexpected/>", "", Parser.xmlParser());
    LocalDate date = dated ? LocalDate.of(2026, 10, 17) : null;

    // When
    SportingObservation.InformationSheet sheet =
        new LnvDocumentReferences()
            .informationSheet(index, "2026/2027", "901", "LAM", "001", away, date, ASSOCIATIONS);

    // Then
    assertThat(sheet).isNull();
  }

  /**
   * Builds one explicit native document entry, repeated only for the ambiguity scenario.
   *
   * @param occurrences number of published entries with the same identifying facts
   * @return synthetic XML without parser actions or installed doubles
   */
  private static String documentIndex(int occurrences) {
    String match =
        """
        <Match><CodeMatch>00AA</CodeMatch><EquipeDomicile>HOME XML</EquipeDomicile>
        <EquipeExterieur>AWAY XML</EquipeExterieur><Date>17-10-2026</Date><Score>0-3</Score></Match>
        """;
    return "<Calendrier><Competition CodeCompetition=\"LAM\"><Journee>"
        + match.repeat(occurrences)
        + "</Journee></Competition></Calendrier>";
  }
}
