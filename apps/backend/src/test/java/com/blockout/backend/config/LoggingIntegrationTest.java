package com.blockout.backend.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.blockout.backend.accounts.application.AccountCleanup.Outcome;
import com.blockout.backend.accounts.application.OriginalAccountTargets;
import com.blockout.backend.accounts.application.OriginalTargetCleanup;
import com.blockout.backend.shared.image.ImageObjects;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Exercises the application's native console encoder without starting HTTP or persistence. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
    classes = LoggingIntegrationTest.LoggingConfiguration.class,
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = {
      "spring.main.banner-mode=off",
      "spring.main.log-startup-info=false",
      "spring.main.keep-alive=false"
    })
@DisplayName("Backend telemetry privacy")
class LoggingIntegrationTest {
  private static final Logger LOG = LoggerFactory.getLogger(LoggingIntegrationTest.class);

  @Test
  @DisplayName("Keeps technical failure context while rejecting free-form sensitive data")
  void excludesSensitiveContext(CapturedOutput output) {
    // Given
    String traceId = "803b448a0489f84084905d3093480352";
    IllegalStateException failure =
        new IllegalStateException("harmless-secret", new RuntimeException("private-provider-body"));
    try (MDC.MDCCloseable tracing = MDC.putCloseable("traceId", traceId);
        MDC.MDCCloseable personal = MDC.putCloseable("email", "private@example.invalid")) {
      // When
      LOG.atError()
          .addKeyValue("operation", "http_request")
          .addKeyValue("outcome", "failed")
          .addKeyValue("authorization", "Bearer harmless-secret")
          .addKeyValue("payload", "private-provider-body")
          .addKeyValue("original_account_id", "unapproved-personal-reference")
          .setCause(failure)
          .log("https://example.invalid/private?token=harmless-secret");
    }

    // Then
    assertThat(output.getAll())
        .doesNotContain(
            "harmless-secret",
            "private-provider-body",
            "private@example.invalid",
            "unapproved-personal-reference",
            "example.invalid/private");
    JsonNode event = JsonMapper.builder().build().readTree(output.getOut().strip());
    assertThat(event.path("service").path("name").asText()).isEqualTo("blockout-backend");
    assertThat(event.path("log").path("level").asText()).isEqualTo("ERROR");
    assertThat(event.path("operation").asText()).isEqualTo("http_request");
    assertThat(event.path("outcome").asText()).isEqualTo("failed");
    assertThat(event.path("traceId").asText()).isEqualTo(traceId);
    assertThat(event.path("error").path("type").asText())
        .isEqualTo(IllegalStateException.class.getName());
    assertThat(event.has("message")).isFalse();
    assertThat(event.path("error").has("stack_trace")).isFalse();
  }

  @Test
  @DisplayName(
      "Excludes advertising, location and support content from ordinary integration errors")
  void excludesPurposeLimitedContent(CapturedOutput output) {
    // Given
    Map<String, Object> provider = Map.of("receipt", "synthetic-private-provider-object");
    try (MDC.MDCCloseable ignored =
        MDC.putCloseable("native_consent", "synthetic-consent-string")) {
      // When
      LOG.atError()
          .addKeyValue("operation", "http_request")
          .addKeyValue("outcome", "failed")
          .addKeyValue("age", 17)
          .addKeyValue("consent", "synthetic-consent-string")
          .addKeyValue("ad_unit_id", "synthetic-ad-unit")
          .addKeyValue("advertising_id", "synthetic-advertising-id")
          .addKeyValue("location", "synthetic-private-location")
          .addKeyValue("support_content", "synthetic-private-support")
          .addKeyValue("attachment", "synthetic-private-image")
          .addKeyValue("provider_object", provider)
          .setCause(new IllegalStateException("synthetic-private-support"))
          .log("synthetic-consent-string");
    }

    // Then
    JsonNode event = JsonMapper.builder().build().readTree(output.getOut().strip());
    assertThat(event.path("operation").asText()).isEqualTo("http_request");
    assertThat(event.path("outcome").asText()).isEqualTo("failed");
    assertThat(event.path("error").path("type").asText())
        .isEqualTo(IllegalStateException.class.getName());
    assertThat(event.has("age")).isFalse();
    assertThat(output.getAll())
        .doesNotContain("synthetic-", "receipt", "support_content", "provider_object");
  }

  @Test
  @DisplayName("Retains only the approved original-target references for private account cleanup")
  void preservesPrivateCleanupTargets(CapturedOutput output) {
    // Given
    String originalAccountId = "00000000-0000-4000-8000-000000000001";

    // When
    LOG.atWarn()
        .addKeyValue("operation", "account_cleanup")
        .addKeyValue("outcome", "uncertain")
        .addKeyValue("provider", "auth0")
        .addKeyValue("account_cleanup.original_account_id", originalAccountId)
        .addKeyValue("account_cleanup.auth0_subject", "auth0|harmless-original")
        .addKeyValue("account_cleanup.revenuecat_app_user_id", "harmless-original")
        .addKeyValue("account_cleanup.email", "private@example.invalid")
        .addKeyValue("account_cleanup.token", "harmless-secret")
        .log("Private cleanup requires manual verification");

    // Then
    assertThat(output.getAll()).doesNotContain("private@example.invalid", "harmless-secret");
    JsonNode event = JsonMapper.builder().build().readTree(output.getOut().strip());
    assertThat(event.path("operation").asText()).isEqualTo("account_cleanup");
    assertThat(event.path("outcome").asText()).isEqualTo("uncertain");
    assertThat(event.path("account_cleanup").path("original_account_id").asText())
        .isEqualTo(originalAccountId);
    assertThat(event.path("account_cleanup").path("auth0_subject").asText())
        .isEqualTo("auth0|harmless-original");
    assertThat(event.path("account_cleanup").path("revenuecat_app_user_id").asText())
        .isEqualTo("harmless-original");
  }

  @ParameterizedTest(name = "Encodes the original {0} target without provider content")
  @ValueSource(strings = {"auth0", "revenuecat", "s3"})
  @DisplayName("Encodes actual cleanup failures with only the necessary original target")
  void encodesOriginalTargetCleanup(String provider, CapturedOutput output) {
    // Given: provider boundaries are controlled; the cleanup owner and ECS encoder are real.
    UUID original = UUID.fromString("00000000-0000-4000-8000-000000000280");
    String photoKey = "images/00000000-0000-4000-8000-000000000001";
    String bucket = "blockout-test-images";
    ImageObjects images = mock(ImageObjects.class);
    if (provider.equals("s3")) {
      when(images.bucket()).thenReturn(bucket);
      doThrow(
              new IllegalStateException(
                  "synthetic-private-photo synthetic-token synthetic-payload"))
          .when(images)
          .delete(photoKey);
    }
    OriginalTargetCleanup cleanup =
        new OriginalTargetCleanup(
            (issuer, subject) -> {
              if (provider.equals("auth0")) {
                throw new IllegalStateException(
                    "synthetic-private-email@example.invalid synthetic-token synthetic-payload");
              }
              return Outcome.REMOVED;
            },
            customer -> {
              if (provider.equals("revenuecat")) {
                throw new IllegalStateException(
                    "synthetic-private-photo synthetic-token synthetic-payload");
              }
              return Outcome.QUEUED;
            },
            images);

    // When
    cleanup.clean(
        new OriginalAccountTargets(
            original,
            "https://synthetic-private-issuer.example.invalid/",
            "auth0|synthetic-original",
            List.of("synthetic-original-customer"),
            photoKey));

    // Then: the object emitted by production keeps its provider-specific private exception.
    JsonMapper mapper = JsonMapper.builder().build();
    JsonNode event = mapper.readTree(output.getOut().strip());
    assertThat(event.path("operation").asText()).isEqualTo("account_cleanup");
    assertThat(event.has("scope")).isFalse();
    assertThat(event.path("provider").asText()).isEqualTo(provider);
    assertThat(event.path("outcome").asText()).isEqualTo("manual_attention");
    assertThat(event.path("reason").asText()).isEqualTo("unavailable_or_uncertain");
    Map<String, String> reference = new LinkedHashMap<>();
    reference.put("original_account_id", original.toString());
    switch (provider) {
      case "auth0" -> reference.put("auth0_subject", "auth0|synthetic-original");
      case "revenuecat" -> reference.put("revenuecat_app_user_id", "synthetic-original-customer");
      case "s3" -> {
        reference.put("s3_bucket", bucket);
        reference.put("s3_object_key", photoKey);
      }
      default -> throw new AssertionError(provider);
    }
    assertThat(event.path("account_cleanup")).isEqualTo(mapper.valueToTree(reference));
    assertThat(output.getAll())
        .doesNotContain("synthetic-private-", "synthetic-token", "synthetic-payload");
  }

  /** Supplies only a configuration source; Boot itself owns logging initialization. */
  @Configuration(proxyBeanMethods = false)
  static class LoggingConfiguration {}
}
