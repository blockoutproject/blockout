package com.blockout.collector.acquisition.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendClient;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendMapperImpl;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationClient;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationMapperImpl;
import com.blockout.collector.generated.ingestion.api.CollectionApi;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.generated.ingestion.api.SportingApi;
import com.blockout.collector.generated.ingestion.model.GeocodingOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.collector.ingestion.IngestionTestClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/**
 * Opt-in T054 qualification through production collector orchestration, generated ingestion,
 * executable backend and migrated PostgreSQL. Synthetic calendars and municipal responses drive the
 * sporting and presentation APIs.
 */
@EnabledIfSystemProperty(named = "blockout.qualify-collector-sporting", matches = "true")
@DisplayName("Collector presentation and current locality acceptance")
class CollectorPresentationBoundaryIntegrationTest {
  private static final UUID CONTROL = UUID.fromString("00000000-0000-4000-8000-000000000197");
  private static final UUID POOL = UUID.fromString("00000000-0000-4000-8000-000000000195");
  private static final UUID CLUB = UUID.fromString("00000000-0000-4000-8000-000000000201");
  private static final UUID SHEETS = UUID.fromString("00000000-0000-4000-8000-000000000202");
  private static final UUID GEOCODING = UUID.fromString("00000000-0000-4000-8000-000000000203");
  private static final UUID ACCOUNT = UUID.fromString("00000000-0000-4000-8000-000000000204");
  private static CollectorSportingRuntime runtime;
  private final Clock clock = Clock.systemUTC();
  private final List<String> submissions = new ArrayList<>();
  private final List<String> clubSubmissions = new ArrayList<>();
  private IngestionTestClient transport;
  private CollectionBackend backend;
  private SportingBackend sporting;
  private CollectorLifecycle lifecycle;
  private HttpClient mobileHttp;
  private RestClient mobile;

  /**
   * Starts the explicitly packaged backend against the selected disposable migrated database.
   *
   * @throws Exception if the selected local runtime cannot start
   */
  @BeforeAll
  static void startBackend() throws Exception {
    runtime = new CollectorSportingRuntime();
  }

  /**
   * Stops only this suite's backend process and local signing endpoint.
   *
   * @throws Exception if owned runtime shutdown fails
   */
  @AfterAll
  static void stopBackend() throws Exception {
    if (runtime != null) {
      runtime.close();
    }
  }

  /**
   * Resets disposable data and creates real collector transport plus a local mobile principal.
   *
   * @throws Exception if fixture initialization or native client setup fails
   */
  @BeforeEach
  void prepareBoundaries() throws Exception {
    try (Connection connection =
        DriverManager.getConnection(
            System.getProperty("qualification.database-url"),
            System.getProperty("qualification.migration-user"),
            System.getProperty("qualification.migration-password"))) {
      ScriptUtils.executeSqlScript(connection, new ClassPathResource("collector-sporting.sql"));
      ScriptUtils.executeSqlScript(connection, new ClassPathResource("collector-presentation.sql"));
    }
    runtime.sql.update("DELETE FROM account WHERE id=?", ACCOUNT);
    runtime.sql.update(
        "INSERT INTO account(id,issuer,subject,username,email) VALUES (?,?,?,?,?)",
        ACCOUNT,
        runtime.issuer(),
        "issue200",
        "Operator_200",
        "operator200@example.invalid");
    runtime.sql.update(
        "INSERT INTO account_permission(account_id,permission) VALUES (?,'sporting-presentation.manage')",
        ACCOUNT);
    transport =
        runtime.connect(
            (request, body, execution) -> {
              if (request.getURI().getPath().endsWith("/locality-observations")) {
                submissions.add(new String(body, StandardCharsets.UTF_8));
              }
              if (request
                  .getURI()
                  .getPath()
                  .equals("/ingestion/clubs/" + CLUB + "/detail-observations")) {
                clubSubmissions.add(new String(body, StandardCharsets.UTF_8));
              }
              return execution.execute(request, body);
            });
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
    mobileHttp = HttpClient.newHttpClient();
    mobile =
        RestClient.builder()
            .baseUrl(runtime.baseUrl())
            .requestFactory(new JdkClientHttpRequestFactory(mobileHttp))
            .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + runtime.mobileToken("issue200"))
            .build();
  }

  /**
   * Releases the collector and mobile HTTP clients.
   *
   * @throws Exception if owned native resources cannot close
   */
  @AfterEach
  void closeBoundaries() throws Exception {
    try {
      if (transport != null) {
        transport.close();
      }
    } finally {
      if (mobileHttp != null) {
        mobileHttp.close();
      }
    }
  }

  @Test
  @DisplayName(
      "Serves the current correction after admission and commits only that locality revision")
  void acceptsCurrentLocality() {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(GEOCODING, null, 0, null);
    correct(
        Map.of(
            "city",
            Map.of("mode", "manual", "value", "Lyon"),
            "postalCode",
            Map.of("mode", "manual", "value", "69001"),
            "address",
            Map.of("mode", "manual", "value", "12 rue Synthétique")));
    ClubGeocoder geocoder = mock(ClubGeocoder.class);
    when(geocoder.read("12 rue Synthétique", "Lyon", "69001", "2"))
        .thenReturn(
            new SportingObservation.Locality("2", GeocodingOutcomeEnum.LOCATED, 45.76, 4.84));

    // When
    passageWithStubbedDiscovery(mock(ClubSheets.class), geocoder).execute(cycle);

    // Then
    verify(geocoder).read("12 rue Synthétique", "Lyon", "69001", "2");
    assertThat(
            runtime.sql.queryForObject(
                "SELECT geocoded_revision FROM sporting_club WHERE id=?", Long.class, CLUB))
        .isEqualTo(2);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT latitude FROM sporting_club WHERE id=?", Double.class, CLUB))
        .isEqualTo(45.76);
    assertThat(
            transport
                .api()
                .getJsonMapper()
                .readTree(submissions.getFirst())
                .path("localityRevision")
                .asString())
        .isEqualTo("2");
  }

  @Test
  @DisplayName("Rejects an in-flight old point after a real administrative locality correction")
  void rejectsLateLocality() {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(GEOCODING, null, 0, null);
    ClubGeocoder geocoder = mock(ClubGeocoder.class);
    when(geocoder.read(null, "Paris", "75001", "1"))
        .thenAnswer(
            call -> {
              correct(Map.of("city", Map.of("mode", "manual", "value", "Lyon")));
              return new SportingObservation.Locality(
                  "1", GeocodingOutcomeEnum.LOCATED, 48.86, 2.34);
            });

    // When
    passageWithStubbedDiscovery(mock(ClubSheets.class), geocoder).execute(cycle);

    // Then
    assertThat(
            runtime.sql.queryForObject(
                "SELECT latitude FROM sporting_club WHERE id=?", Double.class, CLUB))
        .isNull();
    assertThat(
            runtime.sql.queryForObject(
                "SELECT locality_revision FROM sporting_club WHERE id=?", Long.class, CLUB))
        .isEqualTo(2);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT reason FROM collection_result WHERE scope_id=? AND stage='GEOCODING' AND phase='INTEGRATION'",
                String.class,
                CLUB))
        .isEqualTo("stale");
  }

  @Test
  @DisplayName("A technical acquisition failure preserves an already committed current point")
  void preservesPointOnTechnicalFailure() {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(GEOCODING, null, 0, null);
    sporting.locality(
        CLUB,
        context(cycle),
        new SportingObservation.Locality("1", GeocodingOutcomeEnum.LOCATED, 48.86, 2.34));
    int preparedSubmissions = submissions.size();
    ClubGeocoder geocoder = mock(ClubGeocoder.class);
    when(geocoder.read(
            org.mockito.ArgumentMatchers.isNull(), anyString(), anyString(), anyString()))
        .thenThrow(new IllegalStateException("Synthetic transport failure"));

    // When
    passageWithStubbedDiscovery(mock(ClubSheets.class), geocoder).execute(cycle);

    // Then
    assertThat(
            runtime.sql.queryForObject(
                "SELECT latitude FROM sporting_club WHERE id=?", Double.class, CLUB))
        .isEqualTo(48.86);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT longitude FROM sporting_club WHERE id=?", Double.class, CLUB))
        .isEqualTo(2.34);
    assertThat(submissions).hasSize(preparedSubmissions);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT outcome FROM collection_result WHERE scope_id=? AND stage='GEOCODING' AND phase='ACQUISITION'",
                String.class,
                CLUB))
        .isEqualTo("FAILED");
  }

  @Test
  @DisplayName(
      "A restriction applied after admission prevents municipal acquisition and publication")
  void respectsCurrentRestriction() {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(GEOCODING, null, 0, null);
    // Manual F11 restriction has no public endpoint; seed its resulting current owner state.
    runtime.sql.update(
        "UPDATE sporting_club SET municipality=NULL,municipality_manual=NULL,municipality_restricted=TRUE,locality_revision=2 WHERE id=?",
        CLUB);
    ClubGeocoder geocoder = mock(ClubGeocoder.class);

    // When
    passageWithStubbedDiscovery(mock(ClubSheets.class), geocoder).execute(cycle);

    // Then
    verifyNoInteractions(geocoder);
    assertThat(submissions).isEmpty();
    assertThat(contacts().at("/city/effectiveValue").isNull()).isTrue();
    assertThat(
            runtime.sql.queryForObject(
                "SELECT latitude FROM sporting_club WHERE id=?", Double.class, CLUB))
        .isNull();
  }

  @Test
  @DisplayName(
      "Club collection preserves contact choices and reports a typed rejection of a secondary proposal")
  void preservesContactChoices() {
    // Given
    correct(
        Map.of(
            "city",
            Map.of("mode", "manual", "value", "Lyon"),
            "postalCode",
            Map.of("mode", "manual", "value", "69001"),
            "email",
            Map.of("mode", "hidden")));
    runtime.sql.update(
        "UPDATE sporting_club SET phone=NULL,phone_manual=NULL,phone_restricted=TRUE WHERE id=?",
        CLUB);
    CollectorLifecycle.AdmittedCycle geocoding = lifecycle.admit(GEOCODING, null, 0, null);
    sporting.locality(
        CLUB,
        context(geocoding),
        new SportingObservation.Locality("2", GeocodingOutcomeEnum.LOCATED, 45.76, 4.84));
    ClubSheets sheets = mock(ClubSheets.class);
    when(sheets.read("000200"))
        .thenReturn(
            new SportingObservation.Club(
                "Updated club",
                null,
                JsonNullable.of("Marseille"),
                JsonNullable.of("13001"),
                JsonNullable.of("source@example.invalid"),
                JsonNullable.of("0102030405"),
                JsonNullable.of("ftp://example.invalid")));
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(SHEETS, null, 0, null);

    // When
    passageWithStubbedDiscovery(sheets, mock(ClubGeocoder.class)).execute(cycle);

    // Then
    JsonNode current = contacts();
    assertThat(current.at("/city/effectiveValue").asString()).isEqualTo("Lyon");
    assertThat(current.at("/city/sourceValue").asString()).isEqualTo("Marseille");
    assertThat(current.at("/email/mode").asString()).isEqualTo("hidden");
    assertThat(current.at("/email/effectiveValue").isNull()).isTrue();
    assertThat(current.at("/phone/sourceValue").isNull()).isTrue();
    assertThat(current.at("/website/sourceValue").isNull()).isTrue();
    assertThat(
            runtime.sql.queryForList(
                """
                SELECT phase, outcome, reason_type
                FROM collection_result
                WHERE scope_id=? AND stage='CLUB_SHEET'
                ORDER BY phase
                """,
                CLUB))
        .satisfiesExactly(
            acquisition -> {
              assertThat(acquisition).containsEntry("phase", "ACQUISITION");
              assertThat(acquisition).containsEntry("outcome", "SUCCESS");
            },
            integration -> {
              assertThat(integration).containsEntry("phase", "INTEGRATION");
              assertThat(integration).containsEntry("outcome", "PARTIAL");
              assertThat(integration)
                  .containsEntry("reason_type", "urn:blockout:problem:unprocessable-content");
            });
    assertThat(
            runtime.sql.queryForObject(
                "SELECT phone FROM sporting_club WHERE id=?", String.class, CLUB))
        .isNull();
    assertThat(
            runtime.sql.queryForObject(
                "SELECT locality_revision FROM sporting_club WHERE id=?", Long.class, CLUB))
        .isEqualTo(2);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT latitude FROM sporting_club WHERE id=?", Double.class, CLUB))
        .isEqualTo(45.76);
    correct(Map.of("address", Map.of("mode", "manual", "value", "Synthetic street")));
    assertThat(
            runtime.sql.queryForObject(
                "SELECT locality_revision FROM sporting_club WHERE id=?", Long.class, CLUB))
        .isEqualTo(3);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT latitude FROM sporting_club WHERE id=?", Double.class, CLUB))
        .isNull();
  }

  @Test
  @DisplayName("Actual club recollection cannot persist or expose any restricted contact field")
  void rejectsRestrictedContactProposals() {
    // Given: seed only the durable result of the manual restriction, which has no public API.
    runtime.sql.update(
        """
        UPDATE sporting_club SET
          address=NULL,address_manual=NULL,address_restricted=TRUE,
          municipality=NULL,municipality_manual=NULL,municipality_restricted=TRUE,
          postal_code=NULL,postal_code_manual=NULL,postal_code_restricted=TRUE,
          email=NULL,email_manual=NULL,email_restricted=TRUE,
          phone=NULL,phone_manual=NULL,phone_restricted=TRUE,
          website=NULL,website_manual=NULL,website_restricted=TRUE,
          latitude=NULL,longitude=NULL,locality_revision=2
        WHERE id=?
        """,
        CLUB);
    Map<String, String> proposals =
        Map.of(
            "address", "17 rue Synthétique Restriction",
            "city", "Synthetic Restricted Municipality",
            "postalCode", "75017",
            "email", "restricted-contact@example.invalid",
            "phone", "0102030499",
            "website", "https://restricted-contact.example.invalid");
    ClubSheets sheets = mock(ClubSheets.class);
    when(sheets.read("000200"))
        .thenReturn(
            new SportingObservation.Club(
                "Synthetic restricted contact club",
                JsonNullable.of(proposals.get("address")),
                JsonNullable.of(proposals.get("city")),
                JsonNullable.of(proposals.get("postalCode")),
                JsonNullable.of(proposals.get("email")),
                JsonNullable.of(proposals.get("phone")),
                JsonNullable.of(proposals.get("website"))));
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(SHEETS, null, 0, null);

    // When: production orchestration and generated ingestion submit every synthetic proposal.
    passageWithStubbedDiscovery(sheets, mock(ClubGeocoder.class)).execute(cycle);

    // Then: verify actual wire values, stored copies, administration and public consumption.
    verify(sheets).read("000200");
    assertThat(clubSubmissions).hasSize(1);
    JsonNode submitted = transport.api().getJsonMapper().readTree(clubSubmissions.getFirst());
    JsonNode current = contacts();
    JsonNode publicClub = mobile.get().uri("/clubs/{id}", CLUB).retrieve().body(JsonNode.class);
    for (Map.Entry<String, String> proposal : proposals.entrySet()) {
      String field = proposal.getKey();
      assertThat(submitted.path(field).asString()).isEqualTo(proposal.getValue());
      assertThat(current.at("/" + field + "/sourceValue").isNull()).isTrue();
      assertThat(current.at("/" + field + "/manualValue").isNull()).isTrue();
      assertThat(current.at("/" + field + "/effectiveValue").isNull()).isTrue();
      assertThat(publicClub.path("contacts").hasNonNull(field)).isFalse();
    }
    assertThat(
            runtime
                .sql
                .queryForMap(
                    """
                    SELECT address,address_manual,municipality,municipality_manual,
                      postal_code,postal_code_manual,email,email_manual,phone,phone_manual,
                      website,website_manual
                    FROM sporting_club WHERE id=?
                    """,
                    CLUB)
                .values())
        .containsOnlyNulls();
    assertThat(
            runtime
                .sql
                .queryForMap(
                    """
                    SELECT address_restricted,municipality_restricted,postal_code_restricted,
                      email_restricted,phone_restricted,website_restricted
                    FROM sporting_club WHERE id=?
                    """,
                    CLUB)
                .values())
        .containsOnly(true);
    assertThat(publicClub.at("/club/id").asString()).isEqualTo(CLUB.toString());
    assertThat(publicClub.at("/club/name").asString())
        .isEqualTo("Synthetic restricted contact club");
    assertThat(publicClub.hasNonNull("location")).isFalse();
    assertThat(
            runtime.sql.queryForList(
                "SELECT outcome FROM collection_result WHERE scope_id=? AND phase='INTEGRATION'",
                String.class,
                CLUB))
        .containsExactly("SUCCESS");
  }

  @Test
  @DisplayName(
      "Real multipart PATCH refuses an invalid image without changing the name or prior bytes")
  void bindsAtomicMultipartPresentation() throws Exception {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    UUID team =
        sporting.calendar(POOL, context(cycle), calendar()).outcomes().getFirst().homeTeamId();
    byte[] manual = image("jpeg");
    presentation(team, "replace", "Manual team", manual);

    // When / Then
    assertThatThrownBy(() -> presentation(team, "replace", "Rejected name", new byte[] {1, 2, 3}))
        .isInstanceOfSatisfying(
            HttpClientErrorException.class,
            failure -> assertThat(failure.getStatusCode().value()).isEqualTo(422));
    JsonNode current = presentation(team);
    assertThat(current.at("/names/effectiveName").asString()).isEqualTo("Manual team");
    assertThat(readLogo(current.at("/logo/effectiveUrl").asString()).getBody()).isEqualTo(manual);
  }

  @Test
  @DisplayName("Automatic multipart restoration resolves the accepted source bytes")
  void restoresAcceptedSourceLogo() throws Exception {
    // Given
    CollectorLifecycle.AdmittedCycle cycle = lifecycle.admit(CONTROL, null, 0, null);
    UUID team =
        sporting.calendar(POOL, context(cycle), calendar()).outcomes().getFirst().homeTeamId();
    byte[] source = image("png");
    new SportingApi(transport.api())
        .observeProfessionalTeamLogo(
            team,
            cycle.getCycle().id(),
            cycle.nextReadOrdinal(),
            clock.instant().atOffset(ZoneOffset.UTC),
            new ByteArrayResource(source),
            null);
    presentation(team, "replace", "Manual team", image("jpeg"));

    // When
    presentation(team, "automatic", "Manual team", null);

    // Then
    JsonNode current = presentation(team);
    assertThat(current.at("/logo/manualUrl").isNull()).isTrue();
    assertThat(current.at("/logo/effectiveUrl")).isEqualTo(current.at("/logo/automaticUrl"));
    assertThat(readLogo(current.at("/logo/effectiveUrl").asString()).getBody()).isEqualTo(source);
    assertThat(
            runtime.sql.queryForObject(
                "SELECT logo_key FROM sporting_team WHERE id=?", String.class, team))
        .isNull();
  }

  @Test
  @DisplayName("Returning to the current source locality rejects an earlier manual-context point")
  void rejectsOldPointAfterReturnToSource() {
    // Given
    correct(Map.of("city", Map.of("mode", "manual", "value", "Lyon")));
    CollectorLifecycle.AdmittedCycle geocoding = lifecycle.admit(GEOCODING, null, 0, null);
    sporting.locality(
        CLUB,
        context(geocoding),
        new SportingObservation.Locality("2", GeocodingOutcomeEnum.LOCATED, 45.76, 4.84));
    correct(Map.of("city", Map.of("mode", "source")));

    // When
    SportingObservation.Outcome late =
        sporting.locality(
            CLUB,
            context(geocoding),
            new SportingObservation.Locality("2", GeocodingOutcomeEnum.LOCATED, 45.76, 4.84));

    // Then
    assertThat(late.outcome()).isEqualTo(ObservationOutcomeEnum.STALE);
    assertThat(contacts().at("/city/effectiveValue").asString()).isEqualTo("Paris");
    assertThat(
            runtime.sql.queryForObject(
                "SELECT latitude FROM sporting_club WHERE id=?", Double.class, CLUB))
        .isNull();
  }

  /**
   * Composes the real passage; discovery is a controlled failure retaining qualified pool
   * references.
   *
   * @param sheets controlled club page proposals
   * @param geocoder controlled municipal response or failure
   * @return production orchestration with real backend clients
   */
  private CollectPassage passageWithStubbedDiscovery(ClubSheets sheets, ClubGeocoder geocoder) {
    DiscoverSeasonSources discovery = mock(DiscoverSeasonSources.class);
    when(discovery.catalog(any(), anyBoolean(), any(), any()))
        .thenThrow(new FfvbAcquisitionException("Synthetic discovery unavailable"));
    return new CollectPassage(
        backend,
        sporting,
        mock(FfvbAcquisition.class),
        mock(LnvAcquisition.class),
        sheets,
        geocoder,
        discovery,
        lifecycle,
        clock,
        new CollectionStageMapperImpl(),
        new SimpleMeterRegistry(),
        Tracer.NOOP,
        new FfvbPassageActivity());
  }

  /**
   * Returns repeated attributable professional participants; pool context keeps match identities
   * distinct.
   *
   * @return attributable complete synthetic calendar
   */
  private SportingObservation.Calendar calendar() {
    SportingObservation.Team home = new SportingObservation.Team("Home", "HOME", null, null);
    SportingObservation.Team away = new SportingObservation.Team("Away", "AWAY", null, null);
    SportingObservation.Facts facts =
        SportingObservation.Facts.builder()
            .localDate(JsonNullable.of(LocalDate.of(2026, 10, 25)))
            .build();
    return new SportingObservation.Calendar(
        true,
        List.of(
            new SportingObservation.Match("M1", home, away, facts, null),
            new SportingObservation.Match("M2", away, home, facts, null)),
        List.of(),
        List.of());
  }

  /**
   * Allocates the next observation order from the actual admitted collector capability.
   *
   * @param cycle real running F01 capability
   * @return attributed context without a fabricated provider publication time
   */
  private SportingObservation.Context context(CollectorLifecycle.AdmittedCycle cycle) {
    return new SportingObservation.Context(
        cycle.getCycle().id(), cycle.nextReadOrdinal(), clock.instant(), null);
  }

  /**
   * Reads the canonical current contact response without a parallel transport model.
   *
   * @return current contact choices
   * @throws RestClientException when the local backend refuses or cannot complete the read
   */
  private JsonNode contacts() {
    return mobile
        .get()
        .uri("/administration/clubs/{id}/contacts", CLUB)
        .retrieve()
        .body(JsonNode.class);
  }

  /**
   * Applies only supplied contact choices through the real controller.
   *
   * @param fields scenario-owned canonical field modes and values
   * @throws RestClientException when the local backend refuses or cannot complete the correction
   */
  private void correct(Map<String, Object> fields) {
    mobile
        .patch()
        .uri("/administration/clubs/{id}/contacts", CLUB)
        .contentType(MediaType.APPLICATION_JSON)
        .body(fields)
        .retrieve()
        .toBodilessEntity();
  }

  private ResponseEntity<byte[]> readLogo(String url) {
    return mobile.get().uri(url).retrieve().toEntity(byte[].class);
  }

  /**
   * Reads the canonical current team presentation.
   *
   * @param team original team UUID
   * @return current canonical presentation projection
   * @throws RestClientException when the local backend refuses or cannot complete the read
   */
  private JsonNode presentation(UUID team) {
    return mobile
        .get()
        .uri("/administration/teams/{id}/presentation", team)
        .retrieve()
        .body(JsonNode.class);
  }

  /**
   * Sends JSON metadata and optional bytes with Spring's native multipart converter.
   *
   * @param team original team UUID
   * @param action canonical keep/replace/automatic logo instruction
   * @param name desired manual full name
   * @param bytes image part only for replacement
   * @throws RestClientException when the local backend rejects the multipart change or is
   *     unavailable
   */
  private void presentation(UUID team, String action, String name, byte[] bytes) {
    MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
    HttpHeaders json = new HttpHeaders();
    json.setContentType(MediaType.APPLICATION_JSON);
    Map<String, Object> metadata = new LinkedHashMap<>();
    metadata.put("logoAction", action);
    metadata.put("manualName", name);
    metadata.put("manualShortName", null);
    parts.add("metadata", new HttpEntity<>(metadata, json));
    if (bytes != null) {
      parts.add(
          "image",
          new ByteArrayResource(bytes) {
            /** {@inheritDoc} */
            @Override
            public String getFilename() {
              return "synthetic.jpg";
            }
          });
    }
    mobile
        .patch()
        .uri("/administration/teams/{id}/presentation", team)
        .contentType(MediaType.MULTIPART_FORM_DATA)
        .body(parts)
        .retrieve()
        .toBodilessEntity();
  }

  /**
   * Creates a tiny PNG or JPEG with the JDK encoder.
   *
   * @param format native PNG or JPEG writer name
   * @return complete valid two-by-three-pixel image bytes
   * @throws Exception if the native encoder cannot write the requested image
   */
  private byte[] image(String format) throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    assertThat(ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), format, bytes))
        .isTrue();
    return bytes.toByteArray();
  }
}
