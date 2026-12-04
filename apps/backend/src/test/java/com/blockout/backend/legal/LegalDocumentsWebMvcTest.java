package com.blockout.backend.legal;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.access.application.AccessSettingsStore;
import com.blockout.backend.access.application.ActionAuthorization;
import com.blockout.backend.access.application.MaintenanceAdmission;
import com.blockout.backend.access.domain.MaintenanceSettings;
import com.blockout.backend.accounts.application.AccountAccess;
import com.blockout.backend.config.SecurityConfiguration;
import com.blockout.backend.shared.http.ApiExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * Exercises real routing, security and maintenance admission with bundled files and controlled
 * admission collaborators.
 */
@WebMvcTest(controllers = LegalDocumentsController.class)
@Import({SecurityConfiguration.class, ApiExceptionHandler.class, MaintenanceAdmission.class})
@ContextConfiguration(classes = LegalDocumentsWebMvcTest.LegalFixtureConfiguration.class)
@TestPropertySource(
    properties = {
      "BLOCKOUT_LEGAL_PUBLISHER_NAME=",
      "BLOCKOUT_LEGAL_PUBLISHER_SIREN=",
      "BLOCKOUT_LEGAL_PUBLISHER_ADDRESS=",
      "BLOCKOUT_LEGAL_PUBLISHER_PHONE="
    })
@DisplayName("Public legal and advertising document routing")
class LegalDocumentsWebMvcTest {
  private static final String IMPRINT_TEMPLATE = "templates/legals/imprint.mustache";
  private static final String PRIVACY_TEMPLATE = "templates/legals/privacy.mustache";

  @Autowired private MockMvc mvc;

  @MockitoBean(name = "legalFixtureResources")
  private ResourceLoader resources;

  @MockitoBean private AccessSettingsStore settings;
  @MockitoBean private AccountAccess accounts;
  @MockitoBean private ActionAuthorization authorization;
  @MockitoBean private PlatformTransactionManager transactions;

  /** Keeps maintenance active to verify that public document reads skip admission. */
  @BeforeEach
  void activeMaintenance() {
    when(settings.maintenance()).thenReturn(new MaintenanceSettings(true, "Pause", null));
    when(transactions.getTransaction(any(TransactionDefinition.class)))
        .thenAnswer(invocation -> new SimpleTransactionStatus());
  }

  @Test
  @DisplayName("Omits the imprint registration and contact details when they are unset")
  void omitsUnconfiguredPublisherDetails() throws Exception {
    // Given
    when(resources.getResource("classpath:" + IMPRINT_TEMPLATE))
        .thenReturn(new ClassPathResource(IMPRINT_TEMPLATE));

    // When / Then
    mvc.perform(get("/legals/imprint"))
        .andExpect(status().isOk())
        .andExpect(content().contentType("text/html;charset=UTF-8"))
        .andExpect(content().string(containsString("Mentions légales - Blockout")))
        .andExpect(content().string(not(containsString("SIREN"))))
        .andExpect(content().string(not(containsString("Adresse de domiciliation"))))
        .andExpect(content().string(not(containsString("Téléphone"))))
        .andExpect(header().doesNotExist("Set-Cookie"));
    verifyNoInteractions(settings, accounts, authorization, transactions);
  }

  @Test
  @DisplayName("Keeps the public deletion link available with no publisher details configured")
  void publishesExternalDeletionDirection() throws Exception {
    // Given
    when(resources.getResource("classpath:" + PRIVACY_TEMPLATE))
        .thenReturn(new ClassPathResource(PRIVACY_TEMPLATE));

    // When / Then
    mvc.perform(get("/legals/privacy"))
        .andExpect(status().isOk())
        .andExpect(content().contentType("text/html;charset=UTF-8"))
        .andExpect(
            result ->
                LegalDocumentContentTest.validateDeletionDirection(
                    result.getResponse().getContentAsString()))
        .andExpect(header().doesNotExist("Set-Cookie"));
    verifyNoInteractions(settings, accounts, authorization, transactions);
  }

  @Nested
  @TestPropertySource(
      properties = {
        "BLOCKOUT_LEGAL_PUBLISHER_NAME=Camille & <Exemple>",
        "BLOCKOUT_LEGAL_PUBLISHER_SIREN=000 000 000",
        "BLOCKOUT_LEGAL_PUBLISHER_ADDRESS=1 allée fictive & <étage>",
        "BLOCKOUT_LEGAL_PUBLISHER_PHONE=+1 202 555 0142"
      })
  @DisplayName("Configured publisher details")
  class PublisherDetails {
    @Test
    @DisplayName("Displays the supplied publisher details as escaped text in the imprint")
    void publishesPublisherDetails() throws Exception {
      // Given
      when(resources.getResource("classpath:" + IMPRINT_TEMPLATE))
          .thenReturn(new ClassPathResource(IMPRINT_TEMPLATE));

      // When / Then
      mvc.perform(get("/legals/imprint"))
          .andExpect(status().isOk())
          .andExpect(content().string(containsString("Camille &amp; &lt;Exemple&gt;")))
          .andExpect(content().string(containsString("000 000 000")))
          .andExpect(
              content()
                  .string(
                      containsString(
                          "Adresse de domiciliation : 1 allée fictive &amp; &lt;étage&gt;")))
          .andExpect(content().string(containsString("Téléphone : +1 202 555 0142")))
          .andExpect(
              result ->
                  LegalDocumentContentTest.validate(result.getResponse().getContentAsString()));
    }

    @Test
    @DisplayName("Identifies the privacy controller without the imprint-only details")
    void publishesControllerIdentity() throws Exception {
      // Given
      when(resources.getResource("classpath:" + PRIVACY_TEMPLATE))
          .thenReturn(new ClassPathResource(PRIVACY_TEMPLATE));

      // When / Then
      mvc.perform(get("/legals/privacy"))
          .andExpect(status().isOk())
          .andExpect(content().string(containsString("Camille &amp; &lt;Exemple&gt;")))
          .andExpect(content().string(not(containsString("000 000 000"))))
          .andExpect(content().string(not(containsString("1 allée fictive"))))
          .andExpect(content().string(not(containsString("+1 202 555 0142"))))
          .andExpect(
              result ->
                  LegalDocumentContentTest.validate(result.getResponse().getContentAsString()));
    }

    @Test
    @DisplayName("Serves the bundled terms unchanged with publisher details configured")
    void returnsBundledTerms() throws Exception {
      // Given
      ClassPathResource terms = new ClassPathResource("static/legals/terms.html");
      when(resources.getResource("classpath:static/legals/terms.html")).thenReturn(terms);

      // When / Then
      mvc.perform(get("/legals/terms"))
          .andExpect(status().isOk())
          .andExpect(content().contentType("text/html;charset=UTF-8"))
          .andExpect(content().bytes(terms.getContentAsByteArray()))
          .andExpect(content().string(not(containsString("Camille"))))
          .andExpect(content().string(not(containsString("000 000 000"))))
          .andExpect(header().doesNotExist("Set-Cookie"));
      verifyNoInteractions(settings, accounts, authorization, transactions);
    }
  }

  @Test
  @DisplayName("Returns the bundled advertising seller file unchanged during maintenance")
  void returnsBundledAdvertisingSellerFile() throws Exception {
    // Given
    ClassPathResource sellers = new ClassPathResource("static/app-ads.txt");

    // When / Then
    mvc.perform(get("/app-ads.txt"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
        .andExpect(content().bytes(sellers.getContentAsByteArray()))
        .andExpect(header().doesNotExist("Set-Cookie"));
    verifyNoInteractions(resources, settings, accounts, authorization, transactions);
  }

  @ParameterizedTest
  @CsvSource({
    "imprint,templates/legals/imprint.mustache",
    "privacy,templates/legals/privacy.mustache",
    "terms,static/legals/terms.html"
  })
  @DisplayName("Reports an absent resource honestly with a readable UTF-8 404 page")
  void reportsMissingDocument(String kind, String location) throws Exception {
    // Given
    when(resources.getResource("classpath:" + location))
        .thenReturn(new ClassPathResource("legal-fixtures/absent.html"));

    // When / Then
    mvc.perform(get("/legals/" + kind))
        .andExpect(status().isNotFound())
        .andExpect(content().contentType("text/html;charset=UTF-8"))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("Document indisponible")))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("réessayer")));
    verifyNoInteractions(settings, accounts, authorization, transactions);
  }

  @Test
  @DisplayName("Returns the same public resource to an authenticated visitor")
  void returnsDocumentToAuthenticatedVisitor() throws Exception {
    // Given
    when(resources.getResource("classpath:" + PRIVACY_TEMPLATE))
        .thenReturn(new ClassPathResource(PRIVACY_TEMPLATE));
    byte[] publicDocument =
        mvc.perform(get("/legals/privacy"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsByteArray();

    // When / Then
    mvc.perform(get("/legals/privacy").with(jwt().jwt(token -> token.claim("azp", "mobile-test"))))
        .andExpect(status().isOk())
        .andExpect(content().bytes(publicDocument));
    verifyNoInteractions(settings, accounts, authorization, transactions);
  }

  @ParameterizedTest
  @CsvSource({
    "POST,/legals/privacy",
    "PUT,/legals/terms",
    "DELETE,/legals/imprint",
    "GET,/legals/privacy.html",
    "GET,/legals/unknown",
    "POST,/app-ads.txt",
    "GET,/app-ads.txt/"
  })
  @DisplayName("Does not extend public access to other methods or resource paths")
  void keepsPublicExceptionNarrow(String method, String path) throws Exception {
    // Given / When / Then
    mvc.perform(request(HttpMethod.valueOf(method), path)).andExpect(status().isUnauthorized());
    verifyNoInteractions(resources, settings, accounts, authorization, transactions);
  }

  @Test
  @DisplayName("Preserves ordinary public-resource maintenance refusal")
  void preservesOrdinaryMaintenance() throws Exception {
    // Given / When / Then
    mvc.perform(get("/clubs"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:maintenance"));
    verifyNoInteractions(resources, accounts, authorization);
  }

  /** Binds fixture resources explicitly; Spring's context also implements ResourceLoader itself. */
  @TestConfiguration(proxyBeanMethods = false)
  @EnableConfigurationProperties(LegalPublisherProperties.class)
  static class LegalFixtureConfiguration {
    /**
     * Constructs the real controller with test-only resource selection, leaving MVC and security
     * real.
     *
     * @param resources controlled resource lookup outside the servlet boundary
     * @param publisher deployment-supplied values used by the public templates
     * @return controller exercising the same classpath names used by a release
     */
    @Bean
    LegalDocumentsController legalDocumentsController(
        @Qualifier("legalFixtureResources") ResourceLoader resources,
        LegalPublisherProperties publisher) {
      return new LegalDocumentsController(resources, publisher);
    }
  }
}
