package com.blockout.backend.collection.infrastructure.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** The collection control lock serializes changes with admission for these pools. */
public interface FfvbCheckRepository extends JpaRepository<FfvbCheckEntity, UUID> {
  @EntityGraph(attributePaths = "finalChanges")
  List<FfvbCheckEntity> findByPoolIdIn(List<UUID> poolIds);

  /**
   * Use the current control's exact evidence key, even if its previous cycle has been discarded.
   */
  @Query(
      """
      SELECT CASE WHEN COUNT(r) > 0 THEN TRUE ELSE FALSE END
      FROM CollectionResultEntity r
      JOIN CollectionCycleEntity c ON c.controlId = r.controlId
      WHERE c.id = :cycleId AND r.scopeId = :poolId
        AND r.stage = com.blockout.backend.generated.ingestion.model.CollectionStageEnum.STANDINGS
        AND r.phase = com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum.ACQUISITION
        AND r.lastAttemptAt >= :deadline
      """)
  boolean standingsAttemptedSince(UUID cycleId, UUID poolId, Instant deadline);
}
