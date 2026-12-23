package com.blockout.backend.sporting.infrastructure;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Native Spring Data access to the sporting match owner. */
interface MatchRepository extends JpaRepository<MatchEntity, UUID> {
  /**
   * Loads retained encounters for a qualified completed calendar.
   *
   * @param poolId still-current calendar scope
   * @return retained encounters without result-dependent filtering
   */
  List<MatchEntity> findByPoolId(UUID poolId);

  /**
   * Selects current qualified details across the visited batch of eligible pools.
   *
   * @param poolIds bounded set of eligible LNV pools
   * @param afterPoolId pool identity of the last visited match, or null to start
   * @param afterMatchId last visited match identity within that pool, or null to start
   * @param pointsOnly limits the page to active missing-points opportunities
   * @param missingPointsAfter exclusive lower bound for a points-only read, or null
   * @param missingPointsThrough inclusive upper bound for a points-only read, or null
   * @param page first page limiting the next batch
   * @return current qualified detail references in pool and match identity order
   */
  @Query(
      """
      SELECT m FROM MatchEntity m JOIN FETCH m.pool p JOIN FETCH p.pack
      WHERE fk(m.pool) IN :poolIds AND m.detailUrl IS NOT NULL
        AND (:pointsOnly = FALSE OR (m.present = TRUE
          AND m.missingSetPointsSince > :missingPointsAfter
          AND m.missingSetPointsSince <= :missingPointsThrough))
        AND (:afterPoolId IS NULL OR (
          fk(m.pool) >= :afterPoolId
          AND (fk(m.pool) > :afterPoolId OR m.id > :afterMatchId)))
      ORDER BY fk(m.pool), m.id
      """)
  List<MatchEntity> acquisitionDetails(
      Set<UUID> poolIds,
      UUID afterPoolId,
      UUID afterMatchId,
      boolean pointsOnly,
      Instant missingPointsAfter,
      Instant missingPointsThrough,
      Pageable page);

  /**
   * Keeps each distinct eligible start and at most one null row per populated pool. An untimed,
   * out-of-window or final match still distinguishes its calendar from an empty one.
   */
  @Query(
      """
      SELECT DISTINCT m.pool.id AS poolId,
        CASE WHEN m.reliableStart BETWEEN :fastFrom AND :fastThrough
          AND (m.resultState IS NULL OR m.resultState <> ResultStateEnum.FINAL)
          THEN m.reliableStart END AS kickoff
      FROM MatchEntity m
      WHERE m.pool.id IN :poolIds AND m.present = TRUE
      """)
  List<PoolMatchStart> findFfvbPoolStarts(
      List<UUID> poolIds, Instant fastFrom, Instant fastThrough);

  /**
   * Projects at most one fast start per selected LNV group. A phase shares its calendar and
   * standings across current groups even when their identities fall on different pages. The LNV
   * pack identifies the championship in its season.
   */
  @Query(
      """
      SELECT target.id AS poolId, MAX(m.reliableStart) AS kickoff
      FROM MatchEntity m JOIN m.pool p JOIN p.pack pack
      JOIN PoolEntity target ON target.pack = pack AND target.reference = p.reference
      JOIN DivisionEntity d ON d.id = COALESCE(p.setting.settingDivisionId, pack.setting.settingDivisionId)
      WHERE target.id IN :poolIds AND p.catalogEligible = TRUE AND d.active = TRUE
        AND (p.calendarUrl IS NOT NULL OR p.standingsUrl IS NOT NULL) AND m.present = TRUE
        AND m.reliableStart BETWEEN :fastFrom AND :fastThrough
      GROUP BY target.id
      """)
  List<PoolMatchStart> findLnvPhaseStarts(
      List<UUID> poolIds, Instant fastFrom, Instant fastThrough);

  /** A played score with accepted set points establishes this publication's coverage. */
  String WITH_SET_POINTS =
      """
      SELECT scored.id FROM MatchEntity scored
      WHERE scored.setsAvailable = TRUE AND (scored.homeSets > 0 OR scored.awaySets > 0)
      """;

  /** Returns recent missing-points evidence for an individual or verified shared FFVB export. */
  @Query(
      """
      SELECT m.pool.id AS poolId, MAX(m.missingSetPointsSince) AS observedAt
      FROM MatchEntity m
      WHERE m.pool.id IN :poolIds AND m.present = TRUE
        AND m.missingSetPointsSince > :after AND m.missingSetPointsSince <= :through
        AND (m.pool.id IN :sharedWithPoints OR EXISTS (
      """
          + WITH_SET_POINTS
          + """
            AND scored.pool.season.id = m.pool.season.id
            AND scored.pool.provider = m.pool.provider
            AND scored.pool.organizerReference = m.pool.organizerReference
            AND scored.pool.calendarUrl = m.pool.calendarUrl))
      GROUP BY m.pool.id
      """)
  List<PoolMissingSetPoints> findMissingSetPoints(
      List<UUID> poolIds, Instant after, Instant through, List<UUID> sharedWithPoints);

  interface PoolMissingSetPoints {
    UUID getPoolId();

    Instant getObservedAt();
  }

  /**
   * Finds the match by contextual native reference.
   *
   * @param poolId contextual pool
   * @param reference native match code
   * @return established encounter
   */
  Optional<MatchEntity> findByPoolIdAndReference(UUID poolId, String reference);

  /**
   * Projects the immutable parent without attaching the match to the persistence context.
   *
   * @param id existing match identity
   * @return owning pool identity, or empty when the match is absent
   */
  @Query("SELECT m.pool.id FROM MatchEntity m WHERE m.id = :id")
  Optional<UUID> findPoolId(UUID id);

  /**
   * Serializes schedule and future same-match transitions after the season/cycle locks.
   *
   * @param id established match
   * @return locked current match
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT m FROM MatchEntity m WHERE m.id = :id")
  Optional<MatchEntity> findByIdForUpdate(UUID id);

  /** Locks only the season before resolving the pool's current classification. */
  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query(
      "SELECT s.id FROM SeasonEntity s WHERE s.id = (SELECT m.pool.season.id FROM MatchEntity m WHERE m.id = :id)")
  Optional<UUID> findSeasonForShare(UUID id);

  /** Holds division activity stable without loading presentation data. */
  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query(
      "SELECT d.id FROM DivisionEntity d WHERE d.id = (SELECT m.pool.division.id FROM MatchEntity m WHERE m.id = :id)")
  Optional<UUID> findDivisionForShare(UUID id);

  /** Holds calendar and catalogue visibility before the match lock. */
  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query(
      "SELECT p.id FROM PoolEntity p WHERE p.id = (SELECT m.pool.id FROM MatchEntity m WHERE m.id = :id)")
  Optional<UUID> findPoolForShare(UUID id);

  /** Holds the retained match against withdrawal and corrections. */
  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query("SELECT m.id FROM MatchEntity m WHERE m.id = :id")
  Optional<UUID> findIdForShare(UUID id);

  /**
   * Projects current visibility without loading result, document or image state.
   *
   * @param ids exact match identities
   * @return scalar current restrictions, omitting unknown matches
   */
  @Query(
      """
      SELECT NEW com.blockout.backend.sporting.infrastructure.MatchVisibilityRow(
        m.id, p.id, p.catalogEligible, p.calendarEmpty, d.id, d.active,
        m.present, m.localDate, m.homeTeam.id, m.awayTeam.id)
      FROM MatchEntity m JOIN m.pool p LEFT JOIN p.division d WHERE m.id IN :ids
      """)
  List<MatchVisibilityRow> findVisibilities(Set<UUID> ids);

  /**
   * Hydrates admitted match facts with their pool season and classification. Participant identities
   * remain lazy references; public names and artwork presence use the scalar presentation reads.
   *
   * @param ids already selected match identities
   * @return managed matches without multiplying roots through collection fetches
   */
  @Query(
      """
      SELECT m FROM MatchEntity m
      JOIN FETCH m.pool p JOIN FETCH p.season LEFT JOIN FETCH p.division
      WHERE m.id IN :ids
      """)
  List<MatchEntity> findPresentationByIdIn(Set<UUID> ids);
}
