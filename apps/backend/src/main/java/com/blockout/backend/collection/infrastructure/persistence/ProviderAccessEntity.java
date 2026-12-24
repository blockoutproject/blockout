package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.collection.application.port.ProviderAccessStore.Hold;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "collection_provider_access")
class ProviderAccessEntity {
  @Id
  @Enumerated(EnumType.STRING)
  private CollectionProviderEnum provider;

  @Setter private UUID reservationId;
  @Setter private UUID incarnationId;
  @Setter private Instant reservedAt;
  @Setter private UUID validationCycleId;
  @Setter private Instant nextStart;

  @Setter
  @Column(nullable = false)
  private long starts;

  @Setter
  @Column(nullable = false)
  private int consecutiveFailures;

  @Setter
  @Enumerated(EnumType.STRING)
  private Hold hold;

  @Setter private Instant retryAfter;

  @Setter
  @Column(nullable = false)
  private boolean probe;
}
