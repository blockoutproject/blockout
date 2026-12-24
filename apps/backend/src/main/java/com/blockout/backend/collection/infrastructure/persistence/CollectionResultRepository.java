package com.blockout.backend.collection.infrastructure.persistence;

import static com.blockout.backend.shared.persistence.PostgresSearchText.FOLD_PREFIX;
import static com.blockout.backend.shared.persistence.PostgresSearchText.FOLD_SUFFIX;
import static com.blockout.backend.shared.persistence.PostgresSearchText.QUERY_TERMS_CTE;

import com.blockout.backend.collection.application.model.CollectionAttempt;
import com.blockout.backend.collection.application.model.CollectionState.ResultSummary;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Current result reads for collector decisions and operator evidence. */
interface CollectionResultRepository
    extends JpaRepository<CollectionResultEntity, CollectionResultEntity.Key> {
  /**
   * Reads acquisition attempts with the integration outcome for that exact logical read, if any.
   *
   * @param controlId independent family
   * @param scopeIds bounded batch of candidate identities
   * @return current actual acquisition attempts, outcomes, logical tokens and usable observations
   */
  @Query(
      """
      SELECT NEW com.blockout.backend.collection.application.model.CollectionAttempt(
          r.scopeId, r.stage, r.lastAttemptAt, r.lastSuccessAt, r.outcome, i.outcome,
          r.cycleOrder, r.readOrdinal, r.lastSportingDetailAttemptAt,
          r.readReference, r.readStartedAt, r.lastVerifiedStart)
      FROM CollectionResultEntity r
      LEFT JOIN CollectionResultEntity i ON i.controlId = r.controlId AND i.scopeId = r.scopeId
          AND i.stage = r.stage AND i.cycleOrder = r.cycleOrder AND i.readOrdinal = r.readOrdinal
          AND i.phase = com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum.INTEGRATION
      WHERE r.controlId = :controlId AND r.scopeId IN :scopeIds
          AND r.phase = com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum.ACQUISITION
      """)
  List<CollectionAttempt> attempts(UUID controlId, List<UUID> scopeIds);

  @Query(
      """
      SELECT r FROM CollectionResultEntity r
      WHERE r.controlId IN (SELECT c.id FROM CollectionControlEntity c WHERE c.seasonId = :seasonId)
        AND r.scopeId IN :sourceIds
        AND r.stage = com.blockout.backend.generated.ingestion.model.CollectionStageEnum.DISCOVERY
      """)
  List<CollectionResultEntity> catalogResults(UUID seasonId, List<UUID> sourceIds);

  /**
   * Searches displayable labels and localized stage/phase, using PostgreSQL text normalization and
   * term matching. Joins resolve only stable, in-scope identities because superseded cycle
   * snapshots are discarded while their latest results are retained. Each competition family stores
   * the provider key of its seasonal catalogue. Seasonless evidence uses the independently
   * controlled club scope.
   *
   * @param controlId independent owner
   * @param query optional literal search text
   * @param outcome optional exact persisted outcome
   * @param sourceId optional authorized source binding
   * @param stage optional exact persisted stage
   * @param page bounded native page
   * @return latest evidence with stable ties and any known catalogue attribution
   */
  @Query(
      value =
          QUERY_TERMS_CTE
              + """
          , attributed AS (
            SELECT r.scope_id AS "scopeId", r.stage, r.phase, r.cycle_order AS "cycleOrder",
              r.read_ordinal AS "readOrdinal", r.last_attempt_at AS "observedAt",
              r.outcome, r.last_success_at AS "lastSuccessAt", r.reason_type AS "reasonType",
              r.reason, r.obtained_count AS "obtainedCount", r.rejected_count AS "rejectedCount",
              NULLIF(CASE
                WHEN r.stage = 'DETAILS' THEN CONCAT_WS(' - ', COALESCE(home.manual_name, home.source_name),
                  COALESCE(away.manual_name, away.source_name))
                WHEN r.stage = 'LOGO' THEN COALESCE(team.manual_name, team.source_name)
                WHEN r.stage IN ('CLUB_SHEET', 'GEOCODING') THEN COALESCE(club.manual_name, club.source_name)
                ELSE COALESCE(p.manual_name, p.source_name)
              END, '') AS "scopeLabel",
              s.id AS "sourceId", s.provider AS "sourceProvider",
              s.organizer_reference AS "organizerReference",
              s.display_name AS "sourceDisplayName",
              CASE WHEN s.provider = 'FFVB' THEN p.pack_id END AS "packId",
              CASE WHEN s.provider = 'FFVB' THEN p.id END AS "poolId",
              CASE WHEN s.provider = 'LNV' THEN p.reference END AS "phaseReference"
            FROM collection_result r JOIN collection_control c ON c.id = r.control_id
            LEFT JOIN sporting_match m ON r.stage = 'DETAILS' AND m.id = r.scope_id
            LEFT JOIN sporting_pool p ON
              p.id = CASE WHEN r.stage = 'DETAILS' THEN m.pool_id
                WHEN r.stage IN ('CALENDAR', 'STANDINGS') THEN r.scope_id END
              AND p.season_id = c.season_id AND p.provider = c.family
            LEFT JOIN sporting_team home ON p.id IS NOT NULL AND home.id = m.home_team_id
              AND home.season_id = c.season_id AND home.provider = c.family
            LEFT JOIN sporting_team away ON p.id IS NOT NULL AND away.id = m.away_team_id
              AND away.season_id = c.season_id AND away.provider = c.family
            LEFT JOIN sporting_team team ON r.stage = 'LOGO' AND team.id = r.scope_id
              AND team.season_id = c.season_id AND team.provider = c.family
            LEFT JOIN sporting_club club ON c.season_id IS NULL AND club.provider = 'FFVB'
              AND club.id = r.scope_id AND (
                (r.stage = 'CLUB_SHEET' AND c.family = 'CLUB_SHEETS') OR
                (r.stage = 'GEOCODING' AND c.family = 'GEOCODING'))
            LEFT JOIN collection_source_binding s ON s.season_id = c.season_id
              AND s.provider = c.family AND (
                (r.stage = 'DISCOVERY' AND s.id = r.scope_id) OR
                s.organizer_reference = COALESCE(p.organizer_reference,
                  CASE WHEN team.provider = 'LNV' THEN team.organizer_reference END))
            WHERE r.control_id = :controlId
              AND (CAST(:outcome AS TEXT) IS NULL OR r.outcome = :outcome)
              AND (CAST(:stage AS TEXT) IS NULL OR r.stage = :stage)
              AND (CAST(:sourceId AS UUID) IS NULL OR s.id = :sourceId)
          )
          SELECT *
          FROM attributed
          WHERE NOT EXISTS (
            SELECT 1 FROM terms
            WHERE POSITION(terms.value IN
          """
              + FOLD_PREFIX
              + """
              CONCAT_WS(' ', "scopeLabel", "sourceDisplayName", "sourceProvider", "organizerReference",
                CASE stage
                  WHEN 'DISCOVERY' THEN 'Découverte'
                  WHEN 'CALENDAR' THEN 'Calendrier'
                  WHEN 'DETAILS' THEN 'Détails'
                  WHEN 'STANDINGS' THEN 'Classement'
                  WHEN 'CLUB_SHEET' THEN 'Fiche club'
                  WHEN 'GEOCODING' THEN 'Géocodage'
                  WHEN 'LOGO' THEN 'Logo'
                END,
                CASE phase
                  WHEN 'ACQUISITION' THEN 'Acquisition'
                  WHEN 'INTEGRATION' THEN 'Intégration'
                END
              )
          """
              + FOLD_SUFFIX
              + """
            ) = 0
          )
          ORDER BY "observedAt" DESC NULLS LAST, "scopeId", stage, phase
          """,
      nativeQuery = true)
  Slice<CurrentResult> currentResults(
      UUID controlId, String query, String outcome, UUID sourceId, String stage, Pageable page);

  /** Counts every current outcome for an existing control, including an empty one. */
  @Query(
      """
      SELECT NEW com.blockout.backend.collection.application.model.CollectionState$ResultSummary(
        COUNT(*) FILTER (WHERE r.outcome = CollectionOutcomeEnum.SUCCESS),
        COUNT(*) FILTER (WHERE r.outcome = CollectionOutcomeEnum.PARTIAL),
        COUNT(*) FILTER (WHERE r.outcome = CollectionOutcomeEnum.FAILED),
        COUNT(*) FILTER (WHERE r.outcome = CollectionOutcomeEnum.UNCONFIRMED))
      FROM CollectionControlEntity c LEFT JOIN CollectionResultEntity r ON r.controlId = c.id
      WHERE c.id = :controlId GROUP BY c.id
      """)
  Optional<ResultSummary> summary(UUID controlId);

  /** Scalar result and scoped labels from the same bounded query. */
  interface CurrentResult {
    UUID getScopeId();

    String getStage();

    String getPhase();

    long getCycleOrder();

    long getReadOrdinal();

    Instant getObservedAt();

    String getOutcome();

    Instant getLastSuccessAt();

    String getReasonType();

    String getReason();

    Long getObtainedCount();

    Long getRejectedCount();

    String getScopeLabel();

    UUID getSourceId();

    String getSourceProvider();

    String getOrganizerReference();

    String getSourceDisplayName();

    UUID getPackId();

    UUID getPoolId();

    String getPhaseReference();
  }

  /** Retains the latest ordinal for a result behind the current evidence while its primary runs. */
  @Modifying
  @Query(
      value =
          """
          INSERT INTO collection_completion_evidence (cycle_id, scope_id, stage, phase, read_ordinal, outcome)
          SELECT c.id, :scopeId, :stage, :phase, :readOrdinal, :outcome
          FROM collection_control ctrl
          JOIN collection_cycle c ON c.id = ctrl.current_cycle_id
          WHERE ctrl.id = :controlId AND c.cycle_order = :cycleOrder AND c.completed_at IS NULL
          ON CONFLICT (cycle_id, scope_id, stage, phase) DO UPDATE
          SET read_ordinal = EXCLUDED.read_ordinal, outcome = EXCLUDED.outcome
          WHERE collection_completion_evidence.read_ordinal < EXCLUDED.read_ordinal
          """,
      nativeQuery = true)
  void retainCompletionEvidence(
      UUID controlId,
      long cycleOrder,
      UUID scopeId,
      String stage,
      String phase,
      long readOrdinal,
      String outcome);

  /**
   * Qualifies success from the primary's own current and retained evidence. Each selected role
   * requires both phases for its granted read. An unused conditional role needs neither.
   */
  @Query(
      value =
          """
          WITH evidence AS (
            SELECT scope_id, stage, phase, outcome, read_ordinal
            FROM collection_result
            WHERE control_id = :controlId AND cycle_order = :cycleOrder
            UNION ALL
            SELECT scope_id, stage, phase, outcome, read_ordinal
            FROM collection_completion_evidence
            WHERE cycle_id = :cycleId
          )
          SELECT EXISTS (
            SELECT 1 FROM collection_control
            WHERE id = :controlId AND current_cycle_id = :cycleId
              AND EXISTS (SELECT 1 FROM collection_target WHERE cycle_id = :cycleId)
              AND NOT EXISTS (SELECT 1 FROM evidence WHERE outcome <> 'SUCCESS')
              AND NOT EXISTS (
                SELECT t.scope_id FROM collection_target t
                LEFT JOIN evidence r ON r.scope_id = t.scope_id AND (r.stage = t.kind
                  OR (t.kind = 'STANDINGS_AFTER_FINAL_SCORE' AND r.stage = 'STANDINGS'))
                WHERE t.cycle_id = :cycleId
                GROUP BY t.cycle_id, t.scope_id, t.kind
                HAVING COUNT(r.phase) = 1
                  OR (COUNT(r.phase) = 0 AND NOT t.optional
                    AND (t.kind <> 'STANDINGS_AFTER_FINAL_SCORE' OR t.read_ordinal IS NOT NULL))
                  OR (t.read_ordinal IS NOT NULL
                    AND (MIN(r.read_ordinal) <> t.read_ordinal OR MAX(r.read_ordinal) <> t.read_ordinal)))
          )
          """,
      nativeQuery = true)
  boolean successful(UUID controlId, UUID cycleId, long cycleOrder);
}
