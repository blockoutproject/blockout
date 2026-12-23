package com.blockout.backend.collection.infrastructure.persistence;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One pool's outstanding standings doubt and distinct recent calendar observations. */
@Entity
@Table(name = "collection_ffvb_check")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FfvbCheckEntity {
  @Id private UUID poolId;

  @Setter private Instant doubtSince;

  @ElementCollection
  @CollectionTable(
      name = "collection_ffvb_calendar_check",
      joinColumns = @JoinColumn(name = "pool_id"))
  @Column(name = "changed_at", nullable = false)
  private Set<Instant> finalChanges = new HashSet<>();

  public FfvbCheckEntity(UUID poolId, Instant observedAt) {
    this.poolId = poolId;
    doubtSince = observedAt;
    finalChanges.add(observedAt);
  }
}
