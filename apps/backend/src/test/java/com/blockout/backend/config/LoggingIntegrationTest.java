package com.blockout.backend.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.blockout.backend.accounts.application.AccountCleanup.Outcome;
import com.blockout.backend.accounts.application.OriginalAccountTargets;
import com.blockout.backend.accounts.application.OriginalTargetCleanup;
import com.blockout.backend.shared.image.ImageObjects;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exercises the application's native logging configuration without starting HTTP or persistence.
 */
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Backend telemetry privacy")
class LoggingIntegrationTest {
  private static final Logger LOG = LoggerFactory.getLogger(LoggingIntegrationTest.class);
  @AutoClose private ConfigurableApplicationContext context;
  private Path logFile;
  private Path cleanupFile;

  @BeforeEach
  void prepareFiles(@TempDir Path directory) {
    logFile = directory.resolve("application.log");
    cleanupFile = directory.resolve("private/account-cleanup.log");
  }

  private void startLogging() {
    startLogging("true", "--logging.file.name=" + logFile);
  }

  private void startLogging(String console, String fileOption) {
    // A cached Spring context can leave Boot logging initialized in this test JVM.
    LoggingSystem.get(getClass().getClassLoader()).cleanUp();
    context =
        TestPropertyValues.of(
                "LOG_FILE=" + logFile.resolveSibling("stale.log"),
                "LOG_PATH=",
                "CONSOLE_LOG_THRESHOLD=")
            .applyToSystemProperties(
                () ->
                    SpringApplication.run(
                        LoggingConfiguration.class,
                        "--spring.main.banner-mode=off",
                        "--spring.main.log-startup-info=false",
                        "--spring.main.web-application-type=none",
                        "--blockout.logging.cleanup-directory=" + cleanupFile.getParent(),
                        "--logging.console.enabled=" + console,
                        fileOption));
  }

  @ParameterizedTest(name = "console={0}, ordinary file={1}")
  @CsvSource({"on, false", "false, true", "false, false"})
  @DisplayName("Only configured outputs receive events even when LOG_FILE survives another context")
  void respectsOrdinaryDestinations(String console, boolean file, CapturedOutput output)
      throws IOException {
    // Given
    Path staleFile = logFile.resolveSibling("stale.log");
    startLogging(console, "--logging.file.path=" + (file ? logFile.getParent() : ""));
    OriginalTargetCleanup cleanup =
        new OriginalTargetCleanup(
            (issuer, subject) -> Outcome.UNAVAILABLE_OR_UNCERTAIN,
            customer -> Outcome.QUEUED,
            mock(ImageObjects.class));

    // When
    LOG.atInfo().addKeyValue("operation", "http_request").log("synthetic-private-message");
    cleanup.clean(
        new OriginalAccountTargets(
            UUID.randomUUID(),
            "https://identity.example.invalid/",
            "auth0|synthetic-subject",
            List.of("known-customer"),
            null));

    // Then
    assertThat(staleFile).doesNotExist();
    assertThat(Files.readAllLines(cleanupFile))
        .singleElement()
        .asString()
        .contains("auth0|synthetic-subject")
        .doesNotContain("http_request");
    assertThat(output.getAll()).doesNotContain("synthetic-");
    if (console.equals("on")) {
      assertThat(output.getOut().lines().toList())
          .singleElement()
          .asString()
          .contains("http_request")
          .doesNotContain("synthetic-");
    } else {
      assertThat(output.getOut()).isEmpty();
    }
    Path ordinary = logFile.resolveSibling("spring.log");
    if (file) {
      assertThat(Files.readAllLines(ordinary))
          .singleElement()
          .asString()
          .contains("http_request")
          .doesNotContain("synthetic-");
    } else {
      assertThat(ordinary).doesNotExist();
    }
  }

  @Test
  @DisplayName("Keeps technical failure context while rejecting free-form sensitive data")
  void excludesSensitiveContext(CapturedOutput output) throws IOException {
    // Given
    startLogging();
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
          .addKeyValue(
              "account_cleanup", Map.of("revenuecat_app_user_id", "unapproved-personal-reference"))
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
    JsonNode event = ordinaryEvent(output);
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
  void excludesPurposeLimitedContent(CapturedOutput output) throws IOException {
    // Given
    startLogging();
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
    JsonNode event = ordinaryEvent(output);
    assertThat(event.path("operation").asText()).isEqualTo("http_request");
    assertThat(event.path("outcome").asText()).isEqualTo("failed");
    assertThat(event.path("error").path("type").asText())
        .isEqualTo(IllegalStateException.class.getName());
    assertThat(event.has("age")).isFalse();
    assertThat(output.getAll())
        .doesNotContain("synthetic-", "receipt", "support_content", "provider_object");
  }

  @Test
  @DisplayName("Ordinary loggers cannot publish cleanup fields through structured data or MDC")
  void rejectsUnownedReferences(CapturedOutput output) throws IOException {
    // Given
    startLogging();
    try (MDC.MDCCloseable ignored =
        MDC.putCloseable("account_cleanup.auth0_subject", "auth0|synthetic-mdc")) {
      // When
      LOG.atWarn()
          .addKeyValue("operation", "account_cleanup")
          .addKeyValue("account_cleanup.original_account_id", "synthetic-dotted")
          .log("Unrelated event");
    }

    // Then
    JsonNode event = ordinaryEvent(output);
    assertThat(event.path("operation").asText()).isEqualTo("account_cleanup");
    assertThat(event.has("account_cleanup")).isFalse();
    assertThat(output.getAll()).doesNotContain("synthetic-");
  }

  @ParameterizedTest(name = "Encodes the original {0} target without provider content")
  @ValueSource(strings = {"auth0", "revenuecat", "s3"})
  @DisplayName("Encodes actual cleanup failures with only the necessary original target")
  void encodesOriginalTargetCleanup(String provider, CapturedOutput output) throws IOException {
    // Given - Only the provider boundaries are controlled.
    startLogging();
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

    try (MDC.MDCCloseable ignored =
        MDC.putCloseable("account_cleanup.auth0_subject", "auth0|synthetic-private-mdc")) {
      // When
      cleanup.clean(
          new OriginalAccountTargets(
              original,
              "https://synthetic-private-issuer.example.invalid/",
              "auth0|synthetic-original",
              List.of("synthetic-original-customer"),
              photoKey));
    }

    // Then
    JsonNode event = privateEvent(output);
    JsonMapper mapper = JsonMapper.builder().build();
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
  }

  @Test
  @DisplayName("Private output rejects extra structured fields, message text and exceptions")
  void limitsPrivateFields(CapturedOutput output) throws IOException {
    // Given
    startLogging();
    Logger owner = LoggerFactory.getLogger(OriginalTargetCleanup.class);
    String original = "00000000-0000-4000-8000-000000000280";

    // When
    owner
        .atWarn()
        .addKeyValue("operation", "account_cleanup")
        .addKeyValue("payload", "synthetic-payload")
        .addKeyValue("account_cleanup.auth0_subject", "synthetic-private-alias")
        .addKeyValue(
            "account_cleanup",
            Map.of(
                "original_account_id",
                original,
                "email",
                "synthetic-private-email@example.invalid",
                "token",
                "synthetic-token"))
        .setCause(new IllegalStateException("synthetic-private-provider-response"))
        .log("synthetic-private-message");

    // Then
    JsonNode event = privateEvent(output);
    assertThat(event.path("account_cleanup").path("original_account_id").asText())
        .isEqualTo(original);
    assertThat(event.path("account_cleanup").size()).isOne();
  }

  @Test
  @DisplayName("Missing RevenueCat evidence produces one diagnostic without a blank target")
  void omitsBlankCustomerReferences(CapturedOutput output) throws IOException {
    // Given
    startLogging();
    UUID original = UUID.fromString("00000000-0000-4000-8000-000000000280");
    OriginalTargetCleanup cleanup =
        new OriginalTargetCleanup(
            (issuer, subject) -> Outcome.REMOVED,
            customer -> Outcome.QUEUED,
            mock(ImageObjects.class));

    // When
    cleanup.clean(
        new OriginalAccountTargets(
            original,
            "https://identity.example.invalid/",
            "auth0|synthetic",
            List.of("", " ", "known-customer"),
            null));

    // Then
    JsonNode event = privateEvent(output);
    assertThat(event.path("reason").asText()).isEqualTo("missing_target");
    assertThat(event.path("provider").asText()).isEqualTo("revenuecat");
    assertThat(event.path("account_cleanup"))
        .isEqualTo(
            JsonMapper.builder()
                .build()
                .valueToTree(Map.of("original_account_id", original.toString())));
  }

  /** One failure belongs to the operator file only, even when both ordinary sinks are active. */
  private JsonNode privateEvent(CapturedOutput output) throws IOException {
    assertThat(output.getAll()).isEmpty();
    assertThat(Files.readAllLines(logFile)).isEmpty();
    List<String> events = Files.readAllLines(cleanupFile);
    assertThat(events).hasSize(1);
    assertThat(events.getFirst())
        .doesNotContain("synthetic-private-", "synthetic-token", "synthetic-payload");
    JsonNode event = JsonMapper.builder().build().readTree(events.getFirst());
    assertThat(event.path("@timestamp").asText()).isNotBlank();
    return event;
  }

  /** Ordinary events must match across both ECS destinations and stay out of operator evidence. */
  private JsonNode ordinaryEvent(CapturedOutput output) throws IOException {
    String event = output.getOut().strip();
    assertThat(Files.readAllLines(logFile)).containsExactly(event);
    assertThat(Files.readAllLines(cleanupFile)).isEmpty();
    return JsonMapper.builder().build().readTree(event);
  }

  /** Supplies only a configuration source; Boot itself owns logging initialization. */
  @Configuration(proxyBeanMethods = false)
  static class LoggingConfiguration {}
}
