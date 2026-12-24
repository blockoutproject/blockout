package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import jakarta.persistence.Column;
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
import lombok.NoArgsConstructor;

/** Unresolved transport failures for one opaque scope under its provider's access lock. */
@Entity
@Table(name = "collection_provider_scope_failure")
@IdClass(ProviderScopeFailureEntity.Key.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class ProviderScopeFailureEntity {
  @Id
  @Enumerated(EnumType.STRING)
  private CollectionProviderEnum provider;

  @Id private UUID scopeKey;

  @Column(nullable = false)
  private int failures;

  @Column(nullable = false)
  private Instant failedAt;

  ProviderScopeFailureEntity(Key key, Instant now) {
    provider = key.provider();
    scopeKey = key.scopeKey();
    recordFailure(now);
  }

  void recordFailure(Instant now) {
    failures++;
    failedAt = now;
  }

  public record Key(CollectionProviderEnum provider, UUID scopeKey) implements Serializable {}
}
