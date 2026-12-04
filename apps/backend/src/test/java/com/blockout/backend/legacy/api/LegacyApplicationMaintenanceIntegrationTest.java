package com.blockout.backend.legacy.api;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.testsupport.PostgresTestConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(
    properties = {
      "blockout.legacy.maintenance=true",
      "blockout.legacy.min-version-ios=1.8.2",
      "blockout.legacy.min-version-android=1.9.4",
      "blockout.legacy.store-url-ios=https://apps.apple.com/app/id123456789",
      "blockout.legacy.store-url-android=https://play.google.com/store/apps/details?id=example.fixture"
    })
@AutoConfigureMockMvc
@Import(PostgresTestConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("Legacy application maintenance")
class LegacyApplicationMaintenanceIntegrationTest {
  private static final String LEGACY_PATH = "/api/v1/mobile/public/config/app-status";

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate sql;

  @Test
  @DisplayName("Serves the prepared maintenance content while native V2 access stays open")
  void publishesSavedContentToLegacyClients() throws Exception {
    // Given
    UUID editor = UUID.fromString("00000000-0000-4000-8000-000000000160");
    sql.update(
        "INSERT INTO account (id, issuer, subject, username, email) VALUES (?, 'https://identity.example.invalid/', 'auth0|160', 'Editor_160', 'editor@example.invalid')",
        editor);
    sql.update(
        "INSERT INTO account_permission (account_id, permission) VALUES (?, 'maintenance.manage')",
        editor);
    mvc.perform(
            patch("/administration/maintenance")
                .with(
                    jwt()
                        .jwt(
                            token ->
                                token
                                    .issuer("https://identity.example.invalid/")
                                    .subject("auth0|160")
                                    .claim("azp", "mobile-test")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "message": "Une nouvelle version se prépare",
                      "imageUrl": "https://assets.example.invalid/maintenance.png"
                    }
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.active").value(false));

    // When
    ResultActions legacy = mvc.perform(get(LEGACY_PATH));

    // Then
    legacy
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(
            content()
                .json(
                    """
                    {
                      "maintenance": true,
                      "message": "Une nouvelle version se prépare",
                      "image_url": "https://assets.example.invalid/maintenance.png",
                      "last_update": null,
                      "min_version_ios": "1.8.2",
                      "min_version_android": "1.9.4",
                      "store_url_ios": "https://apps.apple.com/app/id123456789",
                      "store_url_android": "https://play.google.com/store/apps/details?id=example.fixture"
                    }
                    """,
                    JsonCompareMode.STRICT));
    mvc.perform(get("/application-access"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.maintenance.active").value(false))
        .andExpect(jsonPath("$.maintenance.message").value(nullValue()))
        .andExpect(jsonPath("$.maintenance.imageUrl").value(nullValue()));
  }

  @Test
  @DisplayName("Keeps legacy maintenance and thresholds when V2 settings are missing")
  void publishesMaintenanceWithoutV2Versions() throws Exception {
    // Given
    sql.update("DELETE FROM access_settings WHERE id='versions'");
    try {
      // When
      ResultActions legacy = mvc.perform(get(LEGACY_PATH));

      // Then
      legacy
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.maintenance").value(true))
          .andExpect(jsonPath("$.min_version_ios").value("1.8.2"))
          .andExpect(jsonPath("$.min_version_android").value("1.9.4"));
    } finally {
      sql.update("INSERT INTO access_settings (id) VALUES ('versions')");
    }
  }

  @Test
  @DisplayName("Returns unavailable when the maintenance content is missing")
  void refusesMissingMaintenanceContent() throws Exception {
    // Given
    sql.update("DELETE FROM access_settings WHERE id='maintenance'");
    try {
      // When
      ResultActions legacy = mvc.perform(get(LEGACY_PATH));

      // Then
      legacy
          .andExpect(status().isServiceUnavailable())
          .andExpect(header().string("Cache-Control", "no-store"))
          .andExpect(jsonPath("$.type").value("urn:blockout:problem:unavailable"));
    } finally {
      sql.update(
          "INSERT INTO access_settings (id, active, message) VALUES ('maintenance', false, ?)",
          "Nous intervenons sur le service. Vous pouvez réessayer plus tard.");
    }
  }
}
