package com.blockout.backend.sporting.application.service;

import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.sporting.application.model.AcquisitionReference;
import com.blockout.backend.sporting.application.model.AcquisitionWindow;
import com.blockout.backend.sporting.application.model.CatalogObservation;
import com.blockout.backend.sporting.application.model.ClubAcquisitionReference;
import com.blockout.backend.sporting.application.model.ClubLocalityView;
import com.blockout.backend.sporting.application.model.SportingViews.MatchView;
import com.blockout.backend.sporting.application.model.SportingViews.PoolView;
import com.blockout.backend.sporting.application.model.SportingViews.SourceCatalogueEntries;
import com.blockout.backend.sporting.application.model.SportingViews.TeamView;
import com.blockout.backend.sporting.application.port.SportingStore;
import com.blockout.backend.sporting.application.port.SportingStore.FfvbPool;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Current retained sporting inputs for collection, including hidden identities and permitted
 * localities.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class ReadSportingAcquisition {
  private final SportingStore store;

  /**
   * Resolves an encounter's retained pool for acquisition scope checks.
   *
   * @param id stable encounter
   * @return owning pool identity, or empty when the encounter is unknown
   */
  public Optional<UUID> matchPoolId(UUID id) {
    return store.matchPoolId(id);
  }

  /**
   * Reads a retained encounter for internal acquisition, including hidden or dateless identities.
   *
   * @param id stable encounter
   * @return its current participant identities
   */
  public Optional<MatchView> match(UUID id) {
    return store.match(id);
  }

  /**
   * Reads a retained seasonal team for internal acquisition, including hidden identities.
   *
   * @param id seasonal team
   * @return current identity/classification
   */
  public Optional<TeamView> team(UUID id) {
    return store.team(id);
  }

  /**
   * Reads a retained contextual pool for internal acquisition, including hidden identities.
   *
   * @param id contextual pool
   * @return current accepted identity/classification
   */
  public Optional<PoolView> pool(UUID id) {
    return store.pool(id);
  }

  /** Reads current accepted catalogue evidence without contacting the provider. */
  public Map<UUID, CatalogObservation.Evidence> catalogEvidence(List<UUID> sourceIds) {
    return store.catalogEvidence(sourceIds);
  }

  /**
   * Resolves currently permitted organization localities in one batch.
   *
   * @param clubIds current organizations from a bounded target page
   * @return permitted context by identity, omitting removed organizations
   */
  public Map<UUID, ClubLocalityView> clubLocalities(List<UUID> clubIds) {
    return store.clubLocalities(clubIds);
  }

  /**
   * Reads seasonless acquisition identities without personal locality.
   *
   * @param geocoding selects unresolved club-location candidates rather than club sheets
   * @param afterId exclusive last visited club identity, or null for the first batch
   * @return nonpersonal identities and normal-result metadata; permitted locality is read at target
   *     service
   */
  public List<ClubAcquisitionReference> acquisitionClubs(boolean geocoding, UUID afterId) {
    return store.acquisitionClubs(geocoding, afterId);
  }

  /**
   * Reads qualified detail references in bounded owner pages.
   *
   * @param poolIds bounded set of eligible admitted pools
   * @param window provider-specific time bounds at admission
   * @param afterPoolId pool identity of the last visited match, or null to start
   * @param afterMatchId last visited match identity within that pool, or null to start
   * @param missingPointsAfter exclusive lower bound for a points-only pass, or null
   * @param missingPointsThrough inclusive upper bound for a points-only pass, or null
   * @return qualified LNV detail references
   */
  public List<AcquisitionReference> acquisitionDetails(
      Set<UUID> poolIds,
      AcquisitionWindow window,
      UUID afterPoolId,
      UUID afterMatchId,
      Instant missingPointsAfter,
      Instant missingPointsThrough) {
    return store.acquisitionDetails(
        poolIds, window, afterPoolId, afterMatchId, missingPointsAfter, missingPointsThrough);
  }

  /**
   * Reads FFVB publication evidence without requiring a current classification.
   *
   * @param seasonId canonical seasonal scope
   * @param organizerReferences selected source bindings
   * @param poolIds identities named in the submitted or retained proofs
   * @param sharedUrls common links to include direct groups at admission, empty for submissions
   * @return current catalogue entries matching a selected pool or URL within the given scope
   */
  public Map<UUID, FfvbPool> ffvbPools(
      UUID seasonId, Set<String> organizerReferences, Set<UUID> poolIds, Set<String> sharedUrls) {
    return store.ffvbPools(seasonId, organizerReferences, poolIds, sharedUrls);
  }

  /** Recheck a bounded set of proposed pool references without evaluating sporting windows. */
  public List<AcquisitionReference> selectedPools(
      UUID seasonId,
      CollectionProviderEnum provider,
      Set<String> organizerReferences,
      Set<UUID> poolIds) {
    return store.selectedPools(seasonId, provider, organizerReferences, poolIds);
  }

  /**
   * Reads a bounded pool page with optional missing-points evidence for FFVB calendars.
   *
   * @param seasonId canonical season held by the admission transaction
   * @param provider designated provider
   * @param organizerReferences selected source bindings
   * @param initialImport permits qualified historical references absent from the current catalog
   * @param window provider-specific time bounds at admission
   * @param afterId exclusive last visited pool identity, or null for the first batch
   * @param missingSetPointsAfter exclusive lower bound, or null to omit this evidence
   * @param missingSetPointsThrough inclusive upper bound, or null to omit this evidence
   * @param sharedWithPoints FFVB pools with verified set points on the same shared publication
   * @return bounded pool references with observations in the requested interval
   */
  public List<AcquisitionReference> acquisitionPools(
      UUID seasonId,
      CollectionProviderEnum provider,
      Set<String> organizerReferences,
      boolean initialImport,
      AcquisitionWindow window,
      UUID afterId,
      Instant missingSetPointsAfter,
      Instant missingSetPointsThrough,
      Set<UUID> sharedWithPoints) {
    return store.acquisitionPools(
        seasonId,
        provider,
        organizerReferences,
        initialImport,
        window,
        afterId,
        missingSetPointsAfter,
        missingSetPointsThrough,
        sharedWithPoints);
  }

  /**
   * Resolves a known team's retained pool memberships for acquisition scope checks.
   *
   * @param teamId stable sporting team
   * @return owning pool identities without exporting persistence entities
   */
  public List<UUID> teamPools(UUID teamId) {
    return store.teamPoolIds(teamId);
  }

  /**
   * Reads the published source structure independently of acquisition classification.
   *
   * @param source source binding selected by the caller
   * @return retained accepted entries, including unmapped pools
   */
  public SourceCatalogueEntries sourceCatalogueEntries(Source source) {
    return store.sourceCatalogueEntries(source);
  }
}
