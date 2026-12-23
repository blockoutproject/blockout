package com.blockout.collector.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.collector.config.AcquisitionProperties.PermitSettings;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.assertj.core.util.Throwables;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/** Loads the shipped acquisition YAML through native binding, isolated from host configuration. */
@DisplayName("Collector acquisition configuration")
class AcquisitionPropertiesIntegrationTest {
  private final ApplicationContextRunner application = application(Map.of());

  @Test
  @DisplayName("Starts with conservative shared provider limits and no document associations")
  void bindsDefaults() {
    // Given
    // The runner loads only the committed application YAML in a controlled environment.

    // When
    application.run(
        context -> {
          // Then
          assertThat(context).hasNotFailed();
          AcquisitionProperties properties = context.getBean(AcquisitionProperties.class);
          assertThat(properties.ffvbOrigins())
              .containsExactly("https://www.ffvb.org", "https://www.ffvbbeach.org");
          assertThat(properties.lnvOrigins())
              .containsExactly("https://www.lnv.fr", "https://lnv-web.dataproject.com");
          assertThat(properties.ignOrigins()).containsExactly("https://data.geopf.fr");
          assertThat(properties.lnvProxy()).isNullOrEmpty();
          assertThat(properties.ignProxy()).isNullOrEmpty();
          assertThat(context.getBean(SportsUserAgentProperties.class))
              .isEqualTo(new SportsUserAgentProperties("blockout", ""));
          assertThat(context.getBean(FfvbLimits.class))
              .isEqualTo(new FfvbLimits(Duration.ofMillis(200), null, null));
          assertThat(properties.timeout()).isEqualTo(Duration.ofSeconds(15));
          assertThat(properties.maxResponseBytes()).isEqualTo(8 * 1024 * 1024);
          assertThat(properties.maxRedirects()).isEqualTo(3);
          assertThat(properties.ordinaryConcurrency()).isEqualTo(2);
          assertThat(properties.permitsPerPeriod()).isEqualTo(1);
          assertThat(properties.ordinaryRefreshPeriod()).isEqualTo(Duration.ofSeconds(1));
          assertThat(properties.permitTimeout()).isEqualTo(Duration.ofSeconds(5));
          assertThat(
                  List.of(
                      properties.resolvePermitSettings(properties.lnvBudget()),
                      properties.resolvePermitSettings(properties.ignBudget())))
              .containsOnly(new PermitSettings(Duration.ofSeconds(1), Duration.ofSeconds(5)));
          assertThat(properties.documentTeamAssociations()).isEmpty();
        });
  }

  @Test
  @DisplayName("Binds deployment environment overrides through native Spring configuration")
  void bindsEnvironmentOverrides() {
    // Given
    ApplicationContextRunner configured =
        application(
            Map.of(
                "BLOCKOUT_ACQUISITION_TIMEOUT", "250ms",
                "BLOCKOUT_ACQUISITION_CONCURRENCY", "1",
                "BLOCKOUT_ACQUISITION_FFVB_PEAK_PERIOD", "3350ms",
                "BLOCKOUT_ACQUISITION_FFVB_STARTS_PER_MINUTE", "18",
                "BLOCKOUT_ACQUISITION_FFVB_CONCURRENCY", "1",
                "BLOCKOUT_ACQUISITION_REFRESH_PERIOD", "1500ms",
                "BLOCKOUT_ACQUISITION_FFVB_PROXY", "http://ffvb.example.invalid:3128",
                "BLOCKOUT_ACQUISITION_LNV_PROXY", "http://lnv.example.invalid:8080",
                "BLOCKOUT_ACQUISITION_IGN_PROXY", "http://ign.example.invalid:3128",
                "BLOCKOUT_ACQUISITION_LNV_ORIGINS", "https://source.example.invalid"));

    // When
    configured.run(
        context -> {
          // Then
          assertThat(context).hasNotFailed();
          AcquisitionProperties properties = context.getBean(AcquisitionProperties.class);
          assertThat(properties.timeout()).isEqualTo(Duration.ofMillis(250));
          assertThat(properties.ordinaryConcurrency()).isEqualTo(1);
          assertThat(context.getBean(FfvbLimits.class))
              .isEqualTo(new FfvbLimits(Duration.ofMillis(3350), 18, 1));
          assertThat(properties.ordinaryRefreshPeriod()).isEqualTo(Duration.ofMillis(1500));
          assertThat(properties.permitTimeout()).isEqualTo(Duration.ofSeconds(5));
          assertThat(properties.lnvOrigins()).containsExactly("https://source.example.invalid");
          assertThat(properties.ffvbProxy()).isEqualTo("http://ffvb.example.invalid:3128");
          assertThat(properties.ignProxy()).isEqualTo("http://ign.example.invalid:3128");
          assertThat(properties.lnvProxy()).isEqualTo("http://lnv.example.invalid:8080");
        });
  }

  @Test
  @DisplayName("Shares overrides across providers unless the provider sets its own value")
  void inheritsSharedSpringProperties() {
    // Given
    ApplicationContextRunner configured =
        application.withPropertyValues(
            "blockout.acquisition.concurrency-per-provider=8",
            "blockout.acquisition.refresh-period=2s",
            "blockout.acquisition.permit-timeout=8s",
            "blockout.acquisition.lnv-budget.refresh-period=3s",
            "blockout.acquisition.ign-budget.permit-timeout=4s");

    // When
    configured.run(
        context -> {
          // Then
          assertThat(context).hasNotFailed();
          AcquisitionProperties properties = context.getBean(AcquisitionProperties.class);
          assertThat(properties.ordinaryConcurrency()).isEqualTo(8);
          assertThat(properties.ordinaryRefreshPeriod()).isEqualTo(Duration.ofSeconds(2));
          assertThat(properties.resolvePermitSettings(properties.lnvBudget()))
              .isEqualTo(new PermitSettings(Duration.ofSeconds(3), Duration.ofSeconds(8)));
          assertThat(properties.resolvePermitSettings(properties.ignBudget()))
              .isEqualTo(new PermitSettings(Duration.ofSeconds(2), Duration.ofSeconds(4)));
        });
  }

  @ParameterizedTest
  @CsvSource({
    "timeout=0s, timeout",
    "timeout=-1s, timeout",
    "timeout=, timeout",
    "max-response-bytes=0, maxResponseBytes",
    "max-redirects=-1, maxRedirects",
    "concurrency-per-provider=0, concurrencyPerProvider",
    "permits-per-period=0, permitsPerPeriod",
    "refresh-period=0s, refreshPeriod",
    "ffvb-budget.peak-period=199ms, peakPeriod",
    "ffvb-budget.starts-per-minute=0, startsPerMinute",
    "ffvb-budget.concurrency=5, concurrency",
    "lnv-budget.refresh-period=0s, lnvBudget.refreshPeriod",
    "ign-budget.refresh-period=0s, ignBudget.refreshPeriod",
    "lnv-budget.permit-timeout=-1s, lnvBudget.permitTimeout",
    "ign-budget.permit-timeout=-1s, ignBudget.permitTimeout",
    "permit-timeout=-1s, permitTimeout",
    "lnv-origins=, lnvOrigins",
    "ign-origins=ftp://source.example.invalid, ignOrigins",
    "ffvb-proxy=http://proxy.invalid:9090/path, ffvbProxyValid",
    "lnv-proxy=http://proxy.invalid:9090/path, lnvProxyValid",
    "ign-proxy=http://proxy.invalid:9090/path, ignProxyValid",
    "lnv-origins=https://source.example.invalid/path, lnvOrigins",
    "ign-origins=https://user@source.example.invalid, ignOrigins"
  })
  @DisplayName("Rejects invalid source boundaries or unbounded acquisition settings")
  void rejectsInvalidSettings(String setting, String field) {
    // Given
    ApplicationContextRunner configured =
        application.withPropertyValues("blockout.acquisition." + setting);

    // When
    configured.run(
        context -> {
          // Then
          assertThat(context).hasFailed();
          assertThat(context.getStartupFailure())
              .hasRootCauseInstanceOf(BindValidationException.class)
              .hasStackTraceContaining(field);
        });
  }

  @Test
  @DisplayName("Allows native reads without redirects or permit waiting")
  void allowsImmediateRefusal() {
    // Given
    ApplicationContextRunner configured =
        application.withPropertyValues(
            "blockout.acquisition.max-redirects=0", "blockout.acquisition.permit-timeout=0s");

    // When
    configured.run(
        context -> {
          // Then
          assertThat(context).hasNotFailed();
        });
  }

  @Test
  @DisplayName("Binds independent permit settings for LNV and IGN")
  void bindsProviderOverrides() {
    // Given
    ApplicationContextRunner configured =
        application(
            Map.of(
                "BLOCKOUT_ACQUISITION_LNV_REFRESH_PERIOD", "3s",
                "BLOCKOUT_ACQUISITION_LNV_PERMIT_TIMEOUT", "6s",
                "BLOCKOUT_ACQUISITION_IGN_REFRESH_PERIOD", "4s",
                "BLOCKOUT_ACQUISITION_IGN_PERMIT_TIMEOUT", "7s"));

    // When
    configured.run(
        context -> {
          // Then
          assertThat(context).hasNotFailed();
          AcquisitionProperties properties = context.getBean(AcquisitionProperties.class);
          assertThat(properties.resolvePermitSettings(properties.lnvBudget()))
              .isEqualTo(new PermitSettings(Duration.ofSeconds(3), Duration.ofSeconds(6)));
          assertThat(properties.resolvePermitSettings(properties.ignBudget()))
              .isEqualTo(new PermitSettings(Duration.ofSeconds(4), Duration.ofSeconds(7)));
          assertThat(properties.ordinaryRefreshPeriod()).isEqualTo(Duration.ofSeconds(1));
          assertThat(properties.permitTimeout()).isEqualTo(Duration.ofSeconds(5));
        });
  }

  @Test
  @DisplayName("Keeps verified document labels scoped by season, championship and native team")
  void bindsScopedDocumentAssociations() {
    // Given
    ApplicationContextRunner configured =
        application.withPropertyValues(
            "blockout.acquisition.document-team-associations[0].season-start-year=2026",
            "blockout.acquisition.document-team-associations[0].championship-reference=championship-test",
            "blockout.acquisition.document-team-associations[0].native-team-reference=0042",
            "blockout.acquisition.document-team-associations[0].xml-team-label=Example team");

    // When
    configured.run(
        context -> {
          // Then
          assertThat(context).hasNotFailed();
          assertThat(context.getBean(AcquisitionProperties.class).documentTeamAssociations())
              .containsExactly(
                  new AcquisitionProperties.DocumentTeamAssociation(
                      2026, "championship-test", "0042", "Example team"));
        });
  }

  @Test
  @DisplayName("Rejects an unscoped document association")
  void rejectsUnscopedDocumentAssociation() {
    // Given
    ApplicationContextRunner configured =
        application.withPropertyValues(
            "blockout.acquisition.document-team-associations[0].season-start-year=2026",
            "blockout.acquisition.document-team-associations[0].native-team-reference=0042",
            "blockout.acquisition.document-team-associations[0].xml-team-label=Example team");

    // When
    configured.run(
        context -> {
          // Then
          assertThat(context).hasFailed();
          assertThat(context.getStartupFailure())
              .hasRootCauseInstanceOf(BindValidationException.class)
              .hasStackTraceContaining("championshipReference");
        });
  }

  @Test
  @DisplayName("Binds the sports user agents from the environment")
  void bindsSportsUserAgent() {
    // Given
    ApplicationContextRunner configured =
        application(
            Map.of(
                "BLOCKOUT_ACQUISITION_LNV_USER_AGENT",
                "lnv-test/2.0",
                "BLOCKOUT_ACQUISITION_FFVB_USER_AGENT",
                "ffvb-test/1.0"));

    // When / Then
    configured.run(
        context ->
            assertThat(context.getBean(SportsUserAgentProperties.class))
                .isEqualTo(new SportsUserAgentProperties("ffvb-test/1.0", "lnv-test/2.0")));
  }

  @ParameterizedTest(name = "{index}")
  @ValueSource(
      strings = {
        " ",
        " collector-test",
        "collector-test ",
        "collector-test\tvalue",
        "collector-test\u007f",
        "collector-test\r\nInjected: value",
        "collector-testé"
      })
  @DisplayName("Rejects an invalid user agent at startup without echoing the header")
  void rejectsInvalidUserAgent(String value) {
    // Given
    ApplicationContextRunner configured =
        application(
            Map.of(
                "BLOCKOUT_ACQUISITION_LNV_USER_AGENT",
                value,
                "BLOCKOUT_ACQUISITION_FFVB_USER_AGENT",
                value));

    // When
    configured.run(
        context -> {
          // Then
          Throwable failure = context.getStartupFailure();
          assertThat(failure).hasRootCauseInstanceOf(BindValidationException.class);
          assertThat(Throwables.getStackTrace(failure))
              .contains("LNV", "FFVB")
              .doesNotContain("collector-test");
        });
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://proxy.invalid:443",
        "http://proxy.invalid",
        "http://proxy.invalid:0",
        "http://proxy.invalid:65536",
        "http://proxy.invalid:80?query",
        "http://proxy.invalid:80#fragment",
        "http://:80",
        "http://user:example@proxy.invalid:80",
        "http://user:example@invalid host:80"
      })
  @DisplayName("Rejects invalid proxy configuration without echoing the endpoint")
  void rejectsInvalidProxy(String endpoint) {
    // Given
    ApplicationContextRunner configured =
        application(Map.of("BLOCKOUT_ACQUISITION_IGN_PROXY", endpoint));

    // When
    configured.run(
        context -> {
          // Then
          assertThat(context).hasFailed();
          assertThat(context.getStartupFailure())
              .hasRootCauseInstanceOf(BindValidationException.class)
              .hasStackTraceContaining("ignProxyValid");
          assertThat(Throwables.getStackTrace(context.getStartupFailure()))
              .doesNotContain(endpoint);
        });
  }

  /**
   * Prepares native binding against the shipped YAML without unrelated application components.
   *
   * @param environment scenario-owned variables replacing the host environment
   * @return an unstarted configuration context isolated from system properties and local files
   */
  private static ApplicationContextRunner application(Map<String, Object> environment) {
    return new ApplicationContextRunner()
        .withPropertyValues("spring.config.location=classpath:/application.yaml")
        .withInitializer(
            context -> {
              context
                  .getEnvironment()
                  .getPropertySources()
                  .replace(
                      StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                      new SystemEnvironmentPropertySource(
                          StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                          environment));
              context
                  .getEnvironment()
                  .getPropertySources()
                  .remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
            })
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(BindingConfiguration.class);
  }

  /** Enables only native binding and validation for the acquisition settings. */
  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties({
    AcquisitionProperties.class,
    SportsUserAgentProperties.class,
    FfvbLimits.class
  })
  static class BindingConfiguration {}
}
