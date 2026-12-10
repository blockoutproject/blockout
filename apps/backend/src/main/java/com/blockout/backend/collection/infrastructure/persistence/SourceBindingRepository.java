package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.collection.application.model.CollectionState;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Current supported bindings; their immutable season identity is owned by F02. */
interface SourceBindingRepository extends JpaRepository<SourceBindingEntity, UUID> {
  /**
   * Selects one root through its native unique key.
   *
   * @param seasonId canonical season
   * @param provider designated authority
   * @param organizerReference exact organizer or championship reference
   * @return only the matching source, if already prepared
   */
  Optional<SourceBindingEntity> findBySeasonIdAndProviderAndOrganizerReference(
      UUID seasonId, CollectionProviderEnum provider, String organizerReference);

  /** Reads only the identity before the caller chooses a season lock. */
  @Query(
      """
      SELECT s.id FROM SourceBindingEntity s
      WHERE s.seasonId = :seasonId AND s.provider = :provider
        AND s.organizerReference = :organizerReference AND s.acceptedUrl = :acceptedUrl
        AND s.locked = TRUE AND s.launched = TRUE AND s.displayName IS NOT NULL
        AND (s.scope IS NOT NULL OR s.provider = com.blockout.backend.generated.ingestion.model.CollectionProviderEnum.LNV)
      """)
  Optional<UUID> settledSourceId(
      UUID seasonId,
      CollectionProviderEnum provider,
      String organizerReference,
      String acceptedUrl);

  @Query(
      """
      SELECT s FROM SourceBindingEntity s
      WHERE s.seasonId = :seasonId AND s.provider = :provider
        AND s.launched = TRUE
        AND s.validationState = com.blockout.backend.generated.ingestion.model.SourceValidationStateEnum.QUALIFIED
        AND s.acceptedUrl IS NOT NULL
      ORDER BY s.organizerReference, s.id
      """)
  List<SourceBindingEntity> ordinarySources(
      UUID seasonId, CollectionProviderEnum provider, Limit limit);

  /**
   * Resolves the canonical season without loading mutable state.
   *
   * @param id immutable owner identity
   * @return scalar season reference without loading a managed aggregate
   */
  @Query(
      "SELECT NEW com.blockout.backend.collection.application.model.CollectionState$SeasonScope(c.seasonId) FROM SourceBindingEntity c WHERE c.id = :id")
  Optional<CollectionState.SeasonScope> seasonScope(UUID id);

  /**
   * Locks current candidate configuration.
   *
   * @param id source in the already locked canonical season
   * @return source held through admission
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT s FROM SourceBindingEntity s WHERE s.id = :id")
  Optional<SourceBindingEntity> findByIdForUpdate(UUID id);

  /**
   * Lists the supported roots of one season.
   *
   * @param seasonId canonical season
   * @return its ordered preparation configuration
   */
  List<SourceBindingEntity> findBySeasonIdOrderByProviderAscOrganizerReferenceAscIdAsc(
      UUID seasonId);

  /**
   * Reads pending validations that have no admitted context.
   *
   * @return only never-admitted pending requests, not obsolete interrupted validations
   */
  @Query(
      "SELECT s FROM SourceBindingEntity s WHERE s.validationState = com.blockout.backend.generated.ingestion.model.SourceValidationStateEnum.PENDING AND s.currentCycleId IS NULL ORDER BY s.id")
  List<SourceBindingEntity> pendingValidations();
}
