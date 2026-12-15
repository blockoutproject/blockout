package com.blockout.backend.shared.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.blockout.backend.shared.image.ImageObjects.Category;
import com.blockout.backend.testsupport.InMemoryS3;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

@SpringBootTest
@Import(PostgresTestConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("PostgreSQL image publication")
class ImageObjectsIntegrationTest {
  @Autowired private JdbcTemplate sql;
  @Autowired private TransactionTemplate transactions;
  @Autowired private ImageObjects images;
  @Autowired private InMemoryS3 storage;
  @MockitoSpyBean private DataSource dataSource;

  @Test
  @DisplayName("Preserves both objects when PostgreSQL commits but JDBC loses the acknowledgement")
  void preservesUnconfirmedPublication() throws SQLException {
    // Given
    UUID id = UUID.fromString("6a7ccae7-7019-4715-ae2c-7fb7a689912d");
    String original = storage.putImage(new byte[] {1}, "image/png");
    sql.update(
        """
        INSERT INTO account (id, issuer, subject, username, email, photo_key, photo_media_type)
        VALUES (?, 'https://identity.example.invalid/', 'holder', 'Holder', 'holder@example.invalid', ?, 'image/png')
        """,
        id,
        original);
    // Let PostgreSQL finish the real commit, then fail only the caller's acknowledgement.
    DataSource pool = dataSource.unwrap(HikariDataSource.class);
    SQLException lost = new SQLException("Synthetic lost commit acknowledgement", "08006");
    doAnswer(
            call -> {
              Connection connection = (Connection) call.callRealMethod();
              Connection unconfirmed = mock(Connection.class, delegatesTo(connection));
              doAnswer(
                      commit -> {
                        connection.commit();
                        throw lost;
                      })
                  .when(unconfirmed)
                  .commit();
              return unconfirmed;
            })
        .doCallRealMethod()
        .when(pool)
        .getConnection();

    // When
    String replacement;
    try (ImageObjects.Change change = images.change()) {
      replacement = change.upload(Category.PROFILES, new byte[] {2}, "image/png");
      assertThatThrownBy(
              () ->
                  transactions.executeWithoutResult(
                      status ->
                          sql.update(
                              "UPDATE account SET photo_key = ? WHERE id = ?",
                              change.replace(original, replacement),
                              id)))
          .hasRootCause(lost);
    }

    // Then
    assertThat(sql.queryForObject("SELECT photo_key FROM account WHERE id = ?", String.class, id))
        .isEqualTo(replacement);
    assertThat(images.read(original)).containsExactly(1);
    assertThat(images.read(replacement)).containsExactly(2);
  }

  @Test
  @DisplayName("Retires only the previous object when a callback fails after confirmed commit")
  void honorsCommitDespiteCallbackFailure() {
    // Given
    String original = storage.putImage(new byte[] {1}, "image/png");
    RuntimeException failure = new IllegalStateException("Synthetic callback failure");
    TransactionSynchronization callback =
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            throw failure;
          }
        };

    // When
    String replacement;
    try (ImageObjects.Change change = images.change()) {
      replacement = change.upload(Category.PROFILES, new byte[] {2}, "image/png");
      assertThatThrownBy(
              () ->
                  transactions.executeWithoutResult(
                      status -> {
                        change.replace(original, replacement);
                        TransactionSynchronizationManager.registerSynchronization(callback);
                      }))
          .isSameAs(failure);
    }

    // Then
    assertThat(images.read(replacement)).containsExactly(2);
    assertThatThrownBy(() -> images.read(original))
        .hasRootCauseInstanceOf(NoSuchKeyException.class);
  }
}
