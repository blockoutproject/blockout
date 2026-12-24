package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** One outstanding retry per scope and role, independent of the current cycle. */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@IdClass(FfvbRetryEntity.Key.class)
@Table(name = "collection_ffvb_retry")
public class FfvbRetryEntity {
  @Id private UUID scopeId;

  @Id
  @Enumerated(EnumType.STRING)
  private CollectionTargetKindEnum kind;

  private int failures;
  private Instant retryAt;

  public record Key(UUID scopeId, CollectionTargetKindEnum kind) implements Serializable {}

  public FfvbRetryEntity(UUID scopeId, CollectionTargetKindEnum kind) {
    this.scopeId = scopeId;
    this.kind = kind;
  }

  public void defer(int failures, Instant retryAt) {
    this.failures = failures;
    this.retryAt = retryAt;
  }
}
