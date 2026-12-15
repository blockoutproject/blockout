package com.blockout.backend.shared.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.blockout.backend.shared.image.ImageObjects.Category;
import com.blockout.backend.testsupport.InMemoryS3;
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
  @Test
  @DisplayName("Reports an uncertain batch once and discards only the unused upload")
  void preservesBothObjectsWhenCompletionIsUnknown() {
    // Given
    InMemoryS3 s3 = new InMemoryS3();
    ImageObjects images =
        new ImageObjects(s3, new ImageStorageProperties("blockout-test-images", "eu-west-3"));
    byte[] original = {1};
    byte[] replacement = {2};
    String previousKey = s3.putImage(original, "image/png");
    Logger logger = (Logger) LoggerFactory.getLogger(ImageObjects.class);
    ListAppender<ILoggingEvent> events = new ListAppender<>();
    events.start();
    logger.addAppender(events);

    String replacementKey;
    String unused;
    try (ImageObjects.Change change = images.change()) {
      // When
      replacementKey = change.upload(Category.ANNOUNCEMENTS, replacement, "image/png");
      unused = change.upload(Category.ANNOUNCEMENTS, new byte[] {3}, "image/png");
      TransactionSynchronizationManager.initSynchronization();
      TransactionSynchronizationManager.setActualTransactionActive(true);
      try {
        change.replace(null, replacementKey);
        change.replace(previousKey, null);
        TransactionSynchronizationUtils.triggerAfterCompletion(
            TransactionSynchronization.STATUS_UNKNOWN);
      } finally {
        TransactionSynchronizationManager.clear();
      }
    } finally {
      logger.detachAppender(events);
      events.stop();
    }

    // Then
    assertThat(images.read(previousKey)).isEqualTo(original);
    assertThat(images.read(replacementKey)).isEqualTo(replacement);
    assertThatThrownBy(() -> images.read(unused)).hasRootCauseInstanceOf(NoSuchKeyException.class);
    assertThat(events.list)
        .singleElement()
        .satisfies(
            event ->
                assertThat(event.getKeyValuePairs())
                    .anySatisfy(
                        pair -> {
                          assertThat(pair.key).isEqualTo("reason");
                          assertThat(pair.value).isEqualTo("transaction_outcome_unknown");
                        }));
  }

  @Test
  @DisplayName("Continues batch cleanup after one unconfirmed deletion")
  void continuesCleanupAfterDeletionFailure() {
    // Given
    InMemoryS3 s3 = spy(new InMemoryS3());
    ImageObjects images =
        new ImageObjects(s3, new ImageStorageProperties("blockout-test-images", "eu-west-3"));
    doThrow(SdkClientException.create("Synthetic deletion failure"))
        .doCallRealMethod()
        .when(s3)
        .deleteObject(any(DeleteObjectRequest.class));

    // When
    String first;
    String second;
    try (ImageObjects.Change change = images.change()) {
      first = change.upload(Category.ANNOUNCEMENTS, new byte[] {1}, "image/png");
      second = change.upload(Category.ANNOUNCEMENTS, new byte[] {2}, "image/png");
    }

    // Then
    assertThat(images.read(first)).containsExactly(1);
    assertThatThrownBy(() -> images.read(second)).hasRootCauseInstanceOf(NoSuchKeyException.class);
  }
}
