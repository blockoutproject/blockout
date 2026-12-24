package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.RecordCollectionResult.Publication;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** A catalogue candidate can hold either, both or neither of the two sporting proofs. */
@Entity
@Table(name = "collection_ffvb_publication")
@IdClass(FfvbPublicationEntity.Key.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class FfvbPublicationEntity {
  @Id private UUID sourceBindingId;
  @Id private UUID poolId;
  private String individualUrl;
  private String sharedUrl;

  private boolean calendarVerified;
  private boolean standingsVerified;

  FfvbPublicationEntity(UUID binding, Publication pair) {
    sourceBindingId = binding;
    poolId = pair.poolId();
    observe(pair);
  }

  UUID poolId() {
    return poolId;
  }

  private boolean matches(Publication pair) {
    return pair.individualUrl().toString().equals(individualUrl)
        && pair.sharedUrl().toString().equals(sharedUrl);
  }

  /** An unexamined pair retains proof only while both approved references stay identical. */
  void observe(Publication pair) {
    if (pair.compared() || !matches(pair)) {
      individualUrl = pair.individualUrl().toString();
      sharedUrl = pair.sharedUrl().toString();
      calendarVerified = pair.compared();
      standingsVerified = pair.compared();
    }
  }

  void updateRole(Publication pair, CollectionStageEnum stage) {
    if (!matches(pair)) {
      throw CollectionConflictException.invalidContext();
    }
    switch (stage) {
      case CALENDAR -> calendarVerified = pair.compared();
      case STANDINGS -> standingsVerified = pair.compared();
      default -> throw CollectionConflictException.invalidContext();
    }
  }

  public record Key(UUID sourceBindingId, UUID poolId) implements Serializable {}
}
