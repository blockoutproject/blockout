package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.collection.application.model.CollectionState.PoolReservation;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Stable database pagination of immutable acquisition snapshots. */
interface CollectionTargetRepository
    extends JpaRepository<CollectionTargetEntity, CollectionTargetEntity.Key> {
  /**
   * Pages stable snapshot membership without a total count.
   *
   * @param cycleId retained current cycle
   * @param page bounded requested page
   * @return stable kind/scope order without a count query
   */
  Slice<CollectionTargetEntity> findByCycleIdAndAdditionalFalseOrderByKindAscScopeIdAsc(
      UUID cycleId, Pageable page);

  /** Interrupted cycles can retain a target snapshot without reserving any future work. */
  @Query(
      """
      SELECT t FROM CollectionTargetEntity t
      JOIN CollectionCycleEntity c ON c.id = t.cycleId
      JOIN CollectorRuntimeEntity r ON r.incarnationId = c.incarnationId
      WHERE t.cycleId = :cycleId AND t.scopeId IN :scopes
        AND c.completedAt IS NULL AND c.interruptionReason IS NULL
      """)
  List<CollectionTargetEntity> exchangeRoles(UUID cycleId, Set<UUID> scopes);

  @Query(
      """
      SELECT COALESCE(MAX(t.readOrdinal), 0L) + 1L
      FROM CollectionTargetEntity t WHERE t.cycleId = :cycleId
      """)
  long nextReadOrdinal(UUID cycleId);

  boolean existsByCycleIdAndReferenceAndReservationIdIsNotNull(UUID cycleId, String reference);

  List<CollectionTargetEntity> findByReservationId(UUID reservationId);

  /** A later cycle also proves the primary released the binding, even after a phase overwrite. */
  @Query(
      """
      SELECT t.scopeId FROM CollectionTargetEntity t
      WHERE t.cycleId = :cycleId AND t.kind = DISCOVERY
        AND NOT EXISTS (SELECT 1 FROM CollectionResultEntity r
          WHERE r.controlId = :controlId AND r.scopeId = t.scopeId
            AND r.stage = CollectionStageEnum.DISCOVERY
            AND (r.cycleOrder > :cycleOrder
              OR (r.cycleOrder = :cycleOrder
                AND (r.phase = CollectionPhaseEnum.INTEGRATION
                  OR (r.phase = CollectionPhaseEnum.ACQUISITION
                    AND r.outcome = CollectionOutcomeEnum.FAILED)))))
      """)
  Set<UUID> unfinishedDiscoveryBindings(UUID cycleId, UUID controlId, long cycleOrder);

  @Query(
      """
      SELECT DISTINCT NEW com.blockout.backend.collection.application.model.CollectionState$PoolReservation(t.poolId, t.url)
      FROM CollectionTargetEntity t
      WHERE t.cycleId = :cycleId AND t.poolId IS NOT NULL
      """)
  List<PoolReservation> poolReservations(UUID cycleId);

  /** Scheduled and conditional standings grant the same exact pool role. */
  Optional<CollectionTargetEntity> findByCycleIdAndScopeIdAndKindIn(
      UUID cycleId, UUID scopeId, List<CollectionTargetEntity.Kind> kinds);

  /**
   * Resolves one admitted parent across all candidate identities without per-pool queries.
   *
   * @param cycleId current admitted context
   * @param scopeIds nonempty retained parent identities
   * @param kind expected acquisition role
   * @return first exact snapshot membership in scope UUID order, or empty when none is admitted
   */
  Optional<CollectionTargetEntity> findFirstByCycleIdAndScopeIdInAndKindOrderByScopeIdAsc(
      UUID cycleId, List<UUID> scopeIds, CollectionTargetEntity.Kind kind);
}
