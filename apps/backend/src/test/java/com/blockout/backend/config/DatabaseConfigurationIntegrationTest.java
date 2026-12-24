package com.blockout.backend.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.backend.BackendApplication;
import com.blockout.backend.testsupport.PostgresTestDatabase;
import com.blockout.testsupport.persistence.StartupFixture;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Proves startup and role separation against disposable PostgreSQL using the actual local role
 * script.
 */
@Testcontainers
@DisplayName("Explicit database creation and application startup")
class DatabaseConfigurationIntegrationTest {
  @Container private static final PostgreSQLContainer DATABASE = PostgresTestDatabase.create();
  private static final String MASTER = "db/changelog/db.changelog-master.xml";

  @Test
  @DisplayName(
      "Starts the real HTTP application after explicit baseline creation with application credentials")
  void startsAfterBaselineCreation() throws Exception {
    // Given
    createSchema("migrated");
    applyMasterTwice("migrated");
    migrate("migrated", "db/changelog/database-fixture.xml");

    // When
    try (ConfigurableApplicationContext context = startApplication("migrated")) {
      // Then
      assertAnnouncementMigration(context.getBean(JdbcTemplate.class));
      assertThat(((WebServerApplicationContext) context).getWebServer().getPort()).isPositive();
    }
  }

  @Test
  @DisplayName("Preserves pools, permissions, settings and sequence state on V2 upgrade")
  void upgradesExistingSchema() throws Exception {
    // Given the seven immutable changesets deployed in v2.0.4
    createSchema("upgrade");
    try (Connection connection = migrationConnection("upgrade");
        Liquibase liquibase = openChangelog(connection, MASTER)) {
      liquibase.update(7, new Contexts(), new LabelExpression());
    }
    try (Connection connection = applicationConnection("upgrade")) {
      JdbcTemplate sql = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      sql.update(
          """
          INSERT INTO account(id, issuer, subject, username, email)
          VALUES (gen_random_uuid(), 'fixture', 'operator', 'Operator', 'operator@example.invalid')
          """);
      sql.update(
          "INSERT INTO account_permission(account_id, permission) SELECT id, 'maintenance.manage' FROM account");
      sql.update("UPDATE access_settings SET message='Prepared' WHERE id='maintenance'");
      sql.execute("SELECT nextval('collection_cycle_order')");
      UUID season = UUID.fromString("00000000-0000-4000-8000-000000000001");
      UUID pack = UUID.fromString("00000000-0000-4000-8000-000000000002");
      UUID pool = UUID.fromString("00000000-0000-4000-8000-000000000003");
      insertPool(sql, season, pack, pool);

      // When
      applyMasterTwice("upgrade");

      // Then
      assertAnnouncementMigration(sql, "maintenance.manage");
      assertThat(
              sql.queryForObject(
                  "SELECT message FROM access_settings WHERE id='maintenance'", String.class))
          .isEqualTo("Prepared");
      assertThat(sql.queryForObject("SELECT nextval('collection_cycle_order')", Long.class))
          .isEqualTo(2L);
      assertThat(
              sql.queryForObject(
                  """
                  SELECT source_name FROM sporting_pool
                  WHERE id = ? AND provider = 'FFVB' AND last_sporting_change_at IS NULL
                  """,
                  String.class,
                  pool))
          .isEqualTo("Existing pool");
    }
  }

  @Test
  @DisplayName("An existing control and runtime grant no provider access on upgrade")
  void upgradesProviderAccess() throws Exception {
    // Given the deployed schema through collection-ffvb-admission
    String schema = "provider_access";
    createSchema(schema);
    try (Connection connection = migrationConnection(schema);
        Liquibase liquibase = openChangelog(connection, MASTER)) {
      liquibase.update(11, new Contexts(), new LabelExpression());
    }
    try (Connection connection = applicationConnection(schema)) {
      JdbcTemplate sql = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      UUID runtime = UUID.randomUUID();
      sql.update("UPDATE collector_runtime SET incarnation_id = ? WHERE id = 1", runtime);
      sql.update(
          """
          UPDATE collection_control SET enabled = TRUE, last_success_at = '2026-01-01T10:00:00Z'
          WHERE family = 'CLUB_SHEETS'
          """);

      // When
      applyMasterTwice(schema);

      // Then
      assertThat(
              sql.queryForObject(
                  "SELECT hold FROM collection_provider_access WHERE provider = 'FFVB'",
                  String.class))
          .isEqualTo("REVIEW");
      assertThat(sql.queryForObject("SELECT incarnation_id FROM collector_runtime", UUID.class))
          .isEqualTo(runtime);
      assertThat(
              sql.queryForObject(
                  """
                  SELECT enabled AND last_success_at = '2026-01-01T10:00:00Z'
                  FROM collection_control WHERE family = 'CLUB_SHEETS'
                  """,
                  Boolean.class))
          .isTrue();
    }
  }

  @Test
  @DisplayName("Retained publication pairs prove both roles and new candidates default to neither")
  void upgradesPublicationRoles() throws Exception {
    // Given a proven pair recorded before independent role comparisons
    String schema = "publication_roles";
    createSchema(schema);
    try (Connection connection = migrationConnection(schema);
        Liquibase liquibase = openChangelog(connection, MASTER)) {
      liquibase.update(13, new Contexts(), new LabelExpression());
    }
    try (Connection connection = applicationConnection(schema)) {
      JdbcTemplate sql = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      UUID season = new UUID(0, 1);
      UUID pool = new UUID(0, 2);
      UUID binding = new UUID(0, 3);
      insertPool(sql, season, new UUID(0, 4), pool);
      sql.update(
          """
          INSERT INTO collection_source_binding(id, season_id, provider, organizer_reference,
                                                validation_state, locked, launched)
          VALUES (?, ?, 'FFVB', 'synthetic', 'QUALIFIED', TRUE, TRUE)
          """,
          binding,
          season);
      String insert =
          """
          INSERT INTO collection_ffvb_publication(source_binding_id, pool_id, individual_url, shared_url)
          VALUES (?, ?, 'individual', 'shared')
          """;
      sql.update(insert, binding, pool);

      // When
      applyMasterTwice(schema);

      // Then
      assertThat(
              sql.queryForObject(
                  "SELECT calendar_verified AND standings_verified FROM collection_ffvb_publication",
                  Boolean.class))
          .isTrue();
      sql.update("DELETE FROM collection_ffvb_publication WHERE pool_id = ?", pool);
      sql.update(insert, binding, pool);
      assertThat(
              sql.queryForObject(
                  "SELECT calendar_verified OR standings_verified FROM collection_ffvb_publication",
                  Boolean.class))
          .isFalse();
    }
  }

  private static void insertPool(JdbcTemplate sql, UUID season, UUID pack, UUID pool) {
    sql.update(
        "INSERT INTO sporting_season(id, start_year, label) VALUES (?, 2026, '2026/2027')", season);
    sql.update(
        """
        INSERT INTO sporting_pack(id, season_id, provider, organizer_reference, reference)
        VALUES (?, ?, 'FFVB', 'synthetic', 'pack')
        """,
        pack,
        season);
    sql.update(
        """
        INSERT INTO sporting_pool(id, season_id, pack_id, provider, organizer_reference,
                                  competition_reference, reference, source_name)
        VALUES (?, ?, ?, 'FFVB', 'synthetic', 'competition', 'pool', 'Existing pool')
        """,
        pool,
        season,
        pack);
  }

  private void applyMasterTwice(String schema) throws Exception {
    migrate(schema, MASTER);
    try (Connection connection = migrationConnection(schema);
        Liquibase liquibase = openChangelog(connection, MASTER)) {
      Contexts contexts = new Contexts();
      LabelExpression labels = new LabelExpression();
      assertThat(liquibase.listUnrunChangeSets(contexts, labels)).isEmpty();
      liquibase.update(contexts, labels);
    }
  }

  private void assertAnnouncementMigration(JdbcTemplate sql, String... expectedPermissions) {
    assertThat(
            sql.queryForList(
                """
                SELECT id FROM announcement_draft
                WHERE wording_mode IS NULL AND start_date IS NULL AND end_date IS NULL
                """,
                Integer.class))
        .containsExactly(1);
    assertThat(sql.queryForList("SELECT permission FROM account_permission", String.class))
        .containsExactly(expectedPermissions);
    assertThat(
            sql.queryForObject(
                "SELECT count(*) FROM databasechangelog WHERE id='announcements-initial'",
                Integer.class))
        .isOne();
  }

  @Test
  @DisplayName("Allows application credentials to insert, update and delete migrated data")
  void allowsApplicationDataWrites() throws Exception {
    // Given
    createSchema("writable");
    migrate("writable", "db/changelog/database-fixture.xml");
    try (Connection connection = applicationConnection("writable");
        Statement sql = connection.createStatement()) {
      // When
      int inserted =
          sql.executeUpdate("INSERT INTO startup_fixture(id, label) VALUES (1, 'safe fixture')");
      int updated = sql.executeUpdate("UPDATE startup_fixture SET label = 'updated' WHERE id = 1");
      int deleted = sql.executeUpdate("DELETE FROM startup_fixture WHERE id = 1");

      // Then
      assertThat(inserted).isEqualTo(1);
      assertThat(updated).isEqualTo(1);
      assertThat(deleted).isEqualTo(1);
    }
  }

  @Test
  @DisplayName("Refuses startup when a mapped table is missing without initializing its schema")
  void rejectsMissingSchema() throws Exception {
    // Given
    createSchema("missing");

    // When / Then
    assertThatThrownBy(() -> startApplication("missing").close())
        .hasStackTraceContaining("Schema validation: missing table");
    try (Connection connection = applicationConnection("missing");
        Statement sql = connection.createStatement();
        ResultSet tables =
            sql.executeQuery(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'missing'")) {
      assertThat(tables.next()).isTrue();
      assertThat(tables.getInt(1)).isZero();
    }
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          create | CREATE TABLE forbidden(id bigint)
          alter  | ALTER TABLE startup_fixture ADD COLUMN forbidden text
          """)
  @DisplayName("Denies application schema writes")
  void refusesApplicationDdl(String operation, String statement) throws Exception {
    // Given
    String schema = "restricted_" + operation;
    createSchema(schema);
    migrate(schema, "db/changelog/database-fixture.xml");
    try (Connection connection = applicationConnection(schema);
        Statement sql = connection.createStatement()) {
      // When / Then
      assertThatThrownBy(() -> sql.execute(statement))
          .isInstanceOfSatisfying(
              SQLException.class,
              sqlFailure -> assertThat(sqlFailure.getSQLState()).isEqualTo("42501"));
    }
  }

  /**
   * Creates an isolated schema as its migration owner, granting only the local application policy.
   *
   * @param schema constant test-owned schema name, never external input
   * @throws SQLException if isolated role setup fails
   */
  private void createSchema(String schema) throws SQLException {
    try (Connection connection = migrationConnection(schema);
        Statement sql = connection.createStatement()) {
      sql.execute("CREATE SCHEMA " + schema);
      sql.execute("GRANT USAGE ON SCHEMA " + schema + " TO blockout_app");
      sql.execute(
          "ALTER DEFAULT PRIVILEGES IN SCHEMA "
              + schema
              + " GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO blockout_app");
      sql.execute(
          "ALTER DEFAULT PRIVILEGES IN SCHEMA "
              + schema
              + " GRANT USAGE, SELECT ON SEQUENCES TO blockout_app");
    }
  }

  private Connection migrationConnection(String schema) throws SQLException {
    return DriverManager.getConnection(url(schema), "blockout_migration", "harmless-migration");
  }

  private Liquibase openChangelog(Connection connection, String changelog)
      throws LiquibaseException {
    return new Liquibase(
        changelog, new ClassLoaderResourceAccessor(), new JdbcConnection(connection));
  }

  /**
   * Runs the same Liquibase engine explicitly, before starting any application context.
   *
   * @param schema isolated schema owned by the migration role
   * @param changelog classpath XML entry point
   * @throws Exception if the migration cannot complete
   */
  private void migrate(String schema, String changelog) throws Exception {
    try (Connection connection = migrationConnection(schema);
        Liquibase liquibase = openChangelog(connection, changelog)) {
      liquibase.update(new Contexts(), new LabelExpression());
    }
  }

  /**
   * Starts the production entry point with only test-owned connection and entity inputs.
   *
   * @param schema isolated schema to validate
   * @return a caller-owned running application context
   */
  private ConfigurableApplicationContext startApplication(String schema) {
    return new SpringApplicationBuilder(BackendApplication.class, FixtureConfiguration.class)
        .run(
            "--server.port=0",
            "--spring.datasource.url=" + url(schema),
            "--spring.datasource.username=blockout_app",
            "--spring.datasource.password=harmless-app",
            "--spring.main.banner-mode=off");
  }

  /**
   * Opens the restricted connection used to verify DML and forbidden DDL.
   *
   * @param schema isolated test schema
   * @return connection to close after assertions
   * @throws SQLException if the application role cannot connect
   */
  private Connection applicationConnection(String schema) throws SQLException {
    return DriverManager.getConnection(url(schema), "blockout_app", "harmless-app");
  }

  /**
   * Selects a per-test schema without changing the shared disposable container's database.
   *
   * @param schema isolated test schema
   * @return JDBC URL for the explicitly provisioned Blockout database
   */
  private String url(String schema) {
    return DATABASE.getJdbcUrl().replace("/postgres", "/blockout") + "&currentSchema=" + schema;
  }

  /** Adds the fixture while retaining all application mappings for their native repositories. */
  @TestConfiguration(proxyBeanMethods = false)
  @EntityScan(basePackageClasses = {StartupFixture.class, BackendApplication.class})
  static class FixtureConfiguration {}
}
