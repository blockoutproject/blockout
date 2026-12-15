package com.blockout.backend.shared.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.blockout.backend.shared.image.ImageObjects.Category;
import com.blockout.backend.testsupport.InMemoryS3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

@DisplayName("Application image replacement completion")
class ImageObjectsTest {
  private final Logger logger = (Logger) LoggerFactory.getLogger(ImageObjects.class);
  private final ListAppender<ILoggingEvent> events = new ListAppender<>();
  private final InMemoryS3 s3 = spy(new InMemoryS3());
  private final ImageObjects images =
      new ImageObjects(s3, new ImageStorageProperties("blockout-test-images", "eu-west-3"));

  @BeforeEach
  void captureWarnings() {
    events.start();
    logger.addAppender(events);
  }

  @AfterEach
  void stopCapture() {
    logger.detachAppender(events);
    events.stop();
  }

  @Test
  @DisplayName("Reports the addition and removal separately when the batch outcome is unknown")
  void preservesBothObjectsWhenCompletionIsUnknown() {
    // Given
    byte[] original = {1};
    byte[] replacement = {2};
    String previousKey = s3.putImage(original, "image/png");

    // When
    String replacementKey;
    String unused;
    try (ImageObjects.Change change = images.change()) {
      replacementKey = change.upload(Category.ANNOUNCEMENTS, replacement, "image/png");
      unused = change.upload(Category.ANNOUNCEMENTS, new byte[] {3}, "image/png");
      complete(
          TransactionSynchronization.STATUS_UNKNOWN,
          () -> {
            change.replace(null, replacementKey);
            change.replace(previousKey, null);
            change.replace(null, null);
          });
    }

    // Then
    assertThat(images.read(previousKey)).isEqualTo(original);
    assertThat(images.read(replacementKey)).isEqualTo(replacement);
    assertThatThrownBy(() -> images.read(unused)).hasRootCauseInstanceOf(NoSuchKeyException.class);
    assertThat(events.list)
        .hasSize(2)
        .allSatisfy(event -> assertWarning(event, "transaction_outcome_unknown"));
  }

  @Test
  @DisplayName("A late rollback reports one replacement independently of failed deletions")
  void separatesUncertainPublicationFromCleanupFailures() {
    // Given
    String previous = s3.putImage(new byte[] {1}, "image/png");
    doThrow(SdkClientException.create("Synthetic deletion failure"))
        .doThrow(SdkClientException.create("Another synthetic deletion failure"))
        .doCallRealMethod()
        .when(s3)
        .deleteObject(any(DeleteObjectRequest.class));

    // When
    String replacement;
    String last;
    try (ImageObjects.Change change = images.change()) {
      replacement = change.upload(Category.CLUBS, new byte[] {2}, "image/png");
      change.upload(Category.CLUBS, new byte[] {3}, "image/png");
      change.upload(Category.CLUBS, new byte[] {4}, "image/png");
      last = change.upload(Category.CLUBS, new byte[] {5}, "image/png");
      complete(
          TransactionSynchronization.STATUS_ROLLED_BACK,
          () -> {
            change.replace(previous, replacement);
            TransactionSynchronizationUtils.triggerBeforeCommit(false);
          });
    }

    // Then
    assertThat(images.read(previous)).containsExactly(1);
    assertThat(images.read(replacement)).containsExactly(2);
    assertThatThrownBy(() -> images.read(last)).hasRootCauseInstanceOf(NoSuchKeyException.class);
    assertThat(events.list)
        .satisfiesExactlyInAnyOrder(
            event -> assertWarning(event, "transaction_outcome_unknown"),
            event -> assertWarning(event, "object_deletion_unconfirmed"),
            event -> assertWarning(event, "object_deletion_unconfirmed"));
  }

  /** Drive the completion signals independently of the JDBC driver's failure mapping. */
  private static void complete(int status, Runnable publication) {
    TransactionSynchronizationManager.initSynchronization();
    TransactionSynchronizationManager.setActualTransactionActive(true);
    try {
      publication.run();
      TransactionSynchronizationUtils.triggerAfterCompletion(status);
    } finally {
      TransactionSynchronizationManager.clear();
    }
  }

  private static void assertWarning(ILoggingEvent event, String reason) {
    assertThat(event.getLevel()).isEqualTo(Level.WARN);
    assertThat(event.getFormattedMessage())
        .isEqualTo("Application image cleanup requires verification");
    assertThat(event.getThrowableProxy()).isNull();
    assertThat(event.getKeyValuePairs())
        .extracting(pair -> pair.key, pair -> pair.value)
        .containsExactlyInAnyOrder(
            tuple("operation", "application_image_cleanup"),
            tuple("outcome", "manual_resolution_required"),
            tuple("reason", reason));
  }
}
