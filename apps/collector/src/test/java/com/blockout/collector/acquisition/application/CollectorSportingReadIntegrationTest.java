package com.blockout.collector.acquisition.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.blockout.collector.acquisition.application.FfvbControlFixture.Read;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationClient;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationMapperImpl;
import com.blockout.collector.acquisition.lnv.LnvAcquisition;
import com.blockout.collector.acquisition.lnv.LnvPage;
import com.blockout.collector.acquisition.lnv.LnvStandingsParser;
import com.blockout.collector.generated.ingestion.api.SportingApi;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ResultStateEnum;
import com.blockout.collector.generated.ingestion.model.StandingsPublicationStateEnum;
import com.blockout.collector.ingestion.IngestionTestClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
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
 * executable backend's generated interfaces and actual F03 HTTP reads. FFVB cases start from
 * synthetic sporting observations. The retention scenario controls the LNV reader at its port. PDF
 * delivery and live provider behavior need separate verification.
 */
@EnabledIfSystemProperty(named = "blockout.qualify-collector-sporting", matches = "true")
@DisplayName("Generated sporting facts through actual public read consumers")
class CollectorSportingReadIntegrationTest {
  private static final UUID POOL = UUID.fromString("00000000-0000-4000-8000-000000000195");
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000197");
  private static final Instant FIRST = Instant.parse("2026-10-24T12:00:00Z");
  private static final Instant PUBLISHED = Instant.parse("2026-10-23T12:00:00Z");
  private static final LocalDate DATE = LocalDate.of(2026, 10, 24);
  private static final SportingObservation.Team HOME =
      new SportingObservation.Team("Home", "HOME", "000192", "Home club");
  private static final SportingObservation.Team AWAY =
      new SportingObservation.Team("Away", "AWAY", "000193", "Away club");
  private static final SportingObservation.Result HOME_WIN =
      new SportingObservation.Result(ResultStateEnum.FINAL, 3, 0, null);
  private static CollectorSportingRuntime runtime;
  private IngestionTestClient transport;
  private CollectionBackend backend;
  private SportingBackend sporting;
  private CollectorLifecycle lifecycle;
  private FfvbControlFixture ffvb;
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
    backend = transport.collectionBackend();
    sporting =
        new SportingObservationClient(
            new SportingApi(transport.api()), new SportingObservationMapperImpl());
    lifecycle = new CollectorLifecycle(backend);
    lifecycle.start();
    ffvb = new FfvbControlFixture(backend, lifecycle);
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
  void preservesSpecialNotation(String notation, int count, int home, int away) {
    // Given
    Read initial = ffvbRead(CollectionTargetKindEnum.CALENDAR);
    SportingObservation.Calendar collected = calendar(specialResult(notation).build());

    // When
    UUID id =
        sporting
            .calendar(
                POOL, initial.context(POOL, CollectionTargetKindEnum.CALENDAR, FIRST), collected)
            .outcomes()
            .getFirst()
            .resourceId();
    JsonNode read = read("/matches/" + id);

    // Then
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
  void preservesPublishedSpecialSetPoints(String notation) {
    // Given
    Read initial = ffvbRead(CollectionTargetKindEnum.CALENDAR);
    SportingObservation.Calendar omitted = calendar(specialResult(notation).build());
    List<SportingObservation.SetScore> points =
        List.of(
            new SportingObservation.SetScore(26, 24),
            new SportingObservation.SetScore(21, 25),
            new SportingObservation.SetScore(15, 8));
    SportingObservation.Calendar withPoints =
        calendar(specialResult(notation).sets(JsonNullable.of(points)).build());
    Instant pointsObserved = FIRST.plusSeconds(60);
    UUID id =
        sporting
            .calendar(
                POOL, initial.context(POOL, CollectionTargetKindEnum.CALENDAR, FIRST), omitted)
            .outcomes()
            .getFirst()
            .resourceId();

    initial.finish();

    // When
    Read published = ffvbRead(CollectionTargetKindEnum.CALENDAR);
    sporting.calendar(
        POOL,
        published.context(POOL, CollectionTargetKindEnum.CALENDAR, pointsObserved),
        withPoints);
    JsonNode withPublishedPoints = read("/matches/" + id);
    published.finish();
    Read omission = ffvbRead(CollectionTargetKindEnum.CALENDAR);

    sporting.calendar(
        POOL,
        omission.context(POOL, CollectionTargetKindEnum.CALENDAR, pointsObserved.plusSeconds(60)),
        omitted);
    JsonNode afterOmission = read("/matches/" + id);

    // Then
    assertThat(setPoints(withPublishedPoints)).containsExactlyElementsOf(points);
    assertThat(afterOmission.at("/sets")).isEqualTo(withPublishedPoints.at("/sets"));
    assertThat(afterOmission.at("/sets/observedAt").asString())
        .isEqualTo(pointsObserved.toString());
    assertThat(afterOmission.at("/match/result/state").asString()).isEqualTo("final");
    assertThat(afterOmission.at("/match/result/specialLabel").asString()).isEqualTo(notation);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("An unknown or omitted kickoff time invents no result, instant or publication time")
  void preservesUnknownFacts(boolean explicitNull) {
    // Given
    Read initial = ffvbRead(CollectionTargetKindEnum.CALENDAR);
    SportingObservation.Facts.FactsBuilder facts =
        SportingObservation.Facts.builder().localDate(JsonNullable.of(DATE));
    if (explicitNull) {
      facts.localTime(JsonNullable.of(null));
    }

    // When
    UUID id =
        sporting
            .calendar(
                POOL,
                initial.context(POOL, CollectionTargetKindEnum.CALENDAR, FIRST),
                calendar(facts.build()))
            .outcomes()
            .getFirst()
            .resourceId();
    JsonNode read = read("/matches/" + id);

    // Then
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
  void acceptsReversedFfvbPoints() {
    // Given
    Read initial = ffvbRead(CollectionTargetKindEnum.CALENDAR);
    SportingObservation.Facts score =
        SportingObservation.Facts.builder()
            .localDate(JsonNullable.of(DATE))
            .result(
                JsonNullable.of(new SportingObservation.Result(ResultStateEnum.FINAL, 2, 0, null)))
            .build();
    SportingObservation.Outcome first =
        sporting
            .calendar(
                POOL,
                initial.context(POOL, CollectionTargetKindEnum.CALENDAR, FIRST),
                calendar(score))
            .outcomes()
            .getFirst();
    Instant later = FIRST.plusSeconds(60);
    List<SportingObservation.SetScore> points =
        List.of(new SportingObservation.SetScore(18, 25), new SportingObservation.SetScore(21, 25));
    SportingObservation.Facts details =
        SportingObservation.Facts.builder()
            .localDate(JsonNullable.of(DATE))
            .sets(JsonNullable.of(points))
            .build();

    initial.finish();

    // When
    Read subsequent = ffvbRead(CollectionTargetKindEnum.CALENDAR);
    SportingObservation.Outcome reversed =
        sporting
            .calendar(
                POOL,
                subsequent.context(POOL, CollectionTargetKindEnum.CALENDAR, later),
                calendar(new SportingObservation.Match("M1", AWAY, HOME, details, null)))
            .outcomes()
            .getFirst();

    // Then
    assertThat(reversed.outcome()).isEqualTo(ObservationOutcomeEnum.ACCEPTED);
    assertThat(reversed.resourceId()).isEqualTo(first.resourceId());
    assertThat(reversed.homeTeamId()).isEqualTo(first.awayTeamId());
    assertThat(reversed.awayTeamId()).isEqualTo(first.homeTeamId());
    assertThat(reversed.finalResultChanged()).isFalse();
    JsonNode read = read("/matches/" + first.resourceId());
    assertThat(read.at("/match/result/awaySets").asInt()).isEqualTo(2);
    assertThat(read.at("/match/result/observedAt").asString()).isEqualTo(FIRST.toString());
    assertThat(setPoints(read)).containsExactlyElementsOf(points);
    assertThat(read.at("/sets/observedAt").asString()).isEqualTo(later.toString());
  }

  @Test
  @DisplayName("FFVB can reschedule, withdraw and restore a match date without losing its result")
  void updatesFfvbDate() {
    // Given
    SportingObservation.Outcome first =
        submitDate(1, JsonNullable.of(DATE), HOME_WIN).outcomes().getFirst();
    String path = "/matches/" + first.resourceId();
    assertThat(read(path).at("/match/schedule/localDate").asString()).isEqualTo("2026-10-24");

    // When
    submitDate(2, JsonNullable.of(DATE.plusDays(2)), null);

    // Then
    JsonNode rescheduled = read(path).at("/match/schedule");
    assertThat(rescheduled.get("localDate").asString()).isEqualTo("2026-10-26");
    assertThat(rescheduled.has("instant")).isTrue();
    submitDate(3, JsonNullable.undefined(), null);
    assertThat(read(path).at("/match/schedule/localDate").asString()).isEqualTo("2026-10-26");

    SportingObservation.CalendarOutcome withdrawn = submitDate(4, JsonNullable.of(null), HOME_WIN);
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
        submitDate(5, JsonNullable.of(DATE.plusDays(4)), null).outcomes().getFirst();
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
  void publishesFfvbDocuments() {
    // Given
    Read initial = ffvbRead(CollectionTargetKindEnum.CALENDAR);
    SportingObservation.Calendar beforeResult = calendar(ffvbDocuments().build());

    // When
    UUID id =
        sporting
            .calendar(
                POOL, initial.context(POOL, CollectionTargetKindEnum.CALENDAR, FIRST), beforeResult)
            .outcomes()
            .getFirst()
            .resourceId();
    JsonNode before = read("/matches/" + id);
    SportingObservation.Calendar withResult =
        calendar(
            SportingObservation.Facts.builder()
                .localDate(JsonNullable.of(DATE))
                .result(JsonNullable.of(HOME_WIN))
                .build());
    initial.finish();
    Read completed = ffvbRead(CollectionTargetKindEnum.CALENDAR);
    sporting.calendar(
        POOL,
        completed.context(POOL, CollectionTargetKindEnum.CALENDAR, FIRST.plusSeconds(30)),
        withResult);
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
  void publishesFfvbDocumentsOnFirstCompletedRead() {
    // Given
    Read initial = ffvbRead(CollectionTargetKindEnum.CALENDAR);
    SportingObservation.Calendar collected =
        calendar(ffvbDocuments().result(JsonNullable.of(HOME_WIN)).build());

    // When
    UUID id =
        sporting
            .calendar(
                POOL, initial.context(POOL, CollectionTargetKindEnum.CALENDAR, FIRST), collected)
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
    Read initial = ffvbRead(CollectionTargetKindEnum.CALENDAR);
    UUID id =
        sporting
            .calendar(
                POOL,
                initial.context(POOL, CollectionTargetKindEnum.CALENDAR, FIRST, PUBLISHED),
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

    initial.finish();

    // When
    Read subsequent = ffvbRead(CollectionTargetKindEnum.CALENDAR);
    SportingObservation.Outcome outcome =
        sporting.detail(
            id,
            subsequent.context(POOL, CollectionTargetKindEnum.CALENDAR, later),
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
    // A detail read ordered before a calendar is a professional acquisition scenario.
    professionalScope();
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
    Read initial = ffvbRead(CollectionTargetKindEnum.CALENDAR);

    // When
    UUID id =
        sporting
            .calendar(
                POOL,
                initial.context(POOL, CollectionTargetKindEnum.CALENDAR, FIRST),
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
    Read initial = ffvbRead(CollectionTargetKindEnum.CALENDAR, CollectionTargetKindEnum.STANDINGS);
    sporting.calendar(
        POOL,
        initial.context(POOL, CollectionTargetKindEnum.CALENDAR, FIRST),
        calendar(SportingObservation.Facts.builder().localDate(JsonNullable.of(DATE)).build()));
    SportingObservation.Standings table =
        new SportingObservation.Standings(
            StandingsPublicationStateEnum.PUBLISHED,
            List.of("Points", "Jou.", "Coeff.S"),
            List.of(
                new SportingObservation.Standing(
                    "Visitor", null, 2, Map.of("Points", "3", "Coeff.S", "MAX")),
                new SportingObservation.Standing(
                    "Home", null, 2, Map.of("Points", "3", "Jou.", "1")),
                new SportingObservation.Standing("Unranked", null, null, Map.of()),
                new SportingObservation.Standing("Away", null, 1, Map.of("Points", "6"))));

    // When
    sporting.standings(
        POOL, initial.context(POOL, CollectionTargetKindEnum.STANDINGS, FIRST, PUBLISHED), table);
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
    Read initial = ffvbRead(CollectionTargetKindEnum.CALENDAR, CollectionTargetKindEnum.STANDINGS);
    sporting
        .calendar(
            POOL,
            initial.context(POOL, CollectionTargetKindEnum.CALENDAR, FIRST),
            calendar(SportingObservation.Facts.builder().localDate(JsonNullable.of(DATE)).build()))
        .outcomes()
        .getFirst()
        .resourceId();
    sporting.standings(
        POOL,
        initial.context(POOL, CollectionTargetKindEnum.STANDINGS, FIRST),
        new SportingObservation.Standings(
            StandingsPublicationStateEnum.PUBLISHED,
            List.of("Points"),
            List.of(new SportingObservation.Standing("Home", null, 7, Map.of("Points", "12")))));
    JsonNode linked = read("/pools/" + POOL + "/standings");
    assertThat(linked.at("/rows/0").has("team")).isTrue();

    initial.finish();

    // When
    Read withdrawn = ffvbRead(CollectionTargetKindEnum.CALENDAR);
    sporting.calendar(
        POOL,
        withdrawn.context(POOL, CollectionTargetKindEnum.CALENDAR, FIRST.plusSeconds(60)),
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
    Read initial = ffvbRead(CollectionTargetKindEnum.STANDINGS);
    sporting.standings(
        POOL,
        initial.context(POOL, CollectionTargetKindEnum.STANDINGS, FIRST, PUBLISHED),
        new SportingObservation.Standings(
            StandingsPublicationStateEnum.PUBLISHED,
            List.of("Ratio"),
            List.of(
                new SportingObservation.Standing("Retained", null, null, Map.of("Ratio", "∞")))));

    initial.finish();

    // When
    Read unpublished = ffvbRead(CollectionTargetKindEnum.STANDINGS);
    sporting.standings(
        POOL,
        unpublished.context(POOL, CollectionTargetKindEnum.STANDINGS, FIRST.plusSeconds(60)),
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
  @DisplayName("Ordinary LNV acquisition failures preserve accepted details, calendar and table")
  void retainsSportingTruthThroughOrdinaryProviderFailures() {
    // Given
    professionalScope();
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

    LnvAcquisition acquisition = mock(LnvAcquisition.class);
    Clock clock = Clock.systemUTC();
    CollectPassage passage =
        new CollectPassage(
            backend,
            sporting,
            CompetitionSourceFixture.sources(
                CompetitionSourceFixture.unavailableCatalogs(), acquisition, lifecycle, clock),
            null,
            null,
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
      // When
      RuntimeException cause =
          failure.equals("technical")
              ? new UncheckedIOException(new IOException("Synthetic unavailable source"))
              : new IllegalArgumentException("Synthetic unsupported publication");
      doThrow(cause).when(acquisition).read(any());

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

      // Then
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
    if (retainedTable) {
      Read initial = ffvbRead(CollectionTargetKindEnum.STANDINGS);
      sporting.standings(
          POOL,
          initial.context(POOL, CollectionTargetKindEnum.STANDINGS, FIRST),
          new SportingObservation.Standings(
              StandingsPublicationStateEnum.PUBLISHED,
              List.of("Points"),
              List.of(
                  new SportingObservation.Standing("Retained", null, 4, Map.of("Points", "7")))));
      initial.finish();
    }

    // When
    SportingObservation.Context failure =
        ffvbRead(CollectionTargetKindEnum.STANDINGS)
            .context(POOL, CollectionTargetKindEnum.STANDINGS, FIRST.plusSeconds(60));
    backend.record(
        failure.cycleId(),
        new CollectionBackend.Result(
            POOL,
            CollectionStageEnum.STANDINGS,
            CollectionPhaseEnum.ACQUISITION,
            failure.readOrdinal(),
            failure.observedAt(),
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
    JsonNode unavailable = read("/pools/" + POOL + "/standings");
    if (retainedTable) {
      Read initial = ffvbRead(CollectionTargetKindEnum.STANDINGS);
      sporting.standings(
          POOL,
          initial.context(
              POOL, CollectionTargetKindEnum.STANDINGS, FIRST.minusSeconds(60), PUBLISHED),
          new SportingObservation.Standings(
              StandingsPublicationStateEnum.PUBLISHED,
              List.of("Points"),
              List.of(
                  new SportingObservation.Standing("Retained", null, 1, Map.of("Points", "9")))));
      initial.finish();
    }

    // When
    Read nonPublication = ffvbRead(CollectionTargetKindEnum.STANDINGS);
    sporting.standings(
        POOL,
        nonPublication.context(POOL, CollectionTargetKindEnum.STANDINGS, FIRST),
        new SportingObservation.Standings(
            StandingsPublicationStateEnum.NOT_PUBLISHED, List.of(), List.of()));
    JsonNode unpublished = read("/pools/" + POOL + "/standings");
    nonPublication.finish();
    Read publication = ffvbRead(CollectionTargetKindEnum.STANDINGS);
    sporting.standings(
        POOL,
        publication.context(POOL, CollectionTargetKindEnum.STANDINGS, FIRST.plusSeconds(60)),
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
    return calendar(new SportingObservation.Match("M1", HOME, AWAY, facts, null));
  }

  private SportingObservation.Calendar calendar(SportingObservation.Match... matches) {
    return new SportingObservation.Calendar(true, List.of(matches), List.of(), List.of());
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

  private SportingObservation.Facts.FactsBuilder ffvbDocuments() {
    return SportingObservation.Facts.builder()
        .localDate(JsonNullable.of(DATE))
        .informationSheet(
            JsonNullable.of(
                new SportingObservation.InformationSheet("2026/2027", "SYNTHETIC", "M1")))
        .scoresheetUrl(JsonNullable.of(URI.create("https://example.invalid/synthetic-sheet.pdf")));
  }

  private SportingObservation.Facts.FactsBuilder specialResult(String notation) {
    return SportingObservation.Facts.builder()
        .localDate(JsonNullable.of(DATE))
        .result(
            JsonNullable.of(
                new SportingObservation.Result(ResultStateEnum.FINAL, null, null, notation)));
  }

  private Read ffvbRead(CollectionTargetKindEnum... roles) {
    List<CollectionTargetKindEnum> selected = List.of(roles);
    return ffvb.read(
        CONTROL, target -> POOL.equals(target.scopeId()) && selected.contains(target.kind()));
  }

  /** A sibling with an unchanged date distinguishes a withdrawal from a whole-pool failure. */
  private SportingObservation.CalendarOutcome submitDate(
      long observedAfterSeconds, JsonNullable<LocalDate> date, SportingObservation.Result result) {
    Read page = ffvbRead(CollectionTargetKindEnum.CALENDAR);
    SportingObservation.Facts.FactsBuilder facts =
        SportingObservation.Facts.builder()
            .localDate(date)
            .localTime(JsonNullable.of("20:00"))
            .timeZone("Europe/Paris");
    if (result != null) {
      facts.result(JsonNullable.of(result));
    }
    SportingObservation.CalendarOutcome outcome =
        sporting.calendar(
            POOL,
            page.context(
                POOL, CollectionTargetKindEnum.CALENDAR, FIRST.plusSeconds(observedAfterSeconds)),
            calendar(
                new SportingObservation.Match("M1", HOME, AWAY, facts.build(), null),
                SportingObservationFixture.ffvbMatch("M2", DATE.plusDays(1))));
    page.finish();
    return outcome;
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
