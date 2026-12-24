package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.collection.application.model.CollectionState.FfvbPublication;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Current proof for a pool under a single qualified catalogue binding. */
@Entity
@Table(name = "collection_ffvb_publication")
@IdClass(FfvbPublicationEntity.Key.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class FfvbPublicationEntity {
  @Id private UUID sourceBindingId;
  @Id private UUID poolId;
  private String individualUrl;
  private String sharedUrl;
  private boolean calendar;
  private boolean standings;

  FfvbPublicationEntity(FfvbPublication proof) {
    sourceBindingId = proof.sourceBindingId();
    poolId = proof.poolId();
    individualUrl = proof.individualUrl();
    sharedUrl = proof.sharedUrl();
    calendar = proof.calendar();
    standings = proof.standings();
  }

  public record Key(UUID sourceBindingId, UUID poolId) implements Serializable {}
}
