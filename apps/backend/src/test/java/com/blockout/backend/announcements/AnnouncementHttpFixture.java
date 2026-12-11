package com.blockout.backend.announcements;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mock.web.MockPart;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Reuses real admission, database and HTTP bindings with a controlled clock and principal. */
abstract class AnnouncementHttpFixture {
  static final String PUBLISHED = "/announcements";
  static final String SETTINGS = "/administration/announcements";
  static final String OPERATOR = "auth0|announcement-operator";
  static final String OTHER_OPERATOR = "auth0|announcement-other-operator";
  static final String BYPASS = "Blockout-Maintenance-Bypass";
  static final String MANAGE = "announcements.manage";
  static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");
  static final String STALE_REVISION = "urn:blockout:problem:stale-revision";
  private static final String ISSUER = "https://identity.example.invalid/";
  private static final UUID OPERATOR_ID = UUID.fromString("00000000-0000-4000-8000-000000000150");
  private static final UUID OTHER_ID = UUID.fromString("00000000-0000-4000-8000-000000000151");

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate sql;
  @Autowired ObjectMapper json;
  @MockitoBean Clock clock;

  @BeforeEach
  void prepareDatabase() {
    when(clock.instant()).thenReturn(NOW);
    when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    maintenance(false);
    sql.update("DELETE FROM account WHERE issuer = ?", ISSUER);
    addAccount(OPERATOR_ID, OPERATOR, "AnnouncementOperator");
    addAccount(OTHER_ID, OTHER_OPERATOR, "AnnouncementOtherOperator");

    // Let the new public contract tests reach their assertions before its migration exists.
    if (sql.queryForObject("SELECT to_regclass('announcement_slot') IS NOT NULL", Boolean.class)) {
      sql.update("DELETE FROM announcement_card_page");
      sql.update("DELETE FROM announcement_slot");
      sql.update(
          "INSERT INTO announcement_slot (format, revision) VALUES ('CARD', 0), ('BANNER', 0)");
    }
  }

  private void addAccount(UUID account, String subject, String username) {
    sql.update(
        "INSERT INTO account (id, issuer, subject, username, email) VALUES (?, ?, ?, ?, ?)",
        account,
        ISSUER,
        subject,
        username,
        username + "@example.invalid");
  }

  void grant(String subject, String permission) {
    sql.update(
        "INSERT INTO account_permission (account_id, permission) "
            + "SELECT id, ? FROM account WHERE issuer = ? AND subject = ?",
        permission,
        ISSUER,
        subject);
  }

  void revoke(String subject, String permission) {
    sql.update(
        "DELETE FROM account_permission WHERE permission = ? AND "
            + "account_id = (SELECT id FROM account WHERE issuer = ? AND subject = ?)",
        permission,
        ISSUER,
        subject);
  }

  void maintenance(boolean active) {
    sql.update(
        "UPDATE access_settings SET active = ?, message = 'Maintenance test', image_url = NULL "
            + "WHERE id = 'maintenance'",
        active);
  }

  static RequestPostProcessor principal(String subject) {
    return jwt().jwt(token -> token.issuer(ISSUER).subject(subject).claim("azp", "mobile-test"));
  }

  ObjectNode card(UUID expected, Instant endsAt, int imageCount) {
    ObjectNode metadata = publication(expected, endsAt);
    ObjectNode card = metadata.putObject("card");
    card.put("textMode", "shared");
    var pages = card.putArray("pages");
    for (int position = 1; position <= imageCount; position++) {
      pages.addObject().put("altText", "Stage de volley, visuel " + position);
    }
    return metadata;
  }

  ObjectNode banner(UUID expected, Instant endsAt, String text) {
    ObjectNode metadata = publication(expected, endsAt);
    metadata.putObject("banner").put("text", text).put("tone", "informational");
    return metadata;
  }

  private ObjectNode publication(UUID expected, Instant endsAt) {
    ObjectNode metadata = json.createObjectNode();
    if (expected == null) {
      metadata.putNull("expectedPublicationId");
    } else {
      metadata.put("expectedPublicationId", expected.toString());
    }
    if (endsAt != null) {
      metadata.put("endsAt", endsAt.toString());
    }
    return metadata;
  }

  MockMultipartHttpServletRequestBuilder publicationRequest(
      String format, ObjectNode metadata, byte[]... images) {
    var request =
        multipart(SETTINGS + "/" + format + "/publications")
            .part(
                new MockPart(
                    "metadata",
                    null,
                    json.writeValueAsBytes(metadata),
                    MediaType.APPLICATION_JSON));
    for (int index = 0; index < images.length; index++) {
      request.file(
          new MockMultipartFile(
              "images",
              "synthetic-" + index,
              MediaType.APPLICATION_OCTET_STREAM_VALUE,
              images[index]));
    }
    return request;
  }

  UUID publish(String format, ObjectNode metadata, byte[]... images) throws Exception {
    return UUID.fromString(
        body(mvc.perform(publicationRequest(format, metadata, images).with(principal(OPERATOR)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")))
            .path("publicationId")
            .asString());
  }

  JsonNode snapshot() throws Exception {
    return body(
        mvc.perform(get(PUBLISHED))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store")));
  }

  JsonNode body(ResultActions result) throws Exception {
    return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
  }

  static String imageUrl(UUID publication, int position) {
    return PUBLISHED + "/" + publication + "/images/" + position;
  }
}
