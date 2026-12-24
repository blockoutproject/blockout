package com.blockout.collector.acquisition.lnv;

import static com.blockout.collector.acquisition.lnv.LnvDocumentFixture.ASSOCIATIONS;
import static com.blockout.collector.acquisition.lnv.LnvDocumentFixture.MATCH_PAGE;
import static com.blockout.collector.acquisition.lnv.LnvDocumentFixture.calendarHtml;
import static com.blockout.collector.acquisition.lnv.LnvDocumentFixture.documentTabs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderObservation;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.acquisition.lnv.LnvAcquisition.DocumentTab;
import com.blockout.collector.config.AcquisitionProperties;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.ObservationOutcomeEnum;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.apache.hc.core5.http.message.BasicNameValuePair;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openapitools.jackson.nullable.JsonNullable;

/**
 * Exercises real LNV observation and document-index adaptation with controlled transport and
 * verified associations.
 */
@DisplayName("LNV source observations and passage-local auxiliary indexes")
class LnvObservationReaderTest {
  private static final CollectionBackend.Target DOCUMENT_TARGET =
      CollectionBackend.Target.builder()
          .nativeMatchReference("990")
          .competitionReference("901")
          .build();

  @Test
  @DisplayName("Two tabs on one match form return their own PDF references")
  void keepsDocumentReferencesSeparate() {
    // Given
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    LnvObservationReader reader = documentReader(http);
    LnvAcquisition.Resource resource = reader.fromPage(documentTabs(), MATCH_PAGE, Instant.EPOCH);
    URI sheet = URI.create("https://documents.example.invalid/sheet.pdf");
    URI stats = URI.create("https://documents.example.invalid/stats.pdf");
    BasicNameValuePair sheetTab =
        new BasicNameValuePair("Native$Tabs$State", "{\"selectedIndexes\":[\"0\"]}");
    BasicNameValuePair statsTab =
        new BasicNameValuePair("Native$Tabs$State", "{\"selectedIndexes\":[\"2\"]}");
    doReturn(publishedPdf(sheet))
        .when(http)
        .postPage(
            eq(MATCH_PAGE),
            argThat(fields -> fields.contains(sheetTab)),
            eq(StandardCharsets.UTF_8));
    doReturn(publishedPdf(stats))
        .when(http)
        .postPage(
            eq(MATCH_PAGE),
            argThat(fields -> fields.contains(statsTab)),
            eq(StandardCharsets.UTF_8));

    // When
    Supplier<LnvAcquisition.Detail> readSheet =
        resource.prepareDocument(DOCUMENT_TARGET, DocumentTab.SCORESHEET);
    Supplier<LnvAcquisition.Detail> readStats =
        resource.prepareDocument(DOCUMENT_TARGET, DocumentTab.DATA_VOLLEY);
    verifyNoInteractions(http);
    LnvAcquisition.Detail scoresheet = readSheet.get();
    LnvAcquisition.Detail statistics = readStats.get();

    // Then
    assertThat(scoresheet.observation().scoresheetUrl()).isEqualTo(JsonNullable.of(sheet));
    assertThat(scoresheet.observation().statisticsUrl()).isNull();
    assertThat(statistics.observation().statisticsUrl()).isEqualTo(JsonNullable.of(stats));
    assertThat(statistics.observation().scoresheetUrl()).isNull();
  }

  private ProviderResponse publishedPdf(URI pdf) {
    return new ProviderResponse(
        ("<iframe src='" + pdf + "'></iframe>").getBytes(StandardCharsets.UTF_8), MATCH_PAGE);
  }

  @Test
  @DisplayName(
      "A document keeps its POST response time when interpreting its PDF link takes longer")
  void datesDocumentAtReceipt() {
    // Given
    Instant received = Instant.EPOCH.plusSeconds(10);
    AtomicReference<Instant> now = new AtomicReference<>(Instant.EPOCH);
    Clock clock = mock(Clock.class);
    when(clock.instant()).thenAnswer(ignored -> now.get());
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    ProviderResponse response = publishedPdf(MATCH_PAGE.resolve("sheet.pdf"));
    when(http.postPage(eq(MATCH_PAGE), any(), eq(StandardCharsets.UTF_8)))
        .thenAnswer(
            ignored -> {
              now.set(received);
              return response;
            });
    LnvDocumentReferences documents =
        new LnvDocumentReferences() {
          @Override
          public URI publishedPdf(Document page) {
            now.set(received.plusSeconds(5));
            return super.publishedPdf(page);
          }
        };
    LnvAcquisition.Resource resource =
        documentReader(http, List.of(), clock, documents)
            .fromPage(documentTabs(), MATCH_PAGE, Instant.EPOCH);

    // When
    LnvAcquisition.Detail detail =
        resource.prepareDocument(DOCUMENT_TARGET, DocumentTab.SCORESHEET).get();

    // Then
    assertThat(detail.observedAt()).isEqualTo(received);
  }

  @ParameterizedTest
  @CsvSource({"SCORESHEET, DATA_VOLLEY", "DATA_VOLLEY, SCORESHEET"})
  @DisplayName("An unavailable document leaves the other tab usable on the same form")
  void preservesUnavailableDocument(DocumentTab missingTab, DocumentTab otherTab) {
    // Given
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    LnvObservationReader reader = documentReader(http);
    LnvAcquisition.Resource resource = reader.fromPage(documentTabs(), MATCH_PAGE, Instant.EPOCH);
    ProviderResponse missing =
        new ProviderResponse(
            """
            <div id=Content_Main_ctl17_DIVNoDataAvailableScoresheet>
              <span id=Content_Main_ctl17_LBL_DataNotAvailableScoresheet>Fichier non disponible</span>
            </div>
            """
                .getBytes(StandardCharsets.UTF_8),
            MATCH_PAGE);
    URI pdf = URI.create("https://documents.example.invalid/available.pdf");
    when(http.postPage(eq(MATCH_PAGE), any(), eq(StandardCharsets.UTF_8)))
        .thenReturn(missing, publishedPdf(pdf));

    // When
    Supplier<LnvAcquisition.Detail> first = resource.prepareDocument(DOCUMENT_TARGET, missingTab);
    Supplier<LnvAcquisition.Detail> second = resource.prepareDocument(DOCUMENT_TARGET, otherTab);
    verifyNoInteractions(http);
    LnvAcquisition.Detail unavailable = first.get();
    SportingObservation.Facts available = second.get().observation();

    // Then
    assertThat(unavailable).isNull();
    assertThat(available)
        .extracting(
            SportingObservation.Facts::scoresheetUrl, SportingObservation.Facts::statisticsUrl)
        .containsExactlyInAnyOrder(null, JsonNullable.of(pdf));
    verify(http, times(2)).postPage(eq(MATCH_PAGE), any(), eq(StandardCharsets.UTF_8));
    verifyNoMoreInteractions(http);
  }

  @ParameterizedTest
  @CsvSource({
    "Alterna VOLSTAR, LAM",
    "Ligue A Féminine, LAF",
    "VOLSTAR Masculine 2, LBM",
    "Alterna VOLSTAR / Saforelle VOLSTAR,",
    "Alterna VOLSTAR / Saforelle Power 6,",
    "Marmara SpikeLigue,",
    "Saforelle Power 6,"
  })
  @DisplayName("Calendar document qualification uses the admitted group's published title")
  void usesQualifiedCalendarTitle(String title, String code) {
    // Given
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    LnvObservationReader reader = documentReader(http);
    URI page = URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902");
    String html =
        """
        <div id=Content_Main_903>
          <span id=group_lbl_title>%s</span><p>Aucun match</p>
        </div>
        <div id=Content_Main_904><span id=other_lbl_title>Saforelle VOLSTAR</span></div>
        """
            .formatted(title);
    LnvAcquisition.Resource resource =
        reader.fromPage(
            LnvPage.parse(html.getBytes(StandardCharsets.UTF_8), page), page, Instant.EPOCH);
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .competitionReference("901")
            .poolReference("902")
            .groupReference("903")
            .build();

    // When
    LnvAcquisition.Calendar calendar = resource.calendar(target);

    // Then
    assertThat(calendar.documentCompetition()).isEqualTo(code);
    assertThat(calendar.observation().complete()).isTrue();
    assertThat(calendar.observation().matches()).isEmpty();
    verifyNoInteractions(http);
  }

  @Test
  @DisplayName("An admitted group outside phase headings contributes dates only to its own read")
  void isolatesDatesFromAnAdmittedGroupWithoutTheViewClass() {
    // Given
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    LnvObservationReader reader = documentReader(http);
    URI page = URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902");
    String html =
        """
        <div class=rmpView id=Content_Main_903>
          <span id=group_lbl_title>Alterna VOLSTAR</span><p>Aucun match</p>
        </div>
        <div id=Content_Main_904>
          <span id=other_lbl_title>Play-Offs</span>
          <div id=playoff_MatchRow><span id=playoff_LB_DataOra>03/10/2027</span></div>
        </div>
        """;
    Instant observedAt = Instant.parse("2026-10-19T12:00:00Z");
    LnvAcquisition.Resource resource =
        reader.fromPage(
            LnvPage.parse(html.getBytes(StandardCharsets.UTF_8), page), page, observedAt);
    CollectionBackend.Target wrongSeason =
        CollectionBackend.Target.builder()
            .competitionReference("901")
            .poolReference("902")
            .groupReference("904")
            .seasonLabel("2026/2027")
            .build();
    CollectionBackend.Target regular =
        CollectionBackend.Target.builder()
            .competitionReference("901")
            .poolReference("902")
            .groupReference("903")
            .seasonLabel("2026/2027")
            .build();

    // When
    Throwable refusal = catchThrowable(() -> resource.calendar(wrongSeason));
    LnvAcquisition.Calendar read = resource.calendar(regular);

    // Then
    assertThat(refusal)
        .isInstanceOf(LnvAcquisitionException.class)
        .hasMessage("LNV phase match dates contradict the season");
    assertThat(read.observation().complete()).isTrue();
    assertThat(read.observation().matches()).isEmpty();
    assertThat(read.observedAt()).isEqualTo(observedAt);
  }

  @ParameterizedTest
  @ValueSource(strings = {"mID=991&ID=901", "mID=990&ID=999", "mID=990&ID=901&PID=999"})
  @DisplayName("A redirected detail context cannot submit a document form for the admitted match")
  void rejectsForeignDocumentContext(String query) {
    // Given
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    LnvObservationReader reader = documentReader(http);
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .nativeMatchReference("990")
            .competitionReference("901")
            .poolReference("902")
            .build();
    URI page = URI.create("https://lnv-web.dataproject.com/MatchStatistics.aspx?" + query);
    LnvAcquisition.Resource resource =
        reader.fromPage(LnvPage.parse(new byte[0], page), page, Instant.EPOCH);

    // When / Then
    assertThatThrownBy(() -> resource.prepareDocument(target, DocumentTab.SCORESHEET))
        .isInstanceOf(LnvAcquisitionException.class);
    verifyNoInteractions(http);
  }

  @Test
  @DisplayName("Published detail facts cannot qualify a different native match")
  void rejectsForeignDetail() {
    // Given
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    LnvObservationReader reader = documentReader(http);
    URI page = URI.create("https://lnv-web.dataproject.com/MatchStatistics.aspx?mID=991&ID=901");
    String html = "<span id=Content_Main_LB_DateTime>samedi 17 octobre 2026</span>";
    LnvAcquisition.Resource resource =
        reader.fromPage(
            LnvPage.parse(html.getBytes(StandardCharsets.UTF_8), page), page, Instant.EPOCH);
    CollectionBackend.Target admitted =
        CollectionBackend.Target.builder()
            .nativeMatchReference("990")
            .competitionReference("901")
            .build();

    // When / Then
    assertThatThrownBy(() -> resource.detail(admitted)).isInstanceOf(LnvAcquisitionException.class);
  }

  @Test
  @DisplayName(
      "Refuses detail interpretation when the published season contradicts the admitted season")
  void rejectsContradictoryDetailSeason() {
    // Given
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    LnvObservationReader reader = documentReader(http);
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .seasonLabel("2026/2027")
            .nativeMatchReference("990")
            .competitionReference("901")
            .build();
    URI page = URI.create("https://lnv-web.dataproject.com/MatchStatistics.aspx?mID=990&ID=901");
    String html =
        "<title>Alterna VOLSTAR 2027/2028</title><span id=Content_Main_LB_DateTime>dimanche 17 octobre 2027</span><span id=Content_Main_LBL_WonSetHome>3</span><span id=Content_Main_LBL_WonSetGuest>1</span>";
    LnvAcquisition.Resource resource =
        reader.fromPage(
            LnvPage.parse(html.getBytes(StandardCharsets.UTF_8), page), page, Instant.EPOCH);

    // When / Then
    assertThatThrownBy(() -> resource.detail(target)).isInstanceOf(LnvAcquisitionException.class);
    verifyNoInteractions(http);
  }

  @Test
  @DisplayName(
      "Refuses document lookup when the published detail season contradicts the admitted season")
  void rejectsContradictoryDocumentSeason() {
    // Given
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    LnvObservationReader reader = documentReader(http);
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .seasonLabel("2026/2027")
            .nativeMatchReference("990")
            .competitionReference("901")
            .build();
    URI page = URI.create("https://lnv-web.dataproject.com/MatchStatistics.aspx?mID=990&ID=901");
    String html =
        "<title>Alterna VOLSTAR 2027/2028</title><span id=Content_Main_LB_DateTime>dimanche 17 octobre 2027</span><span id=Content_Main_LBL_WonSetHome>3</span><span id=Content_Main_LBL_WonSetGuest>1</span>";
    LnvAcquisition.Resource resource =
        reader.fromPage(
            LnvPage.parse(html.getBytes(StandardCharsets.UTF_8), page), page, Instant.EPOCH);

    // When / Then
    assertThatThrownBy(() -> resource.prepareDocument(target, DocumentTab.SCORESHEET))
        .isInstanceOf(LnvAcquisitionException.class);
    verifyNoInteractions(http);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "Document form responses preserve admitted identity and season before returning a PDF link")
  void rejectsForeignDocumentResponse(boolean wrongSeason) {
    // Given
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    LnvObservationReader reader = documentReader(http);
    LnvAcquisition.Resource resource = reader.fromPage(documentTabs(), MATCH_PAGE, Instant.EPOCH);
    CollectionBackend.Target target = DOCUMENT_TARGET.toBuilder().seasonLabel("2026/2027").build();
    doReturn(
            new ProviderResponse(
                ("<title>Alterna VOLSTAR "
                        + (wrongSeason ? "2027/2028" : "2026/2027")
                        + "</title><iframe src='https://documents.example.invalid/foreign.pdf'></iframe>")
                    .getBytes(StandardCharsets.UTF_8),
                URI.create(
                    "https://lnv-web.dataproject.com/MatchStatistics.aspx?mID="
                        + (wrongSeason ? "990" : "991")
                        + "&ID=901")))
        .when(http)
        .postPage(any(), any(), eq(StandardCharsets.UTF_8));

    // When / Then
    Supplier<LnvAcquisition.Detail> submission =
        resource.prepareDocument(target, DocumentTab.SCORESHEET);
    assertThatThrownBy(submission::get).isInstanceOf(LnvAcquisitionException.class);
    verify(http).postPage(any(), any(), eq(StandardCharsets.UTF_8));
    verifyNoMoreInteractions(http);
  }

  @Test
  @DisplayName("A published championship table without PID uses its explicit group container")
  void readsChampionshipTable() {
    // Given
    LnvObservationReader reader = documentReader(mock(ProviderHttpClient.class));
    URI page = URI.create("https://lnv-web.dataproject.com/CompetitionStandings.aspx?ID=901");
    String html =
        "<div id=Content_Main_903><table class=rgMasterTable><thead><tr><th>Equipe</th><th>Points</th></tr></thead><tbody><tr><td><span id=TeamName>Home</span><input id=HF_TeamID value=001></td><td>9</td></tr></tbody></table></div>";
    LnvAcquisition.Resource resource =
        reader.fromPage(
            LnvPage.parse(html.getBytes(StandardCharsets.UTF_8), page), page, Instant.EPOCH);
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .competitionReference("901")
            .poolReference("902")
            .groupReference("903")
            .build();

    // When
    ProviderObservation<SportingObservation.Standings> read = resource.standings(target);

    // Then
    assertThat(read.observation().rows())
        .singleElement()
        .satisfies(row -> assertThat(row.nativeTeamReference()).isEqualTo("001"));
  }

  @Test
  @DisplayName("An invalid detail schedule yields partial evidence with usable result facts")
  void reportsPartialDetail() {
    // Given
    LnvObservationReader reader = documentReader(mock(ProviderHttpClient.class));
    URI page = URI.create("https://lnv-web.dataproject.com/MatchStatistics.aspx?mID=990&ID=901");
    String html =
        "<span id=Content_Main_LB_DateTime>invalid date</span><span id=Content_Main_LBL_WonSetHome>3</span><span id=Content_Main_LBL_WonSetGuest>1</span>";
    LnvAcquisition.Resource resource =
        reader.fromPage(
            LnvPage.parse(html.getBytes(StandardCharsets.UTF_8), page), page, Instant.EPOCH);
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .nativeMatchReference("990")
            .competitionReference("901")
            .build();

    // When
    LnvAcquisition.Detail read = resource.detail(target);

    // Then
    assertThat(read.complete()).isFalse();
    assertThat(read.observation().result().get().homeSets()).isEqualTo(3);
    assertThat(read.observation().localDate()).isNull();
  }

  @Test
  @DisplayName("Admitted matches and pools share one XML read with its original observation token")
  void sharesIndexAcrossPools() {
    // Given
    URI indexUrl = URI.create("https://www.lnv.fr/xml/calendrier-LAM.xml");
    String xml =
        """
        <Calendrier><Competition CodeCompetition="LAM"><Journee><Match>
        <CodeMatch>00AA</CodeMatch><EquipeDomicile>HOME XML</EquipeDomicile>
        <EquipeExterieur>AWAY XML</EquipeExterieur><Date>17-10-2026</Date>
        </Match><Match>
        <CodeMatch>00AB</CodeMatch><EquipeDomicile>AWAY XML</EquipeDomicile>
        <EquipeExterieur>HOME XML</EquipeExterieur><Date>24-10-2026</Date>
        </Match></Journee></Competition></Calendrier>
        """;
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    doReturn(new ProviderResponse(xml.getBytes(StandardCharsets.UTF_8), indexUrl))
        .when(http)
        .page(indexUrl);
    Instant firstTime = Instant.parse("2026-10-17T12:00:00Z");
    Clock clock = mock(Clock.class);
    when(clock.instant()).thenReturn(firstTime, firstTime.plusSeconds(60));
    LnvObservationReader reader = documentReader(http, ASSOCIATIONS, clock);
    CollectionBackend.Target first =
        CollectionBackend.Target.builder()
            .seasonLabel("2026/2027")
            .competitionReference("901")
            .poolReference("902")
            .build();
    CollectionBackend.Target second = first.toBuilder().poolReference("904").build();
    SportingObservation.Calendar matches =
        new SportingObservation.Calendar(
            true,
            List.of(
                new SportingObservation.Match(
                    "990",
                    new SportingObservation.Team("Home", "001", null, null),
                    new SportingObservation.Team("Away", "002", null, null),
                    SportingObservation.Facts.builder()
                        .localDate(JsonNullable.of(LocalDate.of(2026, 10, 17)))
                        .build(),
                    null),
                new SportingObservation.Match(
                    "991",
                    new SportingObservation.Team("Away", "002", null, null),
                    new SportingObservation.Team("Home", "001", null, null),
                    SportingObservation.Facts.builder()
                        .localDate(JsonNullable.of(LocalDate.of(2026, 10, 24)))
                        .build(),
                    null)),
            List.of(),
            List.of());
    LnvAcquisition.Calendar calendar = new LnvAcquisition.Calendar(matches, firstTime, "LAM");
    LnvAcquisition.DocumentIndexes indexes = reader.documentIndexes(() -> 7);

    // When
    LnvAcquisition.DocumentRead firstRead = indexes.informationSheets(first, calendar);
    LnvAcquisition.DocumentRead secondRead = indexes.informationSheets(second, calendar);

    // Then
    verify(http).page(indexUrl);
    assertThat(firstRead.sheets().value())
        .containsOnly(
            Map.entry(
                "990", new SportingObservation.InformationSheet("2026/2027", "AALNV", "00AA")),
            Map.entry(
                "991", new SportingObservation.InformationSheet("2026/2027", "AALNV", "00AB")));
    assertThat(secondRead.sheets().value()).isEqualTo(firstRead.sheets().value());
    assertThat(secondRead.observedAt()).isEqualTo(firstTime);
    assertThat(secondRead.readOrdinal()).isEqualTo(7);
  }

  @ParameterizedTest(name = "Team associations available - {0}, match resolved - {1}")
  @CsvSource({"true, true, 1", "false, true, 0", "true, false, 0"})
  @DisplayName("Two groups need one index attempt only for mapped, resolved matches")
  void attributesSharedIndexAttempt(boolean mapped, boolean resolved, int indexReads)
      throws IOException {
    // Given
    URI phase =
        URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902");
    URI index = URI.create("https://www.lnv.fr/xml/calendrier-LAM.xml");
    String first = calendarHtml();
    String second = first.replace("903", "904").replace("990", "991");
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    when(http.page(phase))
        .thenReturn(new ProviderResponse((first + second).getBytes(StandardCharsets.UTF_8), phase));
    if (indexReads > 0) {
      when(http.page(index))
          .thenThrow(new UncheckedIOException(new IOException("Synthetic failure")));
    }
    Clock clock = mock(Clock.class);
    Instant indexTime = Instant.EPOCH.plusSeconds(15);
    when(clock.instant()).thenReturn(Instant.EPOCH, indexTime, indexTime.plusSeconds(60));
    LnvObservationReader reader = documentReader(http, mapped ? ASSOCIATIONS : List.of(), clock);
    PassageObservations observations = mock(PassageObservations.class);
    AtomicInteger reads = new AtomicInteger();
    LnvPassage passage =
        new LnvPassage(reader, observations, () -> {}, reads::incrementAndGet, clock);
    for (int i = 0; i < 2; i++) {
      CollectionBackend.Target target =
          CollectionBackend.Target.builder()
              .kind(CollectionTargetKindEnum.CALENDAR)
              .url(phase)
              .seasonLabel("2026/2027")
              .competitionReference("901")
              .poolReference("902")
              .groupReference(Integer.toString(903 + i))
              .poolId(new UUID(0, 903 + i))
              .build();
      passage.add(target);
      SportingObservation.Outcome match =
          new SportingObservation.Outcome(
              Integer.toString(990 + i),
              resolved ? ObservationOutcomeEnum.UNCHANGED : ObservationOutcomeEnum.REJECTED,
              resolved ? new UUID(0, 990 + i) : null,
              null,
              null,
              null);
      when(observations.submitCalendar(eq(target), eq(1L), any(), eq(Instant.EPOCH), any()))
          .thenReturn(
              new SportingObservation.CalendarOutcome(
                  List.of(match), 0, resolved ? 1 : 0, 0, resolved ? 0 : 1, resolved));
    }

    // When
    passage.collect(true, target -> true);
    passage.flushEvidence();

    // Then
    verify(http).page(phase);
    verify(http, times(indexReads)).page(index);
    verifyNoMoreInteractions(http);
    assertThat(reads).hasValue(1 + indexReads);
    ArgumentCaptor<CollectionBackend.Result> evidence =
        ArgumentCaptor.forClass(CollectionBackend.Result.class);
    verify(observations, times(indexReads > 0 ? 2 : 0)).record(evidence.capture());
    if (indexReads > 0) {
      assertThat(evidence.getAllValues())
          .extracting(
              CollectionBackend.Result::scopeId,
              CollectionBackend.Result::readOrdinal,
              CollectionBackend.Result::observedAt,
              CollectionBackend.Result::phase,
              CollectionBackend.Result::outcome)
          .containsExactly(
              tuple(
                  new UUID(0, 990),
                  2L,
                  indexTime,
                  CollectionPhaseEnum.ACQUISITION,
                  CollectionOutcomeEnum.FAILED),
              tuple(
                  new UUID(0, 991),
                  2L,
                  indexTime,
                  CollectionPhaseEnum.ACQUISITION,
                  CollectionOutcomeEnum.FAILED));
    }
  }

  @ParameterizedTest(name = "The original failure was a capacity timeout - {0}")
  @ValueSource(booleans = {true, false})
  @DisplayName("A later passage can read an index whose previous acquisition failed")
  void readsFailedIndexInNewPassage(boolean saturated) {
    // Given
    URI indexUrl = URI.create("https://www.lnv.fr/xml/calendrier-LAM.xml");
    ProviderHttpClient http = mock(ProviderHttpClient.class);
    IOException cause =
        saturated
            ? new org.apache.hc.core5.http.ConnectionRequestTimeoutException(
                "Synthetic capacity wait")
            : new IOException("Synthetic transport failure");
    when(http.page(indexUrl))
        .thenThrow(new UncheckedIOException(cause))
        .thenReturn(
            new ProviderResponse("<Calendrier/>".getBytes(StandardCharsets.UTF_8), indexUrl));
    LnvObservationReader reader =
        documentReader(http, ASSOCIATIONS, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    CollectionBackend.Target target =
        CollectionBackend.Target.builder()
            .seasonLabel("2026/2027")
            .competitionReference("901")
            .poolReference("902")
            .build();
    LnvAcquisition.Calendar calendar =
        new LnvAcquisition.Calendar(
            new SportingObservation.Calendar(true, List.of(), List.of(), List.of()),
            Instant.EPOCH,
            "LAM");
    LnvAcquisition.DocumentIndexes firstPassage = reader.documentIndexes(() -> 1);

    // When
    Throwable firstFailure =
        catchThrowable(() -> firstPassage.informationSheets(target, calendar).sheets().value());
    Throwable reusedFailure =
        catchThrowable(() -> firstPassage.informationSheets(target, calendar).sheets().value());
    LnvAcquisition.DocumentRead laterRead =
        reader.documentIndexes(() -> 2).informationSheets(target, calendar);

    // Then
    assertThat(firstFailure).hasRootCause(cause);
    assertThat(reusedFailure).hasRootCause(cause);
    assertThat(laterRead.sheets().value()).isEmpty();
    assertThat(laterRead.observedAt()).isEqualTo(Instant.EPOCH);
    assertThat(laterRead.readOrdinal()).isEqualTo(2);
    verify(http, times(2)).page(indexUrl);
    verifyNoMoreInteractions(http);
  }

  /**
   * Composes real native parsers with only the transport controlled and no XML associations.
   *
   * @param http controlled provider boundary
   * @return reader with a deterministic source completion clock
   */
  private LnvObservationReader documentReader(ProviderHttpClient http) {
    return documentReader(http, List.of(), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
  }

  /**
   * Composes real parsers with the scenario's verified document associations and read clock.
   *
   * @param http controlled provider boundary
   * @param associations exact season/championship/team associations allowed by the scenario
   * @param clock source completion times
   * @return reader with no provider I/O during construction
   */
  private LnvObservationReader documentReader(
      ProviderHttpClient http,
      List<AcquisitionProperties.DocumentTeamAssociation> associations,
      Clock clock) {
    return documentReader(http, associations, clock, new LnvDocumentReferences());
  }

  private LnvObservationReader documentReader(
      ProviderHttpClient http,
      List<AcquisitionProperties.DocumentTeamAssociation> associations,
      Clock clock,
      LnvDocumentReferences documents) {
    AcquisitionProperties properties =
        new AcquisitionProperties(
            List.of(),
            List.of(),
            List.of(),
            Duration.ofSeconds(3),
            1024,
            1,
            1,
            10,
            Duration.ofSeconds(1),
            Duration.ZERO,
            null,
            null,
            null,
            associations,
            null,
            null,
            null);
    return new LnvObservationReader(
        http, new LnvStandingsParser(), new LnvDetailParser(), documents, properties, clock);
  }
}
