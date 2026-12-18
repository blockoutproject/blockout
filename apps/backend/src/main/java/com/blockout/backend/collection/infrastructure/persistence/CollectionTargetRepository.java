package com.blockout.backend.collection.infrastructure.persistence;

import java.util.List;
import java.util.Optional;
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
  Slice<CollectionTargetEntity> findByCycleIdOrderByKindAscScopeIdAsc(UUID cycleId, Pageable page);

  /**
   * Finds unreleased roles under the primary's season lock. Later evidence proves prior release
   * even when a follow-up overwrote only one phase before it ended. An FFVB conditional table
   * shares the calendar's release, even if discovery has since changed the pool's URL.
   *
   * @param cycleId primary competition cycle
   * @param controlId its immutable control
   * @param cycleOrder its logical order
   * @return roles without any evidence that ends their work
   */
  @Query(
      """
      SELECT t.scopeId AS scopeId,
        CASE WHEN t.kind = STANDINGS_AFTER_FINAL_SCORE THEN 'STANDINGS'
             ELSE CAST(t.kind AS String) END AS kind,
        t.url AS url
      FROM CollectionTargetEntity t
      WHERE t.cycleId = :cycleId
        AND (t.kind IN (DISCOVERY, CALENDAR, STANDINGS)
          OR (t.provider = FFVB AND t.kind = STANDINGS_AFTER_FINAL_SCORE))
        AND NOT EXISTS (SELECT 1 FROM CollectionResultEntity r
          WHERE r.controlId = :controlId AND r.scopeId = t.scopeId
            AND (r.stage = t.kind
              OR (t.kind = STANDINGS_AFTER_FINAL_SCORE AND r.stage = CollectionStageEnum.CALENDAR))
            AND (r.cycleOrder > :cycleOrder
              OR (r.cycleOrder = :cycleOrder
                AND (r.phase = CollectionPhaseEnum.INTEGRATION
                  OR (r.phase = CollectionPhaseEnum.ACQUISITION
                    AND r.outcome = CollectionOutcomeEnum.FAILED)))))
      """)
  List<UnfinishedPublicationRole> unfinishedPublicationTargets(
      UUID cycleId, UUID controlId, long cycleOrder);

  /** Narrow projection for publication exclusion during a follow-up admission. */
  interface UnfinishedPublicationRole {
    UUID getScopeId();

    String getKind();

    String getUrl();
  }

  @Query(
      """
      SELECT DISTINCT t.poolId AS poolId, t.url AS url
      FROM CollectionTargetEntity t
      WHERE t.cycleId = :cycleId AND t.poolId IS NOT NULL
      """)
  List<LnvReservation> lnvReservations(UUID cycleId);

  /** Exact pool and supplier URL of a scheduled or conditional LNV role. */
  interface LnvReservation {
    UUID getPoolId();

    String getUrl();
  }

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
