package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.generated.ingestion.model.FfvbHoldEnum;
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
@Table(name = "collection_ffvb_access")
class FfvbAccessEntity {
  @Id private int id;
  @Setter private UUID reservationId;
  @Setter private UUID incarnationId;
  @Setter private UUID validationCycleId;
  @Setter private Instant nextStart;
  @Setter private int startsUntilBackground;
  @Setter private int consecutiveFailures;

  @Setter
  @Enumerated(EnumType.STRING)
  private FfvbHoldEnum hold;

  @Setter private Instant retryAfter;
  @Setter private boolean probe;
}
