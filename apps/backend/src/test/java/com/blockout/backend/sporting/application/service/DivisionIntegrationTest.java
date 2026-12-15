package com.blockout.backend.sporting.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.accounts.application.AccountStore;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.SportFormatEnum;
import com.blockout.backend.generated.ingestion.model.SportGenderEnum;
import com.blockout.backend.sporting.application.ReadSportingResources;
import com.blockout.backend.sporting.application.exception.SportingConflictException;
import com.blockout.backend.sporting.application.model.PoolKey;
import com.blockout.backend.sporting.application.model.SportingClassification;
import com.blockout.backend.sporting.application.model.SportingPresentation.DivisionDefinition;
import com.blockout.backend.sporting.application.model.SportingPresentation.Image;
import com.blockout.backend.sporting.application.model.SportingViews.ClassificationView;
import com.blockout.backend.sporting.application.model.SportingViews.DivisionDetail;
import com.blockout.backend.sporting.application.model.SportingViews.PoolView;
import com.blockout.backend.sporting.infrastructure.DivisionEntity;
import com.blockout.backend.sporting.support.SportingIdentityFixture;
import com.blockout.backend.sporting.support.SportingImageFixture;
import com.blockout.backend.testsupport.InMemoryS3;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import com.blockout.backend.testsupport.PostgresTestDatabase;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/** Exercises persisted lifecycle, name uniqueness and division/classification ordering. */
@Import({PostgresTestConfiguration.class, SportingIdentityFixture.class})
@SpringBootTest
@DisplayName("Division lifecycle transactions")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DivisionIntegrationTest {
  @Autowired private PostgreSQLContainer database;
  @Autowired private com.blockout.backend.access.application.CurrentPermissions permissions;
  @Autowired private ChangeDivisionLifecycle divisions;
  @MockitoSpyBean private InMemoryS3 images;
  @Autowired private ReadSportingConfiguration configurationReads;
  @Autowired private ReadSportingResources resources;
  @Autowired private ChangeSportingClassification classifications;

  @Autowired private SportingIdentityFixture identities;
  @Autowired private ReadSportingAcquisition acquisitionReads;
  @Autowired private ChangeCollectionSeasons seasons;
  @Autowired private AccountStore accounts;
  @Autowired private JdbcTemplate sql;
  @Autowired private EntityManagerFactory entityManagerFactory;
  @Autowired private PlatformTransactionManager transactions;
  private UUID account;

  /**
   * Isolates synthetic division, sporting and account fixtures.
   *
   * @throws Exception if isolated fixture cleanup fails
   */
  @BeforeEach
  void prepareOwners() throws Exception {
    try (Connection connection =
            DriverManager.getConnection(
                database.getJdbcUrl().replace("/postgres", "/blockout"),
                "blockout_migration",
                "harmless-migration");
        Statement fixture = connection.createStatement()) {
      fixture.execute(
          "TRUNCATE sporting_season, sporting_club, sporting_division, account CASCADE");
    }
    account =
        new TransactionTemplate(transactions)
            .execute(
                state ->
                    accounts
                        .create(
                            "https://identity.example.invalid/",
                            "auth0|division",
                            "Operator_157",
                            "operator@example.invalid")
                        .id());
    sql.update(
        "INSERT INTO account_permission(account_id, permission) VALUES (?, 'division-lifecycle.manage'), (?, 'sporting-classification.manage')",
        account,
        account);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("Reads division editor metadata without materializing stored image content")
  void readsDivisionMetadataWithoutLoadingImage(boolean hasLogo) {
    // Given
    // Synthetic stored bytes qualify presence only; the shared validator owns image decoding.
    DivisionDetail original =
        divisions.create(
            account,
            new DivisionDefinition(
                "National 2", "#112233", List.of("#112233", "#445566", "#778899")),
            hasLogo ? new Image(new byte[] {1, 2, 3}, "image/png") : null);
    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean enabled = statistics.isStatisticsEnabled();
    statistics.setStatisticsEnabled(true);
    try {
      long loaded = statistics.getEntityStatistics(DivisionEntity.class.getName()).getLoadCount();

      // When
      DivisionDetail result = configurationReads.division(account, original.id());

      // Then
      assertThat(result).isEqualTo(original);
      assertThat(result.logoUrl() != null).isEqualTo(hasLogo);
      assertThat(
              statistics.getEntityStatistics(DivisionEntity.class.getName()).getLoadCount()
                  - loaded)
          .isZero();
    } finally {
      statistics.setStatisticsEnabled(enabled);
    }
  }

  @Test
  @DisplayName("Rejects case-insensitive duplicate names through the actual unique index")
  void refusesDuplicateName() throws Exception {
    // Given
    byte[] image = SportingImageFixture.image("PNG", 0);
    DivisionDetail original =
        divisions.create(
            account,
            new DivisionDefinition("National 2", "#112233", null),
            new Image(image, "image/png"));

    // When / Then
    assertThatThrownBy(
            () ->
                divisions.create(
                    account, new DivisionDefinition("national 2", "#445566", null), null))
        .isInstanceOf(SportingConflictException.class);
    assertThat(configurationReads.divisions(account, true)).containsExactly(original);
    assertThat(original.logoUrl()).contains("/logo?v=");
    assertThat(resources.divisionLogo(original.id(), null).bytes()).isEqualTo(image);
    assertThat(
            sql.queryForObject(
                "SELECT logo_key FROM sporting_division WHERE id=?", String.class, original.id()))
        .startsWith("images/divisions/");
  }

  @Test
  @DisplayName("Changes activity without changing presentation and accepts repeated desired state")
  void preservesPresentationAndRepeatedState() {
    // Given
    List<String> gradient = List.of("#112233", "#445566", "#778899");
    DivisionDetail original =
        divisions.create(account, new DivisionDefinition("National 2", "#112233", gradient), null);

    // When
    DivisionDetail inactive = divisions.setActive(account, original.id(), false);
    DivisionDetail unchanged = divisions.setActive(account, original.id(), false);

    // Then
    assertThat(inactive.active()).isFalse();
    assertThat(inactive.gradient()).isEqualTo(gradient);
    assertThat(inactive.color()).isEqualTo(original.color());
    assertThat(unchanged).isEqualTo(inactive);
    assertThat(configurationReads.divisions(account, false)).isEmpty();
    assertThat(configurationReads.divisions(account, true)).containsExactly(inactive);
    assertThat(divisions.setActive(account, original.id(), true).active()).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"sporting-presentation.manage", "sporting-classification.manage"})
  @DisplayName("Allows each alternative read grant without granting division lifecycle writes")
  void separatesReadAndWriteGrants(String grant) {
    // Given
    DivisionDetail division =
        divisions.create(account, new DivisionDefinition("National 2", "#112233", null), null);
    sql.update("DELETE FROM account_permission WHERE account_id = ?", account);
    sql.update(
        "INSERT INTO account_permission(account_id, permission) VALUES (?, ?)", account, grant);

    // When
    DivisionDetail read = configurationReads.division(account, division.id());

    // Then
    assertThat(read).isEqualTo(division);
    assertThat(configurationReads.divisions(account, true)).containsExactly(division);
    assertThatThrownBy(
            () -> permissions.requireForRead(account, Permission.MANAGE_DIVISION_LIFECYCLE))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> divisions.setActive(account, division.id(), false))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(
            () ->
                divisions.create(account, new DivisionDefinition("Another", "#112233", null), null))
        .isInstanceOf(AccessDeniedException.class);
  }

  @Test
  @DisplayName("A withdrawn grant during logo upload prevents creation and retires the upload")
  void rechecksGrantAfterUpload() throws Exception {
    // Given
    Image logo = new Image(SportingImageFixture.image("PNG", 0), "image/png");
    ArgumentCaptor<PutObjectRequest> upload = ArgumentCaptor.forClass(PutObjectRequest.class);
    doAnswer(
            invocation -> {
              Object response = invocation.callRealMethod();
              new TransactionTemplate(transactions)
                  .executeWithoutResult(
                      status -> {
                        accounts.lockById(account).orElseThrow();
                        sql.update(
                            "DELETE FROM account_permission WHERE account_id = ? AND permission = 'division-lifecycle.manage'",
                            account);
                      });
              return response;
            })
        .when(images)
        .putObject(upload.capture(), any(RequestBody.class));

    // When / Then
    assertThatThrownBy(
            () ->
                divisions.create(
                    account, new DivisionDefinition("National 2", "#112233", null), logo))
        .isInstanceOf(AccessDeniedException.class);
    assertThat(configurationReads.divisions(account, true)).isEmpty();
    images.assertDiscarded(upload.getValue());
  }

  @Test
  @DisplayName("Lists ordered division metadata with image presence and optional inactive entries")
  void listsDivisionMetadata() {
    // Given
    DivisionDetail beta =
        divisions.create(account, new DivisionDefinition("Beta", "#445566", null), null);
    // Synthetic stored bytes qualify presence only; the shared validator owns image decoding.
    DivisionDetail alpha =
        divisions.create(
            account,
            new DivisionDefinition("alpha", "#112233", List.of("#112233", "#445566", "#778899")),
            new Image(new byte[] {1, 2, 3}, "image/png"));
    DivisionDetail gamma =
        divisions.create(account, new DivisionDefinition("gamma", "#778899", null), null);
    DivisionDetail inactive = divisions.setActive(account, gamma.id(), false);

    // When
    List<DivisionDetail> active = configurationReads.divisions(account, false);
    List<DivisionDetail> all = configurationReads.divisions(account, true);

    // Then
    assertThat(active).containsExactly(alpha, beta);
    assertThat(all).containsExactly(alpha, beta, inactive);
    assertThat(active.getFirst().logoUrl()).isNotNull();
    assertThat(active.getLast().logoUrl()).isNull();
  }

  @Test
  @DisplayName(
      "A correction waiting on a deactivation refuses the now-inactive target without effects")
  void serializesDeactivationAndAssignment() throws Exception {
    // Given
    DivisionDetail original =
        divisions.create(account, new DivisionDefinition("Original", "#112233", null), null);
    DivisionDetail target =
        divisions.create(account, new DivisionDefinition("Target", "#445566", null), null);
    UUID season = seasons.getOrCreate(2026L).id();
    SportingClassification classification =
        new SportingClassification(original.id(), SportFormatEnum._6X6, SportGenderEnum.FEMALE);
    PoolView pool =
        identities.createPool(
            new PoolKey(
                CollectionProviderEnum.FFVB, season, "organizer", "competition", null, null, "A"),
            "pack",
            "Pool",
            classification);
    ClassificationView before = configurationReads.pool(account, pool.id());
    CompletableFuture<Integer> pid = new CompletableFuture<>();
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {

      // When
      Future<?> correction =
          transaction.execute(
              state -> {
                divisions.setActive(account, target.id(), false);
                Future<?> pending =
                    worker.submit(
                        () ->
                            transaction.executeWithoutResult(
                                change -> {
                                  pid.complete(
                                      sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                                  classifications.setPool(
                                      account,
                                      pool.id(),
                                      new SportingClassification(
                                          target.id(),
                                          SportFormatEnum._6X6,
                                          SportGenderEnum.FEMALE));
                                }));
                PostgresTestDatabase.awaitBlocked(sql, pid);
                return pending;
              });

      // Then
      assertThatThrownBy(() -> correction.get(15, TimeUnit.SECONDS))
          .hasCauseInstanceOf(SportingConflictException.class);
      assertThat(configurationReads.pool(account, pool.id())).isEqualTo(before);
      assertThat(acquisitionReads.pool(pool.id()).orElseThrow().classification())
          .isEqualTo(classification);
    }
  }
}
