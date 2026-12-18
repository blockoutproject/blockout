package com.blockout.collector.acquisition.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;

import com.blockout.collector.acquisition.ffvb.FfvbAcquisition;
import com.blockout.collector.acquisition.ffvb.FfvbCalendarParser;
import com.blockout.collector.acquisition.ffvb.FfvbObservationReader;
import com.blockout.collector.acquisition.ffvb.FfvbPage;
import com.blockout.collector.acquisition.ffvb.FfvbPassageActivity;
import com.blockout.collector.acquisition.ffvb.FfvbScope;
import com.blockout.collector.acquisition.ffvb.FfvbStandingsParser;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendClient;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendMapperImpl;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationClient;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationMapperImpl;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.acquisition.lnv.LnvAcquisition;
import com.blockout.collector.acquisition.lnv.LnvPage;
import com.blockout.collector.acquisition.lnv.LnvStandingsParser;
import com.blockout.collector.generated.ingestion.api.CollectionApi;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.generated.ingestion.api.SportingApi;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import com.blockout.collector.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ResultStateEnum;
import com.blockout.collector.generated.ingestion.model.StandingsPublicationStateEnum;
import com.blockout.collector.ingestion.IngestionTestClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * F02 T034 facts and F13 A03 failures through production collector mappers/generated clients, the
 * executable backend's generated interfaces and actual F03 HTTP reads. Provider transport/input and
 * local signing keys are controlled. PDF delivery, native consumers and provider coverage remain
 * with their owners; no generated response DTO substitutes for a read.
 */
@EnabledIfSystemProperty(named = "blockout.qualify-collector-sporting", matches = "true")
@DisplayName("Generated sporting facts through actual public read consumers")
class CollectorSportingReadIntegrationTest {
  private static final UUID POOL = UUID.fromString("00000000-0000-4000-8000-000000000195");
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000197");
  private static final Instant FIRST = Instant.parse("2026-10-24T12:00:00Z");
  private static final Instant PUBLISHED = Instant.parse("2026-10-23T12:00:00Z");
  private static final LocalDate DATE = LocalDate.of(2026, 10, 24);
  private static final Charset FFVB_CHARSET = Charset.forName("windows-1252");
  private static final FfvbScope FFVB_SCOPE =
      new FfvbScope("2026/2027", "SYNTHETIC", "COMP", "POOL", null, null);
  private static CollectorSportingRuntime runtime;
  private IngestionTestClient transport;
  private CollectionBackend backend;
  private SportingBackend sporting;
  private CollectorLifecycle lifecycle;
  private HttpClient publicHttp;
  private RestClient publicReads;

  /**
   * Starts the supplied repackaged backend on the explicitly selected disposable migrated database.
   *
   * @throws Exception if the selected runtime cannot start
   */
  @BeforeAll
  static void startBackend() throws Exception {
    runtime = new CollectorSportingRuntime();
  }

  /**
   * Stops only the backend and signing listener owned by this suite.
   *
   * @throws Exception if owned shutdown is interrupted
   */
  @AfterAll
  static void stopBackend() throws Exception {
    if (runtime != null) {
      runtime.close();
    }
  }

  /**
   * Resets the opt-in disposable fixture and composes actual generated collector HTTP consumers.
   * Public reads are anonymous and exercise F03's production generated-interface implementation.
   *
   * @throws Exception if fixture reset or client initialization fails
   */
  @BeforeEach
  void connect() throws Exception {
    try (Connection connection =
        DriverManager.getConnection(
            System.getProperty("qualification.database-url"),
            System.getProperty("qualification.migration-user"),
            System.getProperty("qualification.migration-password"))) {
      ScriptUtils.executeSqlScript(connection, new ClassPathResource("collector-sporting.sql"));
    }
    runtime.sql.update("UPDATE sporting_pool SET standings_url=calendar_url WHERE id=?", POOL);
    transport = runtime.connect((request, body, execution) -> execution.execute(request, body));
    backend =
        new CollectionBackendClient(
            new CollectorOperationsApi(transport.api()),
            new CollectionApi(transport.api()),
            new CollectionBackendMapperImpl());
    sporting =
        new SportingObservationClient(
            new SportingApi(transport.api()), new SportingObservationMapperImpl());
    lifecycle = new CollectorLifecycle(backend);
    lifecycle.start();
    publicHttp = HttpClient.newHttpClient();
    publicReads =
        RestClient.builder()
            .baseUrl(runtime.baseUrl())
            .requestFactory(new JdkClientHttpRequestFactory(publicHttp))
            .build();
  }

  /**
   * Closes both owned HTTP pools even when a scenario fails.
   *
   * @throws Exception if the generated transport cannot close
   */
  @AfterEach
  void closeClients() throws Exception {
    try {
      if (transport != null) {
        transport.close();
      }
    } finally {
      if (publicHttp != null) {
        publicHttp.close();
      }
    }
  }

  @ParameterizedTest
  @EnumSource(ResultStateEnum.class)
  @DisplayName("Numeric finality survives generated boundaries and controls professional documents")
  void preservesResultFinality(ResultStateEnum state) {
    // Given
    professionalScope();
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    SportingObservation.Facts facts =
        documents()
            .result(JsonNullable.of(new SportingObservation.Result(state, 1, 0, null)))
            .build();

    // When
    UUID id =
        sporting
            .calendar(POOL, context(cycle, cycle.nextReadOrdinal(), FIRST, null), calendar(facts))
            .outcomes()
            .getFirst()
            .resourceId();
    JsonNode read = read("/matches/" + id);

    // Then
    assertThat(read.at("/match/result/state").asString()).isEqualTo(state.getValue());
    assertThat(read.at("/match/result/homeSets").asInt()).isEqualTo(1);
    assertThat(read.at("/match/result/awaySets").isIntegralNumber()).isTrue();
    assertThat(read.at("/match/result/awaySets").asInt()).isZero();
    assertThat(read.at("/match/result").has("specialLabel")).isFalse();
    assertThat(read.at("/match/result/observedAt").asString()).isEqualTo(FIRST.toString());
    assertThat(read.at("/match/category").asString()).isEqualTo("completed");
    assertThat(
            read.get("documents")
                .valueStream()
                .map(document -> document.get("kind").asString())
                .toList())
        .containsExactlyElementsOf(
            state == ResultStateEnum.FINAL
                ? List.of("information", "scoresheet", "statistics")
                : List.of("information"));
    for (JsonNode document : read.get("documents")) {
      assertThat(document.get("url").asString())
          .isEqualTo("/matches/" + id + "/documents/" + document.get("kind").asString());
    }
    assertThat(read.toString())
        .doesNotContain("PRIVATE-CODE", "private-sheet", "private-statistics");
  }

  @ParameterizedTest
  @CsvSource({"3/F, 3, 25, 0", "P/2, 2, 0, 25", "F/P, 0, 0, 0"})
  @DisplayName(
      "Official FFVB special notation stays final with an oriented administrative fallback")
  void preservesSpecialNotation(String notation, int count, int home, int away) throws IOException {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    SportingObservation.Calendar collected =
        specialFfvbCalendar(ffvbPage(ffvbCalendarHtml()), notation, "");

    // When
    UUID id =
        sporting
            .calendar(POOL, context(cycle, cycle.nextReadOrdinal(), FIRST, null), collected)
            .outcomes()
            .getFirst()
            .resourceId();
    JsonNode read = read("/matches/" + id);

    // Then
    assertThat(collected.failures()).isEmpty();
    assertThat(read.at("/match/result/state").asString()).isEqualTo("final");
    assertThat(read.at("/match/result/specialLabel").asString()).isEqualTo(notation);
    assertThat(read.at("/match/result").has("homeSets")).isFalse();
    assertThat(read.at("/match/result").has("awaySets")).isFalse();
    if (count == 0) {
      assertThat(read.has("sets")).isFalse();
    } else {
      assertThat(setPoints(read))
          .hasSize(count)
          .containsOnly(new SportingObservation.SetScore(home, away));
      assertThat(read.at("/sets/observedAt").asString()).isEqualTo(FIRST.toString());
    }
    assertThat(
            runtime.sql.queryForObject(
                "SELECT COUNT(*) FROM sporting_match_set WHERE match_id=?", Long.class, id))
        .isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"2/P", "P/P"})
  @DisplayName("Published set points survive an administrative decision and a later omission")
  void preservesPublishedSpecialSetPoints(String notation) throws IOException {
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    FfvbPage page = ffvbPage(ffvbCalendarHtml());
    SportingObservation.Calendar omitted = specialFfvbCalendar(page, notation, "");
    SportingObservation.Calendar withPoints =
        specialFfvbCalendar(page, notation, "26-24,21-25,15-8");
    Instant pointsObserved = FIRST.plusSeconds(60);
    UUID id =
        sporting
            .calendar(POOL, context(cycle, cycle.nextReadOrdinal(), FIRST, null), omitted)
            .outcomes()
            .getFirst()
            .resourceId();
    sporting.calendar(
        POOL, context(cycle, cycle.nextReadOrdinal(), pointsObserved, null), withPoints);
    JsonNode withPublishedPoints = read("/matches/" + id);

    sporting.calendar(
        POOL,
        context(cycle, cycle.nextReadOrdinal(), pointsObserved.plusSeconds(60), null),
        omitted);
    JsonNode afterOmission = read("/matches/" + id);

    assertThat(withPoints.failures()).isEmpty();
    assertThat(setPoints(withPublishedPoints))
        .containsExactly(
            new SportingObservation.SetScore(26, 24),
            new SportingObservation.SetScore(21, 25),
            new SportingObservation.SetScore(15, 8));
    assertThat(afterOmission.at("/sets")).isEqualTo(withPublishedPoints.at("/sets"));
    assertThat(afterOmission.at("/sets/observedAt").asString())
        .isEqualTo(pointsObserved.toString());
    assertThat(afterOmission.at("/match/result/state").asString()).isEqualTo("final");
    assertThat(afterOmission.at("/match/result/specialLabel").asString()).isEqualTo(notation);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "00:00"})
  @DisplayName(
      "An interpreted FFVB unknown time invents no result, instant or source publication time")
  void preservesUnknownFacts(String sourceTime) throws IOException {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    String csv =
        """
        Entité;Jo;Match;Date;Heure;EQA_no;EQA_nom;EQB_no;EQB_nom;Set;Score;Total;Salle;Arb1;Arb2;
        SYNTHETIC;01;POOL001;2026-10-24;%s;000192;Home;000193;Away;;;;;;;
        SYNTHETIC;02;POOL002;2026-10-25;00:00;000193;Away;;xxxxx;;;;;;;
        """
            .formatted(sourceTime);
    FfvbPage page = ffvbPage(ffvbCalendarHtml());
    long ordinal = cycle.nextReadOrdinal();

    // When
    SportingObservation.Calendar interpreted =
        new FfvbCalendarParser().parse(csv.getBytes(FFVB_CHARSET), page);
    UUID id =
        sporting
            .calendar(POOL, context(cycle, ordinal, FIRST, null), interpreted)
            .outcomes()
            .getFirst()
            .resourceId();
    JsonNode read = read("/matches/" + id);

    // Then
    assertThat(interpreted.failures()).isEmpty();
    assertThat(read.at("/match/schedule/localDate").asString()).isEqualTo(DATE.toString());
    assertThat(read.at("/match/schedule").has("instant")).isFalse();
    assertThat(read.at("/match").has("result")).isFalse();
    assertThat(read.has("sets")).isFalse();
    assertThat(read.has("referees")).isFalse();
    assertThat(read.has("venueName")).isFalse();
    assertThat(read.get("documents").isEmpty()).isTrue();
    assertThat(
            runtime.sql.queryForObject(
                "SELECT schedule_published_at FROM sporting_match WHERE id=?", Instant.class, id))
        .isNull();
  }

  @Test
  @DisplayName("FFVB points in reversed team order enrich the retained result over HTTP")
  void acceptsReversedFfvbPoints() throws IOException {
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    FfvbPage page = ffvbPage(ffvbCalendarHtml());
    SportingObservation.Outcome first =
        sporting
            .calendar(
                POOL,
                context(cycle, cycle.nextReadOrdinal(), FIRST, null),
                ffvbCalendar(page, "000192;Home;000193;Away", "2/0", ""))
            .outcomes()
            .getFirst();

    Instant later = FIRST.plusSeconds(60);
    SportingObservation.Outcome reversed =
        sporting
            .calendar(
                POOL,
                context(cycle, cycle.nextReadOrdinal(), later, null),
                ffvbCalendar(page, "000193;Away;000192;Home", "", "18-25,21-25"))
            .outcomes()
            .getFirst();

    assertThat(reversed.outcome()).isEqualTo(ObservationOutcomeEnum.ACCEPTED);
    assertThat(reversed.resourceId()).isEqualTo(first.resourceId());
    assertThat(reversed.homeTeamId()).isEqualTo(first.awayTeamId());
    assertThat(reversed.awayTeamId()).isEqualTo(first.homeTeamId());
    assertThat(reversed.finalResultChanged()).isFalse();
    JsonNode read = read("/matches/" + first.resourceId());
    assertThat(read.at("/match/result/awaySets").asInt()).isEqualTo(2);
    assertThat(read.at("/match/result/observedAt").asString()).isEqualTo(FIRST.toString());
    assertThat(setPoints(read))
        .containsExactly(
            new SportingObservation.SetScore(18, 25), new SportingObservation.SetScore(21, 25));
    assertThat(read.at("/sets/observedAt").asString()).isEqualTo(later.toString());
  }

  @Test
  @DisplayName("FFVB can reschedule, withdraw and restore a match date without losing its result")
  void updatesFfvbDate() throws IOException {
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    FfvbPage page = ffvbPage(ffvbCalendarHtml().replace("xxxxx", "Home"));
    SportingObservation.Outcome first =
        submitFfvbDate(cycle, page, "2026-10-24", "3/0").outcomes().getFirst();
    String path = "/matches/" + first.resourceId();
    assertThat(read(path).at("/match/schedule/localDate").asString()).isEqualTo("2026-10-24");

    submitFfvbDate(cycle, page, "2026-10-26", "");
    JsonNode rescheduled = read(path).at("/match/schedule");
    assertThat(rescheduled.get("localDate").asString()).isEqualTo("2026-10-26");
    assertThat(rescheduled.has("instant")).isTrue();
    submitFfvbDate(cycle, page, "2026-10-32", "");
    assertThat(read(path).at("/match/schedule/localDate").asString()).isEqualTo("2026-10-26");

    SportingObservation.CalendarOutcome withdrawn =
        submitFfvbDate(cycle, page, "0000-00-00", "3/0");
    assertThat(withdrawn.absenceReconciled()).isTrue();
    assertThat(withdrawn.outcomes().getFirst().finalResultChanged()).isFalse();
    assertThatThrownBy(() -> read(path))
        .isInstanceOfSatisfying(
            HttpClientErrorException.class,
            failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    assertThat(
            runtime.sql.queryForObject(
                "SELECT local_date IS NULL AND reliable_start IS NULL FROM sporting_match WHERE id=?",
                Boolean.class,
                first.resourceId()))
        .isTrue();
    assertThat(
            read("/matches/" + withdrawn.outcomes().getLast().resourceId())
                .at("/match/schedule/localDate")
                .asString())
        .isEqualTo("2026-10-25");

    SportingObservation.Outcome restored =
        submitFfvbDate(cycle, page, "2026-10-28", "").outcomes().getFirst();
    assertThat(restored.resourceId()).isEqualTo(first.resourceId());
    assertThat(restored.homeTeamId()).isEqualTo(first.homeTeamId());
    assertThat(restored.awayTeamId()).isEqualTo(first.awayTeamId());
    assertThat(restored.finalResultChanged()).isFalse();
    JsonNode match = read(path).get("match");
    assertThat(match.at("/schedule/localDate").asString()).isEqualTo("2026-10-28");
    assertThat(match.at("/result/state").asString()).isEqualTo("final");
    assertThat(match.at("/result/homeSets").asInt()).isEqualTo(3);
    assertThat(match.at("/result/awaySets").asInt()).isZero();
  }

  @Test
  @DisplayName("Publishes the retained FFVB scoresheet only after an official result")
  void publishesFfvbDocuments() throws IOException {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    String html = ffvbCalendarHtml();
    FfvbPage withDocuments =
        ffvbPage(
            html.replace(
                "<td>Équipe B</td>\n      </tr>",
                """
                <td>Équipe B</td>
                <form method=post action="../adressier/fiche_match_ffvb.php">
                  <td>
                    <input type=hidden name=wss_saison value="2026/2027">
                    <input type=hidden name=codent value=SYNTHETIC>
                    <input type=hidden name=codmatch value=POOL001>
                    <input type=image src="../images/fiche.jpg">
                  </td>
                </form>
                <form method=post action="ffvolley_fdme.php?saison=2026/2027&amp;codent=SYNTHETIC&amp;codmatch=POOL001">
                  <td><input type=image src="../images/ffvolley_fdme_ico.jpg"></td>
                </form>
                </tr>
                """));
    String csv =
        """
        Entité;Jo;Match;Date;Heure;EQA_no;EQA_nom;EQB_no;EQB_nom;Set;Score;Total;Salle;Arb1;Arb2;
        SYNTHETIC;01;POOL001;2026-10-24;20:00;000192;Home;000193;Away;%s;;;;;;
        SYNTHETIC;02;POOL002;2026-10-25;00:00;000193;Away;;xxxxx;;;;;;;
        """;
    FfvbCalendarParser parser = new FfvbCalendarParser();

    // When: first obtain the documents, then the result from a page without document forms.
    SportingObservation.Calendar beforeResult =
        parser.parse(csv.formatted("").getBytes(FFVB_CHARSET), withDocuments);
    UUID id =
        sporting
            .calendar(POOL, context(cycle, cycle.nextReadOrdinal(), FIRST, null), beforeResult)
            .outcomes()
            .getFirst()
            .resourceId();
    JsonNode before = read("/matches/" + id);
    SportingObservation.Calendar withResult =
        parser.parse(csv.formatted("3/0").getBytes(FFVB_CHARSET), ffvbPage(html));
    sporting.calendar(
        POOL, context(cycle, cycle.nextReadOrdinal(), FIRST.plusSeconds(30), null), withResult);
    JsonNode after = read("/matches/" + id);

    // Then
    assertThat(before.at("/match").has("result")).isFalse();
    assertThat(
            before.get("documents").valueStream().map(document -> document.get("kind").asString()))
        .containsExactly("information");
    assertThat(after.at("/match/result/state").asString()).isEqualTo("final");
    assertThat(
            after.get("documents").valueStream().map(document -> document.get("kind").asString()))
        .containsExactly("information", "scoresheet");
  }

  @Test
  @DisplayName("Publishes both FFVB documents on the first read of an already completed match")
  void publishesFfvbDocumentsOnFirstCompletedRead() throws IOException {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    FfvbPage page =
        ffvbPage(
            ffvbCalendarHtml()
                .replace(
                    "<td>Équipe B</td>\n      </tr>",
                    """
                    <td>Équipe B</td>
                    <form method=post action="ffvolley_fdme.php?saison=2026/2027&amp;codent=SYNTHETIC&amp;codmatch=POOL001">
                      <td><input type=image src="../images/ffvolley_fdme_ico.jpg"></td>
                    </form>
                    </tr>
                    """));
    String csv =
        new ClassPathResource("acquisition/ffvb/calendar.csv")
            .getContentAsString(StandardCharsets.UTF_8)
            .replace("ABCCS", FFVB_SCOPE.organizerReference())
            .replace("TST", FFVB_SCOPE.poolReference());
    SportingObservation.Calendar collected =
        new FfvbCalendarParser().parse(csv.getBytes(FFVB_CHARSET), page);

    // When
    UUID id =
        sporting
            .calendar(POOL, context(cycle, cycle.nextReadOrdinal(), FIRST, null), collected)
            .outcomes()
            .getFirst()
            .resourceId();
    JsonNode match = read("/matches/" + id);

    // Then
    assertThat(match.at("/match/result/state").asString()).isEqualTo("final");
    assertThat(
            match.get("documents").valueStream().map(document -> document.get("kind").asString()))
        .containsExactly("information", "scoresheet");
  }

  @Test
  @DisplayName(
      "Retained compatible sets keep their freshness when a result has no publication time")
  void retainsIndependentFreshness() {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    UUID id =
        sporting
            .calendar(
                POOL,
                context(cycle, cycle.nextReadOrdinal(), FIRST, PUBLISHED),
                calendar(
                    SportingObservation.Facts.builder()
                        .localDate(JsonNullable.of(DATE))
                        .result(
                            JsonNullable.of(
                                new SportingObservation.Result(ResultStateEnum.FINAL, 1, 0, null)))
                        .sets(JsonNullable.of(List.of(new SportingObservation.SetScore(25, 20))))
                        .build()))
            .outcomes()
            .getFirst()
            .resourceId();
    Instant later = FIRST.plusSeconds(60);

    // When
    SportingObservation.Outcome outcome =
        sporting.detail(
            id,
            context(cycle, cycle.nextReadOrdinal(), later, null),
            SportingObservation.Facts.builder()
                .result(
                    JsonNullable.of(
                        new SportingObservation.Result(ResultStateEnum.FINAL, 1, 0, null)))
                .build());
    JsonNode read = read("/matches/" + id);

    // Then
    assertThat(outcome.outcome()).isEqualTo(ObservationOutcomeEnum.UNCHANGED);
    assertThat(read.at("/match/result/observedAt").asString()).isEqualTo(later.toString());
    assertThat(read.at("/sets/observedAt").asString()).isEqualTo(FIRST.toString());
    assertThat(read.at("/sets/items/0/home").asInt()).isEqualTo(25);
    assertThat(read.at("/sets/items/0/away").asInt()).isEqualTo(20);
    assertThat(read.at("/match/schedule/observedAt").asString()).isEqualTo(FIRST.toString());
    assertThat(
            runtime.sql.queryForObject(
                "SELECT result_published_at FROM sporting_match WHERE id=?", Instant.class, id))
        .isNull();
    assertThat(
            runtime.sql.queryForObject(
                "SELECT sets_published_at FROM sporting_match WHERE id=?", Instant.class, id))
        .isEqualTo(PUBLISHED);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT schedule_published_at FROM sporting_match WHERE id=?", Instant.class, id))
        .isEqualTo(PUBLISHED);
  }

  @Test
  @DisplayName(
      "A newer logical read can publish older supplier content without inferred precedence")
  void acceptsLaterReadOfOlderPublication() {
    // Given
    professionalScope();
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    UUID id =
        sporting
            .calendar(
                POOL,
                context(cycle, cycle.nextReadOrdinal(), FIRST, null),
                calendar(documents().build()))
            .outcomes()
            .getFirst()
            .resourceId();
    sporting.detail(
        id,
        context(cycle, cycle.nextReadOrdinal(), FIRST.plusSeconds(30), PUBLISHED),
        SportingObservation.Facts.builder()
            .result(
                JsonNullable.of(new SportingObservation.Result(ResultStateEnum.FINAL, 3, 1, null)))
            .build());
    Instant olderPublication = PUBLISHED.minusSeconds(3600);

    // When
    SportingObservation.Outcome outcome =
        sporting.detail(
            id,
            context(cycle, cycle.nextReadOrdinal(), FIRST.plusSeconds(60), olderPublication),
            SportingObservation.Facts.builder()
                .result(
                    JsonNullable.of(
                        new SportingObservation.Result(ResultStateEnum.PROVISIONAL, 1, 0, null)))
                .build());
    JsonNode read = read("/matches/" + id);

    // Then
    assertThat(outcome.outcome()).isEqualTo(ObservationOutcomeEnum.ACCEPTED);
    assertThat(read.at("/match/result/state").asString()).isEqualTo("provisional");
    assertThat(read.at("/match/result/homeSets").asInt()).isEqualTo(1);
    assertThat(
            read.get("documents")
                .valueStream()
                .map(document -> document.get("kind").asString())
                .toList())
        .containsExactly("information");
    assertThat(
            runtime.sql.queryForObject(
                "SELECT result_published_at FROM sporting_match WHERE id=?", Instant.class, id))
        .isEqualTo(olderPublication);
  }

  @Test
  @DisplayName(
      "A stale whole detail cannot withdraw a result or fill missing public document facts")
  void rejectsStaleWholeDetail() {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    long older = cycle.nextReadOrdinal();
    UUID id =
        sporting
            .calendar(
                POOL,
                context(cycle, cycle.nextReadOrdinal(), FIRST, null),
                calendar(
                    SportingObservation.Facts.builder()
                        .localDate(JsonNullable.of(DATE))
                        .result(
                            JsonNullable.of(
                                new SportingObservation.Result(ResultStateEnum.FINAL, 3, 1, null)))
                        .build()))
            .outcomes()
            .getFirst()
            .resourceId();

    // When
    SportingObservation.Outcome stale =
        sporting.detail(
            id,
            context(cycle, older, FIRST.plusSeconds(60), PUBLISHED),
            documents()
                .result(JsonNullable.of(null))
                .venueName(JsonNullable.of("Late venue"))
                .build());
    JsonNode read = read("/matches/" + id);

    // Then
    assertThat(stale.outcome()).isEqualTo(ObservationOutcomeEnum.STALE);
    assertThat(read.at("/match/result/homeSets").asInt()).isEqualTo(3);
    assertThat(read.at("/match/result/awaySets").asInt()).isEqualTo(1);
    assertThat(read.has("venueName")).isFalse();
    assertThat(read.get("documents").isEmpty()).isTrue();
  }

  @Test
  @DisplayName(
      "An unusable set detail leaves the official overall score and independent venue usable")
  void isolatesContradictorySets() {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);

    // When
    UUID id =
        sporting
            .calendar(
                POOL,
                context(cycle, cycle.nextReadOrdinal(), FIRST, null),
                calendar(
                    SportingObservation.Facts.builder()
                        .localDate(JsonNullable.of(DATE))
                        .result(
                            JsonNullable.of(
                                new SportingObservation.Result(ResultStateEnum.FINAL, 3, 1, null)))
                        .sets(JsonNullable.of(List.of(new SportingObservation.SetScore(25, 20))))
                        .venueName(JsonNullable.of("Synthetic gym"))
                        .build()))
            .outcomes()
            .getFirst()
            .resourceId();
    JsonNode read = read("/matches/" + id);

    // Then
    assertThat(read.at("/match/result/homeSets").asInt()).isEqualTo(3);
    assertThat(read.at("/match/result/awaySets").asInt()).isEqualTo(1);
    assertThat(read.has("sets")).isFalse();
    assertThat(read.get("venueName").asString()).isEqualTo("Synthetic gym");
  }

  @Test
  @DisplayName(
      "Result withdrawal removes set detail and gates retained document references until restoration")
  void reappliesDocumentEligibility() {
    // Given
    professionalScope();
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    UUID id =
        sporting
            .calendar(
                POOL,
                context(cycle, cycle.nextReadOrdinal(), FIRST, null),
                calendar(
                    documents()
                        .result(
                            JsonNullable.of(
                                new SportingObservation.Result(ResultStateEnum.FINAL, 1, 0, null)))
                        .sets(JsonNullable.of(List.of(new SportingObservation.SetScore(25, 20))))
                        .build()))
            .outcomes()
            .getFirst()
            .resourceId();

    // When
    sporting.detail(
        id,
        context(cycle, cycle.nextReadOrdinal(), FIRST.plusSeconds(60), null),
        SportingObservation.Facts.builder().result(JsonNullable.of(null)).build());
    JsonNode withdrawn = read("/matches/" + id);

    // Then
    assertThat(withdrawn.at("/match").has("result")).isFalse();
    assertThat(withdrawn.has("sets")).isFalse();
    assertThat(
            withdrawn
                .get("documents")
                .valueStream()
                .map(document -> document.get("kind").asString())
                .toList())
        .containsExactly("information");
    for (String kind : List.of("scoresheet", "statistics")) {
      assertThatThrownBy(() -> read("/matches/" + id + "/documents/" + kind))
          .isInstanceOfSatisfying(
              HttpClientErrorException.class,
              failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    // When
    sporting.detail(
        id,
        context(cycle, cycle.nextReadOrdinal(), FIRST.plusSeconds(120), null),
        SportingObservation.Facts.builder()
            .result(
                JsonNullable.of(new SportingObservation.Result(ResultStateEnum.FINAL, 1, 0, null)))
            .build());
    JsonNode restored = read("/matches/" + id);

    // Then
    assertThat(restored.at("/match/id").asString()).isEqualTo(id.toString());
    assertThat(
            restored
                .get("documents")
                .valueStream()
                .map(document -> document.get("kind").asString())
                .toList())
        .containsExactly("information", "scoresheet", "statistics");
    assertThat(restored.has("sets")).isFalse();
    assertThat(
            runtime.sql.queryForObject(
                "SELECT documents_observed_at FROM sporting_match WHERE id=?", Instant.class, id))
        .isEqualTo(FIRST);
  }

  @Test
  @DisplayName("Named information-sheet withdrawal preserves the other accepted match facts")
  void withdrawsEstablishedInformationSheet() {
    // Given
    professionalScope();
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    UUID id =
        sporting
            .calendar(
                POOL,
                context(cycle, cycle.nextReadOrdinal(), FIRST, PUBLISHED),
                calendar(
                    documents()
                        .result(
                            JsonNullable.of(
                                new SportingObservation.Result(ResultStateEnum.FINAL, 1, 0, null)))
                        .sets(JsonNullable.of(List.of(new SportingObservation.SetScore(25, 20))))
                        .build()))
            .outcomes()
            .getFirst()
            .resourceId();
    Instant withdrawnAt = FIRST.plusSeconds(60);

    // When
    SportingObservation.Outcome outcome =
        sporting.detail(
            id,
            context(cycle, cycle.nextReadOrdinal(), withdrawnAt, null),
            SportingObservation.Facts.builder().informationSheet(JsonNullable.of(null)).build());
    JsonNode read = read("/matches/" + id);

    // Then
    assertThat(outcome.outcome()).isEqualTo(ObservationOutcomeEnum.ACCEPTED);
    assertThat(
            read.get("documents")
                .valueStream()
                .map(document -> document.get("kind").asString())
                .toList())
        .containsExactly("scoresheet", "statistics");
    assertThatThrownBy(() -> read("/matches/" + id + "/documents/information"))
        .isInstanceOfSatisfying(
            HttpClientErrorException.class,
            failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    assertThat(read.at("/match/schedule/observedAt").asString()).isEqualTo(FIRST.toString());
    assertThat(read.at("/match/result/observedAt").asString()).isEqualTo(FIRST.toString());
    assertThat(read.at("/sets/observedAt").asString()).isEqualTo(FIRST.toString());
    assertThat(
            runtime.sql.queryForObject(
                "SELECT documents_observed_at FROM sporting_match WHERE id=?", Instant.class, id))
        .isEqualTo(withdrawnAt);
  }

  @Test
  @DisplayName(
      "Rescheduling retains the qualified information code and private document attribution")
  void preservesDocumentAssociation() {
    // Given
    professionalScope();
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    UUID id =
        sporting
            .calendar(
                POOL,
                context(cycle, cycle.nextReadOrdinal(), FIRST, null),
                calendar(documents().build()))
            .outcomes()
            .getFirst()
            .resourceId();

    // When
    sporting.calendar(
        POOL,
        context(cycle, cycle.nextReadOrdinal(), FIRST.plusSeconds(60), null),
        calendar(
            SportingObservation.Facts.builder()
                .localDate(JsonNullable.of(DATE.plusDays(7)))
                .build()));
    JsonNode read = read("/matches/" + id);

    // Then
    assertThat(read.at("/match/id").asString()).isEqualTo(id.toString());
    assertThat(read.at("/match/schedule/localDate").asString())
        .isEqualTo(DATE.plusDays(7).toString());
    assertThat(
            read.get("documents")
                .valueStream()
                .map(document -> document.get("kind").asString())
                .toList())
        .containsExactly("information");
    assertThat(
            runtime.sql.queryForObject(
                "SELECT document_match_code FROM sporting_match WHERE id=?", String.class, id))
        .isEqualTo("PRIVATE-CODE");
    assertThat(
            runtime.sql.queryForObject(
                "SELECT documents_observed_at FROM sporting_match WHERE id=?", Instant.class, id))
        .isEqualTo(FIRST);
    assertThat(read.toString())
        .doesNotContain("PRIVATE-CODE", "private-sheet", "private-statistics");
  }

  @Test
  @DisplayName(
      "FFVB rows keep published order across conflicting printed ranks and partial statistics")
  void preservesOfficialRows() {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    sporting.calendar(
        POOL,
        context(cycle, cycle.nextReadOrdinal(), FIRST, null),
        calendar(SportingObservation.Facts.builder().localDate(JsonNullable.of(DATE)).build()));
    String html =
        """
        <form method='post' action='vbspo_calendrier_export.php'>
          <input name='cal_saison' value='2026/2027'>
          <input name='cal_codent' value='SYNTHETIC'>
          <input name='cal_codpoule' value='POOL'>
          <input name='cal_coddiv' value=''>
          <input name='cal_codtour' value=''>
          <input name='typ_edition' value='E'>
          <input name='type' value='RES'>
          <input name='rech_equipe' value=''>
        </form>
        <table>
          <tr><td></td><td></td><td>Points</td><td>Jou.</td><td>Coeff.S</td></tr>
          <tr><td>2.</td><td>Visitor</td><td>3</td><td></td><td>MAX</td></tr>
          <tr><td>2.</td><td>Home</td><td>9</td><td>3</td><td></td></tr>
          <tr><td></td><td>Unranked</td><td></td><td></td><td></td></tr>
          <tr><td>1.</td><td>Away</td><td>9</td><td>4</td><td></td></tr>
        </table>
        """;
    FfvbPage page =
        new FfvbPage(
            html.getBytes(Charset.forName("windows-1252")),
            URI.create(
                "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?calend=COMPLET"),
            new FfvbScope("2026/2027", "SYNTHETIC", "COMP", "POOL", null, null));

    // When
    SportingObservation.Standings table = new FfvbStandingsParser().parse(page);
    sporting.standings(POOL, context(cycle, cycle.nextReadOrdinal(), FIRST, PUBLISHED), table);
    JsonNode read = read("/pools/" + POOL + "/standings");
    JsonNode participants = read("/pools/" + POOL + "/participants");

    // Then
    assertThat(read.get("availability").asString()).isEqualTo("available");
    assertThat(read.get("columns").valueStream().map(JsonNode::asString).toList())
        .containsExactly("Points", "Jou.", "Coeff.S");
    assertThat(read.get("rows").valueStream().map(row -> row.get("sourceName").asString()).toList())
        .containsExactly("Visitor", "Home", "Unranked", "Away");
    assertThat(read.at("/rows/0/position").asInt()).isEqualTo(2);
    assertThat(read.at("/rows/1/position").asInt()).isEqualTo(2);
    assertThat(read.at("/rows/2").has("position")).isFalse();
    assertThat(read.at("/rows/3/position").asInt()).isEqualTo(1);
    assertThat(read.at("/rows/0/statistics/Points").asString()).isEqualTo("3");
    assertThat(read.at("/rows/0/statistics/Coeff.S").asString()).isEqualTo("MAX");
    assertThat(read.at("/rows/0/statistics").has("Jou.")).isFalse();
    assertThat(read.at("/rows/2/statistics").isEmpty()).isTrue();
    assertThat(read.at("/rows/0").has("team")).isFalse();
    assertThat(read.at("/rows/2").has("team")).isFalse();
    assertThat(read.at("/rows/1/team/name").asString()).isEqualTo("Home");
    assertThat(participants.get("items").size()).isEqualTo(2);
    assertThat(runtime.sql.queryForObject("SELECT COUNT(*) FROM sporting_team", Integer.class))
        .isEqualTo(2);
  }

  @Test
  @DisplayName("LNV tables without printed ranks replace stored rows when only order changes")
  void replacesRanklessStandingsInPublishedOrder() {
    // Given
    professionalScope();
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    sporting.calendar(
        POOL,
        context(cycle, cycle.nextReadOrdinal(), FIRST, null),
        calendar(SportingObservation.Facts.builder().localDate(JsonNullable.of(DATE)).build()));
    URI url =
        URI.create("https://lnv-web.dataproject.com/CompetitionStandings.aspx?ID=901&PID=902");
    String html =
        """
        <div id='Content_Main_903'><table class='rgMasterTable'>
          <thead><tr><th>Equipe</th><th>Points</th></tr></thead>
          <tbody>%s%s%s</tbody>
        </table></div>
        """;
    String visitor = "<tr><td>Visitor</td><td>3</td></tr>";
    String home = "<tr><td>Home</td><td>9</td></tr>";
    String away = "<tr><td>Away</td><td>9</td></tr>";
    LnvStandingsParser parser = new LnvStandingsParser();
    sporting.standings(
        POOL,
        context(cycle, cycle.nextReadOrdinal(), FIRST, PUBLISHED),
        parser.parse(
            LnvPage.parse(
                html.formatted(visitor, home, away).getBytes(StandardCharsets.UTF_8), url),
            "903"));
    JsonNode initial = read("/pools/" + POOL + "/standings");

    // When
    Instant refreshedAt = FIRST.plusSeconds(60);
    SportingObservation.Outcome outcome =
        sporting.standings(
            POOL,
            context(cycle, cycle.nextReadOrdinal(), refreshedAt, PUBLISHED),
            parser.parse(
                LnvPage.parse(
                    html.formatted(home, away, visitor).getBytes(StandardCharsets.UTF_8), url),
                "903"));
    JsonNode refreshed = read("/pools/" + POOL + "/standings");

    // Then
    assertThat(initial.get("availability").asString()).isEqualTo("available");
    assertThat(
            initial.get("rows").valueStream().map(row -> row.get("sourceName").asString()).toList())
        .containsExactly("Visitor", "Home", "Away");
    assertThat(initial.get("rows").valueStream().toList()).noneMatch(row -> row.has("position"));
    assertThat(initial.at("/rows/0").has("team")).isFalse();
    assertThat(initial.at("/rows/1/team/name").asString()).isEqualTo("Home");
    assertThat(initial.at("/rows/0/statistics/Points").asString()).isEqualTo("3");
    assertThat(outcome.outcome()).isEqualTo(ObservationOutcomeEnum.ACCEPTED);
    assertThat(refreshed.get("observedAt").asString()).isEqualTo(refreshedAt.toString());
    assertThat(refreshed.get("rows").valueStream().toList())
        .containsExactly(initial.at("/rows/1"), initial.at("/rows/2"), initial.at("/rows/0"));
    assertThat(
            runtime.sql.queryForList(
                "SELECT source_name FROM sporting_standing_row WHERE pool_id=? ORDER BY row_index",
                String.class,
                POOL))
        .containsExactly("Home", "Away", "Visitor");
  }

  @Test
  @DisplayName("An official row loses only its team link after calendar participation is withdrawn")
  void unlinksWithdrawnParticipant() {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    sporting
        .calendar(
            POOL,
            context(cycle, cycle.nextReadOrdinal(), FIRST, null),
            calendar(SportingObservation.Facts.builder().localDate(JsonNullable.of(DATE)).build()))
        .outcomes()
        .getFirst()
        .resourceId();
    sporting.standings(
        POOL,
        context(cycle, cycle.nextReadOrdinal(), FIRST, null),
        new SportingObservation.Standings(
            StandingsPublicationStateEnum.PUBLISHED,
            List.of("Points"),
            List.of(new SportingObservation.Standing("Home", null, 7, Map.of("Points", "12")))));
    JsonNode linked = read("/pools/" + POOL + "/standings");
    assertThat(linked.at("/rows/0").has("team")).isTrue();

    // When
    sporting.calendar(
        POOL,
        context(cycle, cycle.nextReadOrdinal(), FIRST.plusSeconds(60), null),
        new SportingObservation.Calendar(
            true,
            List.of(
                new SportingObservation.Match(
                    "M2",
                    new SportingObservation.Team("Next home", "NEXT", "000194", "Next club"),
                    new SportingObservation.Team("Away", "AWAY", "000193", "Away club"),
                    SportingObservation.Facts.builder().localDate(JsonNullable.of(DATE)).build(),
                    null)),
            List.of(),
            List.of()));
    JsonNode unlinked = read("/pools/" + POOL + "/standings");

    // Then
    assertThat(unlinked.at("/rows/0").has("team")).isFalse();
    assertThat(unlinked.at("/rows/0/sourceName").asString()).isEqualTo("Home");
    assertThat(unlinked.at("/rows/0/position").asInt()).isEqualTo(7);
    assertThat(unlinked.at("/rows/0/statistics/Points").asString()).isEqualTo("12");
    assertThat(unlinked.get("observedAt")).isEqualTo(linked.get("observedAt"));
  }

  @Test
  @DisplayName("Qualified non-publication retains the usable table's original public freshness")
  void retainsTableAfterNonPublication() {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    sporting.standings(
        POOL,
        context(cycle, cycle.nextReadOrdinal(), FIRST, PUBLISHED),
        new SportingObservation.Standings(
            StandingsPublicationStateEnum.PUBLISHED,
            List.of("Ratio"),
            List.of(
                new SportingObservation.Standing("Retained", null, null, Map.of("Ratio", "∞")))));

    // When
    sporting.standings(
        POOL,
        context(cycle, cycle.nextReadOrdinal(), FIRST.plusSeconds(60), null),
        new SportingObservation.Standings(
            StandingsPublicationStateEnum.NOT_PUBLISHED, List.of(), List.of()));
    JsonNode read = read("/pools/" + POOL + "/standings");

    // Then
    assertThat(read.get("availability").asString()).isEqualTo("available");
    assertThat(read.get("observedAt").asString()).isEqualTo(FIRST.toString());
    assertThat(read.at("/rows/0/sourceName").asString()).isEqualTo("Retained");
    assertThat(read.at("/rows/0/statistics/Ratio").asString()).isEqualTo("∞");
  }

  @Test
  @DisplayName(
      "Ordinary unavailable and unreadable acquisition retains accepted details, calendar and table")
  void retainsSportingTruthThroughOrdinaryProviderFailures() {
    // Given: independently accepted groups have their own observation and publication timestamps.
    CollectorLifecycle.AdmittedCycle initial = lifecycle.admit(CONTROL, null, 0, null);
    UUID match =
        sporting
            .calendar(
                POOL,
                context(initial, initial.nextReadOrdinal(), FIRST, PUBLISHED),
                calendar(
                    SportingObservation.Facts.builder().localDate(JsonNullable.of(DATE)).build()))
            .outcomes()
            .getFirst()
            .resourceId();
    sporting.detail(
        match,
        context(
            initial, initial.nextReadOrdinal(), FIRST.plusSeconds(30), PUBLISHED.plusSeconds(30)),
        SportingObservation.Facts.builder()
            .result(
                JsonNullable.of(new SportingObservation.Result(ResultStateEnum.FINAL, 3, 1, null)))
            .venueName(JsonNullable.of("Synthetic retained venue"))
            .build());
    sporting.standings(
        POOL,
        context(
            initial, initial.nextReadOrdinal(), FIRST.plusSeconds(60), PUBLISHED.plusSeconds(60)),
        new SportingObservation.Standings(
            StandingsPublicationStateEnum.PUBLISHED,
            List.of("Points"),
            List.of(new SportingObservation.Standing("Home", null, 1, Map.of("Points", "9")))));
    lifecycle.complete(initial, Instant.now());
    JsonNode accepted = read("/matches/" + match);
    JsonNode calendar =
        read("/matches?poolId=" + POOL + "&category=completed&timeZone=Europe/Paris").get("days");
    JsonNode table = read("/pools/" + POOL + "/standings");
    Map<String, Object> freshness =
        runtime.sql.queryForMap(
            "SELECT schedule_observed_at,schedule_published_at,result_observed_at,result_published_at FROM sporting_match WHERE id=?",
            match);
    Map<String, Object> standingsFreshness =
        runtime.sql.queryForMap(
            "SELECT table_observed_at,table_published_at FROM sporting_standings WHERE pool_id=?",
            POOL);
    assertThat(accepted.at("/match/schedule/observedAt").asString()).isEqualTo(FIRST.toString());
    assertThat(accepted.at("/match/result/observedAt").asString())
        .isEqualTo(FIRST.plusSeconds(30).toString());
    assertThat(table.get("observedAt").asString()).isEqualTo(FIRST.plusSeconds(60).toString());
    assertThat(calendar.isEmpty()).isFalse();

    ProviderHttpClient provider = mock(ProviderHttpClient.class);
    Clock clock = Clock.systemUTC();
    FfvbAcquisition acquisition =
        new FfvbObservationReader(
            provider, new FfvbCalendarParser(), new FfvbStandingsParser(), clock);
    CollectPassage passage =
        new CollectPassage(
            backend,
            sporting,
            CompetitionSourceFixture.sources(
                CompetitionSourceFixture.unavailableCatalogs(),
                acquisition,
                mock(LnvAcquisition.class),
                lifecycle,
                clock,
                new FfvbPassageActivity()),
            mock(ClubSheets.class),
            mock(ClubGeocoder.class),
            lifecycle,
            clock,
            new CollectionStageMapperImpl(),
            new SimpleMeterRegistry(),
            Tracer.NOOP);

    UUID operator = UUID.fromString("00000000-0000-4000-8000-000000000212");
    runtime.sql.update("DELETE FROM account WHERE id=?", operator);
    runtime.sql.update(
        "INSERT INTO account(id,issuer,subject,username,email) VALUES (?, ?, 'issue212', 'issue212', 'synthetic@example.invalid')",
        operator,
        runtime.issuer());
    runtime.sql.update(
        "INSERT INTO account_permission(account_id,permission) VALUES (?,'collection.manage')",
        operator);
    String authorization = "Bearer " + runtime.mobileToken("issue212");
    for (String failure : List.of("technical", "structure")) {
      // When: the ordinary reader first fails to obtain bytes, then refuses unreadable HTML.
      org.mockito.Mockito.doAnswer(
              call -> {
                if (failure.equals("technical")) {
                  throw new java.io.UncheckedIOException(
                      new java.io.IOException("Synthetic unavailable source"));
                }
                return new ProviderResponse(
                    "<html>unreadable synthetic content</html>".getBytes(StandardCharsets.UTF_8),
                    call.getArgument(0));
              })
          .when(provider)
          .page(any());
      // Request each ordinary pass through F01 instead of bypassing its failure cadence in SQL.
      publicReads
          .post()
          .uri("/administration/collection-controls/" + CONTROL + "/requests")
          .header("Authorization", authorization)
          .retrieve()
          .toBodilessEntity();
      CollectionBackend.ControlWork requested =
          lifecycle.work().controls().stream()
              .filter(control -> control.id().equals(CONTROL))
              .findFirst()
              .orElseThrow();
      CollectorLifecycle.AdmittedCycle cycle =
          lifecycle.admit(CONTROL, null, requested.revision(), requested.requestId());
      passage.execute(cycle);

      // Then: acquisition fails operationally, without any successful integration or inferred
      // absence.
      List<Map<String, Object>> outcomes =
          runtime.sql.queryForList(
              "SELECT stage,outcome,reason_type FROM collection_result WHERE scope_id=? AND phase='ACQUISITION' ORDER BY stage",
              POOL);
      assertThat(outcomes)
          .hasSize(2)
          .allSatisfy(
              outcome -> {
                assertThat(outcome.get("outcome")).isEqualTo("FAILED");
                assertThat(outcome.get("reason_type"))
                    .isEqualTo("urn:blockout:acquisition:" + failure);
              });
      assertThat(outcomes)
          .extracting(outcome -> outcome.get("stage"))
          .containsExactly("CALENDAR", "STANDINGS");
      assertThat(
              runtime.sql.queryForObject(
                  "SELECT COUNT(*) FROM collection_result WHERE scope_id=? AND phase='INTEGRATION'",
                  Integer.class,
                  POOL))
          .isZero();
      for (int reread = 0; reread < 2; reread++) {
        assertThat(read("/matches/" + match)).isEqualTo(accepted);
        assertThat(
                read("/matches?poolId=" + POOL + "&category=completed&timeZone=Europe/Paris")
                    .get("days"))
            .isEqualTo(calendar);
        JsonNode retained = read("/pools/" + POOL + "/standings");
        assertThat(retained.get("availability").asString()).isEqualTo("available");
        assertThat(retained.get("observedAt")).isEqualTo(table.get("observedAt"));
        assertThat(retained.get("rows")).isEqualTo(table.get("rows"));
      }
      assertThat(
              runtime.sql.queryForMap(
                  "SELECT schedule_observed_at,schedule_published_at,result_observed_at,result_published_at FROM sporting_match WHERE id=?",
                  match))
          .isEqualTo(freshness);
      assertThat(
              runtime.sql.queryForMap(
                  "SELECT table_observed_at,table_published_at FROM sporting_standings WHERE pool_id=?",
                  POOL))
          .isEqualTo(standingsFreshness);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName(
      "A failed standings acquisition preserves the last usable table or stays unavailable")
  void preservesStandingsAfterFailure(boolean retainedTable) {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    if (retainedTable) {
      sporting.standings(
          POOL,
          context(cycle, cycle.nextReadOrdinal(), FIRST, null),
          new SportingObservation.Standings(
              StandingsPublicationStateEnum.PUBLISHED,
              List.of("Points"),
              List.of(
                  new SportingObservation.Standing("Retained", null, 4, Map.of("Points", "7")))));
    }

    // When
    backend.record(
        cycle.getCycle().id(),
        new CollectionBackend.Result(
            POOL,
            CollectionStageEnum.STANDINGS,
            CollectionPhaseEnum.ACQUISITION,
            cycle.nextReadOrdinal(),
            FIRST.plusSeconds(60),
            CollectionOutcomeEnum.FAILED,
            URI.create("https://blockout.app/problems/source-unavailable"),
            null,
            null,
            null));
    JsonNode read = read("/pools/" + POOL + "/standings");

    // Then
    assertThat(read.get("availability").asString())
        .isEqualTo(retainedTable ? "available" : "unavailable");
    if (retainedTable) {
      assertThat(read.get("observedAt").asString()).isEqualTo(FIRST.toString());
      assertThat(read.at("/rows/0/sourceName").asString()).isEqualTo("Retained");
      assertThat(read.at("/rows/0/position").asInt()).isEqualTo(4);
      assertThat(read.at("/rows/0/statistics/Points").asString()).isEqualTo("7");
    } else {
      assertThat(read.has("observedAt")).isFalse();
      assertThat(read.get("rows").isEmpty()).isTrue();
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("No table, qualified non-publication and a published empty table remain distinct")
  void distinguishesStandingsAvailability(boolean retainedTable) {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    JsonNode unavailable = read("/pools/" + POOL + "/standings");
    if (retainedTable) {
      sporting.standings(
          POOL,
          context(cycle, cycle.nextReadOrdinal(), FIRST.minusSeconds(60), PUBLISHED),
          new SportingObservation.Standings(
              StandingsPublicationStateEnum.PUBLISHED,
              List.of("Points"),
              List.of(
                  new SportingObservation.Standing("Retained", null, 1, Map.of("Points", "9")))));
    }

    // When
    sporting.standings(
        POOL,
        context(cycle, cycle.nextReadOrdinal(), FIRST, null),
        new SportingObservation.Standings(
            StandingsPublicationStateEnum.NOT_PUBLISHED, List.of(), List.of()));
    JsonNode unpublished = read("/pools/" + POOL + "/standings");
    sporting.standings(
        POOL,
        context(cycle, cycle.nextReadOrdinal(), FIRST.plusSeconds(60), null),
        new SportingObservation.Standings(
            StandingsPublicationStateEnum.PUBLISHED, List.of(), List.of()));
    JsonNode empty = read("/pools/" + POOL + "/standings");

    // Then
    assertThat(unavailable.get("availability").asString()).isEqualTo("unavailable");
    assertThat(unavailable.has("observedAt")).isFalse();
    assertThat(unpublished.get("availability").asString())
        .isEqualTo(retainedTable ? "available" : "not-published");
    if (retainedTable) {
      assertThat(unpublished.get("observedAt").asString())
          .isEqualTo(FIRST.minusSeconds(60).toString());
      assertThat(unpublished.at("/rows/0/sourceName").asString()).isEqualTo("Retained");
    } else {
      assertThat(unpublished.has("observedAt")).isFalse();
    }
    assertThat(empty.get("availability").asString()).isEqualTo("available");
    assertThat(empty.get("observedAt").asString()).isEqualTo(FIRST.plusSeconds(60).toString());
    assertThat(empty.get("rows").isEmpty()).isTrue();
  }

  /**
   * Uses qualified LNV fixture identity before admission; no professional club mapping is invented.
   */
  private void professionalScope() {
    runtime.sql.update("UPDATE sporting_pack SET provider='LNV'");
    runtime.sql.update("UPDATE sporting_pool SET provider='LNV'");
    runtime.sql.update("UPDATE collection_source_binding SET provider='LNV'");
    runtime.sql.update("UPDATE collection_control SET family='LNV' WHERE id=?", CONTROL);
  }

  /**
   * Supplies synthetic qualified private locators; these tests never request eligible PDF bytes.
   *
   * @return date and distinct document proposals without a result
   */
  private SportingObservation.Facts.FactsBuilder documents() {
    return SportingObservation.Facts.builder()
        .localDate(JsonNullable.of(DATE))
        .informationSheet(
            JsonNullable.of(
                new SportingObservation.InformationSheet("2026/2027", "AALNV", "PRIVATE-CODE")))
        .scoresheetUrl(
            JsonNullable.of(URI.create("https://lnv-web.dataproject.com/private-sheet.pdf")))
        .statisticsUrl(
            JsonNullable.of(URI.create("https://lnv-web.dataproject.com/private-statistics.pdf")));
  }

  /**
   * Names the one-match calendar with exact participant identity for either fixture source.
   *
   * @param facts scenario-defining optional facts
   * @return complete synthetic observation without a fabricated provider response
   */
  private SportingObservation.Calendar calendar(SportingObservation.Facts facts) {
    return new SportingObservation.Calendar(
        true,
        List.of(
            new SportingObservation.Match(
                "M1",
                new SportingObservation.Team("Home", "HOME", "000192", "Home club"),
                new SportingObservation.Team("Away", "AWAY", "000193", "Away club"),
                facts,
                null)),
        List.of(),
        List.of());
  }

  /**
   * Carries source attribution without deriving publication time from observation time.
   *
   * @param cycle actual admitted scope and order owner
   * @param ordinal allocated before this interpreted read
   * @param observed actual synthetic observation instant
   * @param published supplied source publication instant, or null when unknown
   * @return application input mapped by the production generated-client adapter
   */
  private SportingObservation.Context context(
      CollectorLifecycle.AdmittedCycle cycle, long ordinal, Instant observed, Instant published) {
    return new SportingObservation.Context(cycle.getCycle().id(), ordinal, observed, published);
  }

  /** Aligns the shared provider fixture with this suite's admitted synthetic pool. */
  private String ffvbCalendarHtml() throws IOException {
    return new ClassPathResource("acquisition/ffvb/calendar.html")
        .getContentAsString(StandardCharsets.UTF_8)
        .replace("ABCCS", FFVB_SCOPE.organizerReference())
        .replace("TST", FFVB_SCOPE.poolReference());
  }

  /** Qualifies the fixture against the ordinary FFVB calendar URL and parser charset. */
  private FfvbPage ffvbPage(String html) {
    return new FfvbPage(
        html.getBytes(FFVB_CHARSET),
        URI.create("https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?calend=COMPLET"),
        FFVB_SCOPE);
  }

  /** Submits the next FFVB export with a second match whose date stays fixed. */
  private SportingObservation.CalendarOutcome submitFfvbDate(
      CollectorLifecycle.AdmittedCycle cycle, FfvbPage page, String date, String result) {
    long ordinal = cycle.nextReadOrdinal();
    String csv =
        """
        Entité;Jo;Match;Date;Heure;EQA_no;EQA_nom;EQB_no;EQB_nom;Set;Score;Total;Salle;Arb1;Arb2;
        SYNTHETIC;01;POOL001;%s;20:00;000192;Home;000193;Away;%s;;;;;;
        SYNTHETIC;02;POOL002;2026-10-25;20:00;000193;Away;000192;Home;;;;;;;
        """
            .formatted(date, result);
    return sporting.calendar(
        POOL,
        context(cycle, ordinal, FIRST.plusSeconds(ordinal), null),
        new FfvbCalendarParser().parse(csv.getBytes(FFVB_CHARSET), page));
  }

  /** Uses independently qualified calendar context for a synthetic FFVB observation. */
  private SportingObservation.Calendar specialFfvbCalendar(
      FfvbPage page, String notation, String points) {
    return ffvbCalendar(page, "000192;Home;000193;Away", notation, points);
  }

  private SportingObservation.Calendar ffvbCalendar(
      FfvbPage page, String teams, String notation, String points) {
    String csv =
        """
        Entité;Jo;Match;Date;Heure;EQA_no;EQA_nom;EQB_no;EQB_nom;Set;Score;Total;Salle;Arb1;Arb2;
        SYNTHETIC;01;POOL001;2026-10-24;20:00;%s;%s;%s;;;;;
        SYNTHETIC;02;POOL002;2026-10-25;00:00;000193;Away;;xxxxx;;;;;;;
        """
            .formatted(teams, notation, points);
    return new FfvbCalendarParser().parse(csv.getBytes(FFVB_CHARSET), page);
  }

  /** Extracts ordered public points without assigning a winner to an administrative result. */
  private List<SportingObservation.SetScore> setPoints(JsonNode response) {
    return response
        .at("/sets/items")
        .valueStream()
        .map(
            set ->
                new SportingObservation.SetScore(set.get("home").asInt(), set.get("away").asInt()))
        .toList();
  }

  /**
   * Reads real F03 response bytes without a fabricated/generated response object.
   *
   * @param path backend-owned public resource
   * @return parsed HTTP representation
   * @throws HttpClientErrorException for current admission or resource refusals
   */
  private JsonNode read(String path) {
    String body = publicReads.get().uri(path).retrieve().body(String.class);
    return transport.api().getJsonMapper().readTree(body);
  }
}
