package com.blockout.backend.access.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.access.application.AccessSettingsStore;
import com.blockout.backend.access.application.ActionAuthorization;
import com.blockout.backend.access.application.CurrentPermissions;
import com.blockout.backend.access.application.PermissionStore;
import com.blockout.backend.access.application.ReadAccessConfiguration;
import com.blockout.backend.access.application.UpdateAccessSettings;
import com.blockout.backend.access.domain.AccessSettingsUnavailableException;
import com.blockout.backend.access.domain.ApplicationVersionSettings;
import com.blockout.backend.access.domain.MaintenanceSettings;
import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.accounts.api.CurrentAccount;
import com.blockout.backend.config.HttpConfiguration;
import com.blockout.backend.config.SecurityConfiguration;
import com.blockout.backend.shared.http.ApiExceptionHandler;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.TransactionSystemException;

/**
 * Real generated MVC binding, mapping, read grants and use cases; persistence and locked mutation
 * authorization are controlled.
 */
@WebMvcTest(AdministrationSettingsController.class)
@Import({
  SecurityConfiguration.class,
  HttpConfiguration.class,
  ApiExceptionHandler.class,
  AccessSettingsExceptionHandler.class,
  AccessApiMapperImpl.class,
  CurrentPermissions.class,
  UpdateAccessSettings.class,
  ReadAccessConfiguration.class
})
@DisplayName("Atomic administration settings HTTP")
@ExtendWith(OutputCaptureExtension.class)
@MockitoBean(types = com.blockout.backend.access.application.MaintenanceAdmission.class)
class AdministrationSettingsWebMvcTest {
  private static final UUID ID = UUID.fromString("00000000-0000-4000-8000-000000000175");
  @Autowired private MockMvc mvc;
  @MockitoBean private CurrentAccount account;
  @MockitoBean private ActionAuthorization authorization;
  @MockitoBean private PermissionStore permissions;
  @MockitoBean private AccessSettingsStore store;

  @ParameterizedTest
  @ValueSource(strings = {"/administration/maintenance", "/administration/application-versions"})
  @DisplayName("Requires mobile authentication before any settings read")
  void requiresAuthentication(String path) throws Exception {
    // Given
    MockHttpServletRequestBuilder request = get(path);

    // When
    mvc.perform(request)
        // Then
        .andExpect(status().isUnauthorized())
        .andExpect(header().string("Cache-Control", "no-store"));
    verifyNoInteractions(store);
  }

  @Test
  @DisplayName("Checks the independent maintenance grant before reading content")
  void refusesMaintenanceWithoutGrant() throws Exception {
    // Given
    when(account.id()).thenReturn(ID);
    when(permissions.findByAccountId(ID))
        .thenReturn(Set.of(Permission.MANAGE_APPLICATION_VERSIONS));

    // When
    mvc.perform(get("/administration/maintenance").with(mobile()))
        // Then
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:forbidden"));
    verifyNoInteractions(store);
  }

  @Test
  @DisplayName("Requires a separate versions grant")
  void refusesVersionsWithoutGrant() throws Exception {
    // Given
    when(account.id()).thenReturn(ID);
    when(permissions.findByAccountId(ID)).thenReturn(Set.of(Permission.MANAGE_MAINTENANCE));

    // When
    mvc.perform(get("/administration/application-versions").with(mobile()))
        // Then
        .andExpect(status().isForbidden());
    verifyNoInteractions(store);
  }

  @ParameterizedTest
  @ValueSource(strings = {"{\"active\":true}", "{\"message\":null}"})
  @DisplayName("Rejects invalid maintenance shapes before use-case effects")
  void rejectsMaintenanceShape(String body) throws Exception {
    // Given
    MockHttpServletRequestBuilder request =
        patch("/administration/maintenance")
            .with(mobile())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body);

    // When
    mvc.perform(request)
        // Then
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:invalid-request"));
    verifyNoInteractions(store);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"ios\":null}",
        "{\"ios\":{\"future\":true}}",
        "{\"future\":true}",
        "{\"message\":\"\"}"
      })
  @DisplayName("Rejects unknown fields, null platforms and empty version messages")
  void rejectsVersionShape(String body) throws Exception {
    // Given
    MockHttpServletRequestBuilder request =
        patch("/administration/application-versions")
            .with(mobile())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body);

    // When
    mvc.perform(request)
        // Then
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:invalid-request"))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(header().string("Cache-Control", "no-store"));
    verifyNoInteractions(store);
  }

  @Test
  @DisplayName("Returns a complete private group and the advertised PATCH media type")
  void readsStoredMaintenance() throws Exception {
    // Given
    when(account.id()).thenReturn(ID);
    when(permissions.findByAccountId(ID)).thenReturn(Set.of(Permission.MANAGE_MAINTENANCE));
    when(store.maintenance()).thenReturn(new MaintenanceSettings(false, "Prepared", null));

    // When
    mvc.perform(get("/administration/maintenance").with(mobile()))
        // Then
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(header().string("Accept-Patch", "application/json"))
        .andExpect(content().json("{\"active\":false,\"message\":\"Prepared\",\"imageUrl\":null}"));
  }

  @Test
  @DisplayName("Preserves omission while removing an explicitly null optional image")
  void clearsOptionalImage() throws Exception {
    // Given
    when(account.id()).thenReturn(ID);
    MaintenanceSettings current =
        new MaintenanceSettings(true, "Stored", "https://assets.example.invalid/maintenance.png");
    when(store.maintenance()).thenReturn(current);

    // When
    mvc.perform(
            patch("/administration/maintenance")
                .with(mobile())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"imageUrl\":null}"))
        // Then
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.message").value("Stored"))
        .andExpect(jsonPath("$.active").value(true))
        .andExpect(jsonPath("$.imageUrl").isEmpty());
    verify(store).saveMaintenance(new MaintenanceSettings(true, "Stored", null));
  }

  @Test
  @DisplayName("An empty platform update keeps the stored version and clears only the null message")
  void preservesOmittedVersionFields() throws Exception {
    // Given
    when(account.id()).thenReturn(ID);
    String storeUrl = "https://apps.apple.com/app/id123";
    when(store.versions())
        .thenReturn(
            new ApplicationVersionSettings(
                new ApplicationVersionSettings.Platform("2.0.0", storeUrl),
                new ApplicationVersionSettings.Platform(null, null),
                "Stored"));

    // When
    mvc.perform(
            patch("/administration/application-versions")
                .with(mobile())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ios\":{},\"message\":null}"))
        // Then
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.ios.minimumVersion").value("2.0.0"))
        .andExpect(jsonPath("$.ios.storeUrl").value(storeUrl))
        .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.nullValue()));
    verify(store)
        .saveVersions(
            new ApplicationVersionSettings(
                new ApplicationVersionSettings.Platform("2.0.0", storeUrl),
                new ApplicationVersionSettings.Platform(null, null),
                null));
  }

  @Test
  @DisplayName("Refuses a whole resulting group with a minimum but no store link")
  void refusesInvalidResult() throws Exception {
    // Given
    when(account.id()).thenReturn(ID);
    when(store.versions()).thenReturn(emptyVersions());

    // When
    mvc.perform(
            patch("/administration/application-versions")
                .with(mobile())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ios\":{\"minimumVersion\":\"2.0.0\"}}"))
        // Then
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:unprocessable-content"));
    verify(store, never()).saveVersions(any());
  }

  @Test
  @DisplayName("Sets desired activation without replacing content")
  void setsDesiredActivation() throws Exception {
    // Given
    when(account.id()).thenReturn(ID);
    when(store.maintenance()).thenReturn(new MaintenanceSettings(false, "Stored", null));

    // When
    mvc.perform(
            put("/administration/maintenance/activation")
                .with(mobile())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":true}"))
        // Then
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.active").value(true))
        .andExpect(jsonPath("$.message").value("Stored"));
    verify(store).saveMaintenance(new MaintenanceSettings(true, "Stored", null));
  }

  @Test
  @DisplayName("Refuses unsupported PATCH media without effects")
  void rejectsUnsupportedMedia() throws Exception {
    // Given
    MockHttpServletRequestBuilder request =
        patch("/administration/maintenance")
            .with(mobile())
            .contentType("application/merge-patch+json")
            .content("{}");

    // When
    mvc.perform(request)
        // Then
        .andExpect(status().isUnsupportedMediaType())
        .andExpect(header().string("Cache-Control", "no-store"));
    verifyNoInteractions(store);
  }

  @Test
  @DisplayName("Returns both complete platform settings with explicit nulls")
  void readsCompleteVersions() throws Exception {
    // Given
    when(account.id()).thenReturn(ID);
    when(permissions.findByAccountId(ID))
        .thenReturn(Set.of(Permission.MANAGE_APPLICATION_VERSIONS));
    when(store.versions()).thenReturn(emptyVersions());

    // When
    mvc.perform(get("/administration/application-versions").with(mobile()))
        // Then
        .andExpect(status().isOk())
        .andExpect(header().string("Accept-Patch", "application/json"))
        .andExpect(
            content()
                .json(
                    "{\"ios\":{\"minimumVersion\":null,\"storeUrl\":null},\"android\":{\"minimumVersion\":null,\"storeUrl\":null},\"message\":null}"));
  }

  @Test
  @DisplayName("Anonymous complete reads hide all prepared inactive maintenance content")
  void hidesPreparedContent() throws Exception {
    // Given
    when(store.readComplete())
        .thenReturn(
            new ReadAccessConfiguration.Snapshot(
                new MaintenanceSettings(
                    false, "Private preparation", "https://assets.example.invalid/a.png"),
                emptyVersions()));

    // When
    mvc.perform(get("/application-access"))
        // Then
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.maintenance.message").isEmpty())
        .andExpect(jsonPath("$.maintenance.imageUrl").isEmpty())
        .andExpect(jsonPath("$.versions.ios.minimumVersion").isEmpty());
    verifyNoInteractions(account, authorization, permissions);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"configuration_unavailable", "database_unavailable", "transaction_failed"})
  @DisplayName("Unavailable settings produce a safe diagnostic and never fabricate maintenance")
  void refusesUnavailableSettings(String reason, CapturedOutput output) throws Exception {
    // Given
    String privateDetails = "https://private.example.invalid/image?token=private-test-value";
    RuntimeException failure =
        switch (reason) {
          case "database_unavailable" -> new DataAccessResourceFailureException(privateDetails);
          case "transaction_failed" -> new TransactionSystemException(privateDetails);
          default ->
              new AccessSettingsUnavailableException(new IllegalArgumentException(privateDetails));
        };
    when(store.readComplete()).thenThrow(failure);

    // When
    mvc.perform(get("/application-access"))
        // Then
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:unavailable"))
        .andExpect(jsonPath("$.maintenance").doesNotExist())
        .andExpect(header().string("Cache-Control", "no-store"));
    assertThat(output.getOut())
        .contains("\"operation\":\"access_settings\"", "\"reason\":\"" + reason + "\"")
        .doesNotContain(privateDetails, "private-test-value");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "{\"active\":null}",
        "{\"active\":\"true\"}",
        "{\"active\":true,\"message\":\"Unwanted content\"}"
      })
  @DisplayName("Activation requires a desired boolean and cannot accept content fields")
  void refusesInvalidActivation(String body) throws Exception {
    // Given
    MockHttpServletRequestBuilder request =
        put("/administration/maintenance/activation")
            .with(mobile())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body);

    // When
    mvc.perform(request)
        // Then
        .andExpect(status().isBadRequest());
    verifyNoInteractions(store);
  }

  /** Supplies the actual mobile security claim without granting any business permission. */
  private static RequestPostProcessor mobile() {
    return jwt().jwt(token -> token.claim("azp", "mobile-test"));
  }

  /** Represents an initially unconfigured versions group without inventing platform defaults. */
  private static ApplicationVersionSettings emptyVersions() {
    return new ApplicationVersionSettings(
        new ApplicationVersionSettings.Platform(null, null),
        new ApplicationVersionSettings.Platform(null, null),
        null);
  }
}
