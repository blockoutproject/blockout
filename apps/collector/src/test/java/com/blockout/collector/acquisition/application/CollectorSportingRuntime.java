package com.blockout.collector.acquisition.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.blockout.collector.ingestion.IngestionTestClient;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.observation.ObservationRegistry;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Suite-owned executable backend and local signing keys. Only identity and provider inputs are
 * controlled; generated HTTP, security, F01/F02 services and PostgreSQL commits remain real.
 */
final class CollectorSportingRuntime implements AutoCloseable {
  private final HttpServer keys;
  private final RSAKey signingKey;
  private final String issuer;
  private final String baseUrl;
  private final Process backend;
  private final Path backendLog = Path.of("target", "collector-sporting-backend.log");
  private final Duration tokenLifetime;
  final JdbcTemplate sql;

  /**
   * Starts the already packaged backend against an explicitly supplied disposable migrated
   * database.
   *
   * @throws Exception if local keys, startup or the database connection cannot be established
   */
  CollectorSportingRuntime() throws Exception {
    this(Duration.ofMinutes(10));
  }

  /**
   * Starts the same isolated runtime with an explicit local fixture credential lifetime.
   *
   * @param tokenLifetime positive validity used only by this runtime's synthetic signing authority
   * @throws IllegalArgumentException when the fixture lifetime is not positive
   * @throws Exception if local keys, startup or the database connection cannot be established
   */
  CollectorSportingRuntime(Duration tokenLifetime) throws Exception {
    if (tokenLifetime.isZero() || tokenLifetime.isNegative()) {
      throw new IllegalArgumentException("Fixture token lifetime must be positive");
    }
    this.tokenLifetime = tokenLifetime;
    String databaseUrl = required("qualification.database-url");
    String databaseUser = required("qualification.database-user");
    String databasePassword = required("qualification.database-password");
    sql =
        new JdbcTemplate(new DriverManagerDataSource(databaseUrl, databaseUser, databasePassword));
    Path jar = Path.of(required("qualification.backend-jar")).toAbsolutePath();
    assertThat(jar).isRegularFile();
    int port = Integer.parseInt(required("qualification.backend-port"));
    baseUrl = "http://127.0.0.1:" + port;
    Files.createDirectories(backendLog.getParent());
    signingKey = new RSAKeyGenerator(2048).keyID("collector-sporting-local").generate();
    keys = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    keys.createContext(
        "/.well-known/jwks.json",
        exchange -> {
          byte[] json =
              new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, json.length);
          exchange.getResponseBody().write(json);
          exchange.close();
        });
    keys.start();
    issuer = "http://127.0.0.1:" + keys.getAddress().getPort() + "/";
    ProcessBuilder process =
        new ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Xmx384m",
            "-jar",
            jar.toString(),
            "--server.address=127.0.0.1",
            "--server.port=" + port,
            "--blockout.logging.cleanup-directory=target/test-logs",
            "--spring.datasource.url=" + databaseUrl,
            "--spring.datasource.username=" + databaseUser,
            "--spring.datasource.password=" + databasePassword,
            "--blockout.security.issuer=" + issuer,
            "--blockout.security.mobile-audience=local-mobile",
            "--blockout.security.mobile-client-id=local-mobile",
            "--blockout.security.ingestion-audience=local-ingestion",
            "--blockout.security.ingestion-client-id=local-collector",
            "--blockout.notifications.link-announcements-cron=-");
    try {
      backend = process.redirectErrorStream(true).redirectOutput(backendLog.toFile()).start();
    } catch (java.io.IOException failure) {
      keys.stop(0);
      throw failure;
    }
    try (HttpClient health = HttpClient.newHttpClient()) {
      await()
          .atMost(Duration.ofSeconds(45))
          .until(
              () -> {
                assertThat(backend.isAlive())
                    .as("Backend startup; inspect %s", backendLog)
                    .isTrue();
                try {
                  return health
                          .send(
                              HttpRequest.newBuilder(URI.create(baseUrl + "/health"))
                                  .timeout(Duration.ofSeconds(1))
                                  .build(),
                              HttpResponse.BodyHandlers.discarding())
                          .statusCode()
                      == 200;
                } catch (java.io.IOException unavailable) {
                  return false;
                }
              });
    } catch (Throwable failure) {
      close();
      throw failure;
    }
  }

  /** Resets only the explicit disposable database, keeping the backend on its restricted role. */
  void resetSportingDatabase(String... additionalFixtures) throws SQLException {
    try (Connection connection = migrationConnection()) {
      ScriptUtils.executeSqlScript(connection, new ClassPathResource("collector-sporting.sql"));
      for (String fixture : additionalFixtures) {
        ScriptUtils.executeSqlScript(connection, new ClassPathResource(fixture));
      }
    }
  }

  /** Caller-owned migration connection for fixture setup and database fault injection. */
  Connection migrationConnection() throws SQLException {
    return DriverManager.getConnection(
        required("qualification.database-url"),
        required("qualification.migration-user"),
        required("qualification.migration-password"));
  }

  /** Reads the retained primary and follow-up only after completion without interruption. */
  List<UUID> completedPassages(UUID control) {
    return sql.queryForList(
        """
        SELECT cycle.id FROM collection_control AS control
        JOIN collection_cycle AS cycle ON cycle.control_id = control.id
          AND cycle.id IN (control.current_cycle_id, control.current_fast_cycle_id)
        WHERE control.id = ? AND cycle.completed_at IS NOT NULL AND cycle.interruption_reason IS NULL
        """,
        UUID.class,
        control);
  }

  /**
   * Uses the existing production-configured pool/converters, with a native test interceptor for
   * response loss or observation. No backend result is fabricated.
   *
   * @param interceptor controlled request/response boundary
   * @return caller-owned authenticated client and its connection pool
   */
  IngestionTestClient connect(ClientHttpRequestInterceptor interceptor) {
    return connect(ObservationRegistry.NOOP, interceptor);
  }

  /** Returns the native ECS output written by the backend process owned by this suite. */
  Path backendLog() {
    return backendLog;
  }

  /**
   * Connects the generated client with the suite's real observation registry.
   *
   * @param observations suite-owned registry used to instrument actual HTTP exchanges
   * @param interceptor controlled request/response boundary
   * @return caller-owned authenticated client and its connection pool
   */
  IngestionTestClient connect(
      ObservationRegistry observations, ClientHttpRequestInterceptor interceptor) {
    IngestionTestClient transport = IngestionTestClient.connect(baseUrl, observations, interceptor);
    transport
        .api()
        .setBearerToken(
            token(
                "local-collector@clients",
                "local-ingestion",
                "local-collector",
                "sporting:ingest"));
    return transport;
  }

  /**
   * Supplies a local mobile principal for real administrative HTTP setup; business grants remain in
   * PostgreSQL and no external identity provider is contacted.
   *
   * @param subject exact synthetic account subject
   * @return signed token accepted only by this suite's backend
   */
  String mobileToken(String subject) {
    return token(subject, "local-mobile", "local-mobile", "");
  }

  /** Returns this suite's local issuer for synthetic account fixture association. */
  String issuer() {
    return issuer;
  }

  /** Returns the actual backend origin for native administrative HTTP requests. */
  String baseUrl() {
    return baseUrl;
  }

  /**
   * Signs a principal for the explicit fixture lifetime against the suite-owned key endpoint.
   *
   * @param subject synthetic principal identity
   * @param audience selected local API audience
   * @param client selected local client identity
   * @param scope explicit OAuth scope, empty for mobile business-grant checks
   * @return compact signed bearer
   */
  private String token(String subject, String audience, String client, String scope) {
    Instant now = Instant.now();
    return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(signingKey)))
        .encode(
            JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).keyId(signingKey.getKeyID()).build(),
                JwtClaimsSet.builder()
                    .issuer(issuer)
                    .subject(subject)
                    .audience(List.of(audience))
                    .issuedAt(now)
                    .expiresAt(now.plus(tokenLifetime))
                    .claim("azp", client)
                    .claim("scope", scope)
                    .build()))
        .getTokenValue();
  }

  /**
   * Requires explicit operational inputs; this opt-in suite has no production or default database.
   *
   * @param name required JVM property
   * @return supplied value
   */
  private static String required(String name) {
    String value = System.getProperty(name);
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("Missing " + name);
    }
    return value;
  }

  /**
   * Stops only the backend process and key listener created by this suite.
   *
   * @throws Exception if waiting for owned process termination is interrupted
   */
  @Override
  public void close() throws Exception {
    try {
      backend.destroy();
      if (!backend.waitFor(10, TimeUnit.SECONDS)) {
        backend.destroyForcibly();
        assertThat(backend.waitFor(10, TimeUnit.SECONDS)).isTrue();
      }
    } finally {
      keys.stop(0);
    }
  }
}
