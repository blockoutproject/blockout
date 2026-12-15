package com.blockout.backend.shared.image;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/** S3 operations for already validated application images and their SQL publication lifecycle. */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class ImageObjects {
  /** Fixed namespaces for new owned objects. Stored keys identify existing objects directly. */
  public enum Category {
    PROFILES("profiles"),
    CLUBS("clubs"),
    TEAMS("teams"),
    DIVISIONS("divisions"),
    ANNOUNCEMENTS("announcements");

    private final String segment;

    Category(String segment) {
      this.segment = segment;
    }
  }

  private final S3Client s3;
  private final ImageStorageProperties properties;

  /** Returns the configured bucket for private cleanup diagnostics. */
  public String bucket() {
    return properties.bucket();
  }

  /** Reads the exact object referenced by an authorized feature operation. */
  public byte[] read(String key) {
    return read(bucket(), key);
  }

  /** Reads a verified legacy association from its original bucket and key. */
  public byte[] read(String bucket, String key) {
    try {
      return s3.getObjectAsBytes(request -> request.bucket(bucket).key(key)).asByteArray();
    } catch (SdkException failure) {
      throw new DataAccessResourceFailureException("Application image read unavailable", failure);
    }
  }

  /**
   * Uploads a replacement before the caller publishes it in the current SQL transaction.
   *
   * @param category namespace for a new owned object
   * @param previousOwnedKey exact key eligible for deletion, or null for an absent or read-only
   *     association
   * @param bytes accepted replacement, or null for explicit removal
   * @param mediaType detected type of a replacement, or null for removal
   * @return fresh owned key, or null when clearing the reference
   */
  public String replace(
      Category category, String previousOwnedKey, byte[] bytes, String mediaType) {
    String replacementKey =
        bytes == null ? null : "images/" + category.segment + "/" + UUID.randomUUID();
    if (previousOwnedKey != null || replacementKey != null) {
      // A lost response can leave an object even if putObject never returns successfully.
      cleanOnCompletion(previousOwnedKey, replacementKey);
    }
    if (replacementKey == null) {
      return null;
    }
    try {
      s3.putObject(
          request -> request.bucket(bucket()).key(replacementKey).contentType(mediaType),
          RequestBody.fromBytes(bytes));
      return replacementKey;
    } catch (SdkException failure) {
      throw new DataAccessResourceFailureException("Application image upload unavailable", failure);
    }
  }

  /** Deletes an owned object for an already committed operation with its own failure handling. */
  public void delete(String key) {
    s3.deleteObject(request -> request.bucket(bucket()).key(key));
  }

  private void cleanOnCompletion(String previousOwnedKey, String replacementKey) {
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCompletion(int status) {
            if (status == STATUS_UNKNOWN) {
              reportCleanup("transaction_outcome_unknown");
              return;
            }
            String obsoleteKey = status == STATUS_COMMITTED ? previousOwnedKey : replacementKey;
            if (obsoleteKey != null) {
              try {
                delete(obsoleteKey);
              } catch (SdkException failure) {
                reportCleanup("object_deletion_unconfirmed");
              }
            }
          }
        });
  }

  /**
   * Open one change around the uploads and their accepting transaction. Close it once the
   * transaction has returned or thrown, so even cleanup runs after Spring releases SQL resources.
   */
  public Change change() {
    requireOutsideTransaction();
    return new Change();
  }

  private static void requireOutsideTransaction() {
    Assert.state(
        !TransactionSynchronizationManager.isActualTransactionActive(),
        "Application image storage requires a non-transactional caller");
  }

  /** Owns fresh keys until the feature publishes them or abandons the operation. */
  public final class Change implements AutoCloseable {
    private final Set<String> obsolete = new LinkedHashSet<>();
    private boolean uncertain;

    private Change() {}

    /** Track the key before PUT because a lost response can leave the object in storage. */
    public String upload(Category category, byte[] bytes, String mediaType) {
      requireOutsideTransaction();
      String key = "images/" + category.segment + "/" + UUID.randomUUID();
      obsolete.add(key);
      try {
        s3.putObject(
            request -> request.bucket(bucket()).key(key).contentType(mediaType),
            RequestBody.fromBytes(bytes));
        return key;
      } catch (SdkException failure) {
        throw new DataAccessResourceFailureException(
            "Application image upload unavailable", failure);
      }
    }

    /**
     * Records a reference change in the accepting transaction. Only its completion can make either
     * candidate disposable. Unused uploads remain disposable even if the command commits a no-op.
     *
     * @param previousOwnedKey current locked key, or null for absent or read-only artwork
     * @param uploadedKey fresh key returned by this change, or null for removal
     * @return the key to associate with the owner
     */
    public String replace(String previousOwnedKey, String uploadedKey) {
      if (previousOwnedKey == null && uploadedKey == null) {
        return null;
      }
      Assert.state(
          TransactionSynchronizationManager.isActualTransactionActive(),
          "Image publication requires a transaction");
      Assert.state(
          uploadedKey == null || obsolete.contains(uploadedKey),
          "Only an upload from this change can be published");
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            private boolean committing;

            @Override
            public void beforeCommit(boolean readOnly) {
              // A lost JDBC acknowledgement can be followed by a local JPA rollback even
              // though PostgreSQL committed. Only an earlier rollback proves non-publication.
              committing = true;
            }

            @Override
            public void afterCompletion(int status) {
              if (status == STATUS_UNKNOWN || (status == STATUS_ROLLED_BACK && committing)) {
                uncertain = true;
              } else {
                String key = status == STATUS_COMMITTED ? previousOwnedKey : uploadedKey;
                if (key != null) {
                  obsolete.add(key);
                }
              }
            }
          });
      obsolete.remove(uploadedKey);
      return uploadedKey;
    }

    @Override
    public void close() {
      if (uncertain) {
        reportCleanup("transaction_outcome_unknown");
      }
      for (String key : obsolete) {
        try {
          delete(key);
        } catch (RuntimeException failure) {
          // A failed cleanup must neither mask the command outcome nor skip the rest of the batch.
          reportCleanup("object_deletion_unconfirmed");
        }
      }
    }
  }

  private static void reportCleanup(String reason) {
    log.atWarn()
        .addKeyValue("operation", "application_image_cleanup")
        .addKeyValue("outcome", "manual_resolution_required")
        .addKeyValue("reason", reason)
        .log("Application image cleanup requires verification");
  }
}
