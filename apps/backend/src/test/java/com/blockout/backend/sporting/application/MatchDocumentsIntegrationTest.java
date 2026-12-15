package com.blockout.backend.sporting.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.blockout.backend.collection.application.service.AdmitCollectionCycle;
import com.blockout.backend.collection.application.service.RegisterCollectorRuntime;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.SportFormatEnum;
import com.blockout.backend.generated.ingestion.model.SportGenderEnum;
import com.blockout.backend.generated.mobile.model.MatchDocumentKindEnum;
import com.blockout.backend.sporting.application.exception.SportingResourceNotFoundException;
import com.blockout.backend.sporting.application.model.PoolKey;
import com.blockout.backend.sporting.application.model.SportingClassification;
import com.blockout.backend.sporting.application.model.SportingViews.MatchView;
import com.blockout.backend.sporting.application.model.SportingViews.PoolView;
import com.blockout.backend.sporting.application.model.TeamCandidate;
import com.blockout.backend.sporting.application.service.ChangeCollectionSeasons;
import com.blockout.backend.sporting.support.SportingIdentityFixture;
import com.blockout.backend.sporting.support.SportingIngestionFixture;
import com.blockout.backend.sporting.support.SportingIngestionFixture.Scope;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Current F02 admission and the real PDF relay against a controlled peer. */
@Import({PostgresTestConfiguration.class, SportingIdentityFixture.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("Current SQL match documents and HTTP isolation")
class MatchDocumentsIntegrationTest {
  @Autowired private PostgreSQLContainer database;
  @Autowired private JdbcTemplate sql;
  @Autowired private ReadMatchDocument documents;
  @Autowired private ReadSportingResources resources;
  @Autowired private SportingIdentityFixture identities;
  @Autowired private ChangeCollectionSeasons seasons;
  @Autowired private AdmitCollectionCycle cycles;
  @Autowired private RegisterCollectorRuntime runtimes;
  @Autowired private PlatformTransactionManager transactions;
  @MockitoSpyBean private MatchDocumentSource source;
  @LocalServerPort private int backendPort;
  private static HttpServer provider;
  private MatchView match;
  private UUID seasonId;

  /**
   * Enables the relay only for a task-owned loopback peer serving distinct synthetic documents.
   *
   * @param properties this test context's backend configuration
   * @throws IOException if the local peer cannot be opened
   */
  @DynamicPropertySource
  static void providerSettings(DynamicPropertyRegistry properties) throws IOException {
    provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    provider.start();
    properties.add(
        "blockout.consultation.documents.allowed-origins[0]",
        MatchDocumentsIntegrationTest::supplierBase);
  }

  /** Releases only this class's HTTP peer. */
  @AfterAll
  static void stopSupplier() {
    if (provider != null) {
      provider.stop(0);
    }
  }

  /**
   * Creates current F02 identities, then declares explicitly synthetic accepted reference/schedule
   * values.
   */
  @BeforeEach
  void prepareOwners() throws Exception {
    SportingIngestionFixture.reset(database);
    sql.update("DELETE FROM collection_control");
    Scope scope = SportingIngestionFixture.admit(sql, seasons, identities, cycles, runtimes);
    seasonId = scope.season();
    match =
        identities.identifyMatch(
            scope.pool(),
            "DOC259",
            new TeamCandidate(null, "Home", "00259", "Home club"),
            new TeamCandidate(null, "Away", "00260", "Away club"));
    sql.update(
        "UPDATE sporting_match SET local_date='2026-10-24', schedule_observed_at='2026-10-20T12:00:00Z', document_season_label='2026/2027', document_organizer_reference='TEST', document_match_code='EXACT259', scoresheet_url='https://documents.example.invalid/score.pdf' WHERE id=?",
        match.id());
    sql.update(
        "UPDATE sporting_pool SET calendar_url='https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?fixture=259' WHERE id=?",
        match.poolId());
  }

  @Test
  @DisplayName(
      "Projects accepted references while final result withdrawal immediately removes result documents")
  void projectsCurrentReferences() {
    // Given
    sql.update(
        "UPDATE sporting_match SET result_state='FINAL',home_sets=3,away_sets=1,result_observed_at='2026-10-24T20:00:00Z' WHERE id=?",
        match.id());

    // When
    ConsultationViews.MatchDetail finalDetail = resources.match(match.id());
    sql.update(
        "UPDATE sporting_match SET result_state=NULL,home_sets=NULL,away_sets=NULL WHERE id=?",
        match.id());
    ConsultationViews.MatchDetail withdrawn = resources.match(match.id());

    // Then
    assertThat(finalDetail.documents())
        .extracting(ConsultationViews.Document::kind)
        .containsExactly(MatchDocumentKindEnum.INFORMATION, MatchDocumentKindEnum.SCORESHEET);
    assertThat(finalDetail.officialCalendarUrl())
        .hasToString("https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?fixture=259");
    assertThat(withdrawn.documents())
        .extracting(ConsultationViews.Document::kind)
        .containsExactly(MatchDocumentKindEnum.INFORMATION);
    assertThatThrownBy(() -> documents.read(match.id(), MatchDocumentKindEnum.SCORESHEET))
        .isInstanceOf(SportingResourceNotFoundException.class);
  }

  @Test
  @DisplayName("Closes the reference read and suspends an ambient transaction before HTTP")
  void fetchesOutsideSql() {
    // Given
    byte[] pdf = new byte[] {1, 2, 3};
    doAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
              MatchDocumentSource.Reference reference = invocation.getArgument(0);
              assertThat(reference.informationSheet().matchCode()).isEqualTo("EXACT259");
              return pdf;
            })
        .when(source)
        .fetch(any());
    TransactionTemplate outer = new TransactionTemplate(transactions);

    // When
    List<byte[]> received =
        outer.execute(
            status -> {
              byte[] result = documents.read(match.id(), MatchDocumentKindEnum.INFORMATION);
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
              return List.of(result);
            });

    // Then
    assertThat(received).containsExactly(pdf);
  }

  @Test
  @DisplayName("Refuses dateless retained references without inferring provider withdrawal")
  void refusesDatelessReference() {
    // Given
    sql.update("UPDATE sporting_match SET local_date=NULL WHERE id=?", match.id());

    // When / Then
    assertThatThrownBy(() -> documents.read(match.id(), MatchDocumentKindEnum.INFORMATION))
        .isInstanceOf(SportingResourceNotFoundException.class);
    assertThat(
            sql.queryForObject(
                "SELECT document_match_code FROM sporting_match WHERE id=?",
                String.class,
                match.id()))
        .isEqualTo("EXACT259");
  }

  @Test
  @DisplayName(
      "Reads the exact professional PDF after acceptance and refuses reads after result withdrawal")
  void opensProfessionalDocuments() throws Exception {
    // Given
    AtomicInteger scoresheetReads = new AtomicInteger();
    AtomicInteger statisticsReads = new AtomicInteger();
    provider.createContext(
        "/scoresheet.pdf",
        exchange -> {
          scoresheetReads.incrementAndGet();
          sendPdf(exchange, "scoresheet");
        });
    provider.createContext(
        "/statistics.pdf",
        exchange -> {
          if (statisticsReads.incrementAndGet() == 1) {
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
          } else {
            sendPdf(exchange, "statistics");
          }
        });
    PoolView pool =
        identities.createPool(
            new PoolKey(CollectionProviderEnum.LNV, seasonId, "901", "901", null, "903", "902"),
            "901",
            "Synthetic professional pool",
            new SportingClassification(
                SportingIngestionFixture.DIVISION, SportFormatEnum._6X6, SportGenderEnum.MALE));
    MatchView professionalMatch =
        identities.identifyMatch(
            pool.id(),
            "990",
            new TeamCandidate("001", "Home", null, null),
            new TeamCandidate("002", "Away", null, null));
    UUID id = professionalMatch.id();
    sql.update(
        """
        UPDATE sporting_match SET local_date='2026-10-24',
          schedule_observed_at='2026-10-20T12:00:00Z', result_state='FINAL', home_sets=3, away_sets=1,
          result_observed_at='2026-10-24T20:00:00Z', document_season_label='2026/2027',
          document_organizer_reference='AALNV', document_match_code='SYNTHETIC' WHERE id=?
        """,
        id);

    String matchPath = "/matches/" + id;
    String scoresheet = matchPath + "/documents/scoresheet";
    String statistics = matchPath + "/documents/statistics";
    try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
      HttpResponse<byte[]> initial = read(http, matchPath);
      assertThat(initial.statusCode()).isEqualTo(200);
      assertThat(new String(initial.body(), StandardCharsets.UTF_8))
          .contains("/documents/information")
          .doesNotContain(scoresheet, statistics);
      assertThat(read(http, scoresheet).statusCode()).isEqualTo(404);
      assertThat(scoresheetReads.get()).isZero();

      // When
      sql.update(
          "UPDATE sporting_match SET scoresheet_url=?, statistics_url=? WHERE id=?",
          supplierBase() + "/scoresheet.pdf",
          supplierBase() + "/statistics.pdf",
          id);

      // Then
      assertThat(new String(read(http, matchPath).body(), StandardCharsets.UTF_8))
          .contains(scoresheet, statistics);
      HttpResponse<byte[]> sheet = read(http, scoresheet);
      assertThat(sheet.statusCode()).isEqualTo(200);
      assertThat(sheet.headers().firstValue("Cache-Control")).contains("no-store");
      assertThat(sheet.body()).isEqualTo(pdf("scoresheet"));
      assertThat(scoresheetReads.get()).isOne();
      assertThat(statisticsReads.get()).isZero();

      HttpResponse<byte[]> unavailable = read(http, statistics);
      assertThat(unavailable.statusCode()).isEqualTo(503);
      assertThat(new String(unavailable.body(), StandardCharsets.UTF_8))
          .contains("urn:blockout:problem:unavailable")
          .doesNotContain(supplierBase());
      assertThat(statisticsReads.get()).isOne();
      HttpResponse<byte[]> retry = read(http, statistics);
      assertThat(retry.statusCode()).isEqualTo(200);
      assertThat(retry.body()).isEqualTo(pdf("statistics"));
      assertThat(statisticsReads.get()).isEqualTo(2);

      sql.update(
          "UPDATE sporting_match SET result_state=NULL,home_sets=NULL,away_sets=NULL WHERE id=?",
          id);
      assertThat(new String(read(http, matchPath).body(), StandardCharsets.UTF_8))
          .contains("/documents/information")
          .doesNotContain(scoresheet, statistics);
      assertThat(read(http, scoresheet).statusCode()).isEqualTo(404);
      assertThat(read(http, statistics).statusCode()).isEqualTo(404);
      assertThat(scoresheetReads.get()).isOne();
      assertThat(statisticsReads.get()).isEqualTo(2);
    }
  }

  private HttpResponse<byte[]> read(HttpClient http, String path) throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + backendPort + path))
            .timeout(Duration.ofSeconds(10))
            .build(),
        HttpResponse.BodyHandlers.ofByteArray());
  }

  private static String supplierBase() {
    return "http://127.0.0.1:" + provider.getAddress().getPort();
  }

  private static byte[] pdf(String kind) {
    return ("%PDF-1.7\nSynthetic " + kind + "\n%%EOF\n").getBytes(StandardCharsets.US_ASCII);
  }

  private static void sendPdf(HttpExchange exchange, String kind) throws IOException {
    byte[] bytes = pdf(kind);
    exchange.getResponseHeaders().set("Content-Type", "application/pdf");
    exchange.sendResponseHeaders(200, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }
}
