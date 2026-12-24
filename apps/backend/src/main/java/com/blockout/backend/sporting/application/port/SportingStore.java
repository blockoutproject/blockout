package com.blockout.backend.sporting.application.port;

import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.mobile.model.MappingFilterDimensionEnum;
import com.blockout.backend.generated.mobile.model.TeamLogoSelectionEnum;
import com.blockout.backend.shared.pagination.OffsetPage;
import com.blockout.backend.sporting.application.SportingProjectionChanges.Kind;
import com.blockout.backend.sporting.application.exception.SportingConflictException;
import com.blockout.backend.sporting.application.exception.SportingResourceNotFoundException;
import com.blockout.backend.sporting.application.model.AcquisitionReference;
import com.blockout.backend.sporting.application.model.AcquisitionWindow;
import com.blockout.backend.sporting.application.model.CalendarState;
import com.blockout.backend.sporting.application.model.CatalogObservation;
import com.blockout.backend.sporting.application.model.ClubAcquisitionReference;
import com.blockout.backend.sporting.application.model.ClubLocalityView;
import com.blockout.backend.sporting.application.model.MatchDetails;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.MatchSchedule;
import com.blockout.backend.sporting.application.model.ObservationOrder;
import com.blockout.backend.sporting.application.model.PoolKey;
import com.blockout.backend.sporting.application.model.SportingClassification;
import com.blockout.backend.sporting.application.model.SportingMapping.MappingFilterOption;
import com.blockout.backend.sporting.application.model.SportingMapping.MappingPack;
import com.blockout.backend.sporting.application.model.SportingMapping.MappingPackFilters;
import com.blockout.backend.sporting.application.model.SportingMapping.PackMappingDetail;
import com.blockout.backend.sporting.application.model.SportingPresentation;
import com.blockout.backend.sporting.application.model.SportingViews;
import com.blockout.backend.sporting.application.model.SportingViews.ClubView;
import com.blockout.backend.sporting.application.model.SportingViews.DivisionDetail;
import com.blockout.backend.sporting.application.model.SportingViews.DivisionView;
import com.blockout.backend.sporting.application.model.SportingViews.MatchView;
import com.blockout.backend.sporting.application.model.SportingViews.PackView;
import com.blockout.backend.sporting.application.model.SportingViews.ParticipationView;
import com.blockout.backend.sporting.application.model.SportingViews.PoolClassificationView;
import com.blockout.backend.sporting.application.model.SportingViews.PoolView;
import com.blockout.backend.sporting.application.model.SportingViews.SeasonView;
import com.blockout.backend.sporting.application.model.SportingViews.SourceCatalogueEntries;
import com.blockout.backend.sporting.application.model.SportingViews.TeamView;
import com.blockout.backend.sporting.application.model.StandingsView;
import com.blockout.backend.sporting.application.model.TeamCandidate;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Application-owned identity operations; managed entities never cross this port. */
public interface SportingStore {
  /** Reads a bounded slice after applying the search and filters to the mapping population. */
  OffsetPage<MappingPack> mappingPacks(MappingPackFilters filters, long page, int size);

  /** Reads the pack summary and a bounded slice of current catalogue children. */
  Optional<PackMappingDetail> mappingPack(UUID packId, long page, int size);

  /** Reads distinct options from the complete mapping population, independent of pack filters. */
  OffsetPage<MappingFilterOption> mappingFilterOptions(
      MappingFilterDimensionEnum dimension, long page, int size);

  /**
   * Reads the accepted entries in the binding's season, provider and organizer. The same binding
   * owns the accepted LNV phase labels.
   *
   * @param source selected source binding
   * @return current FFVB packs and pools or LNV phases, independently of classification
   */
  SourceCatalogueEntries sourceCatalogueEntries(Source source);

  /** Current catalogue evidence independent of classification and publication visibility. */
  record FfvbPool(UUID poolId, PoolKey key, String calendarUrl, boolean hasSetPoints) {}

  /**
   * Reads the current FFVB catalogue subset for verifying shared publications.
   *
   * @param seasonId canonical seasonal scope
   * @param organizerReferences selected source bindings
   * @param poolIds identities named in the submitted or retained proofs
   * @param sharedUrls common links to include direct groups at admission, empty for submissions
   * @return matching catalogue entries by pool, including unclassified entries
   */
  Map<UUID, FfvbPool> ffvbPools(
      UUID seasonId, Set<String> organizerReferences, Set<UUID> poolIds, Set<String> sharedUrls);

  /** Recheck a bounded set of proposed pool references without evaluating sporting windows. */
  List<AcquisitionReference> selectedPools(
      UUID seasonId,
      CollectionProviderEnum provider,
      Set<String> organizerReferences,
      Set<UUID> poolIds);

  /**
   * Reads eligible pool references in bounded owner pages.
   *
   * @param seasonId canonical seasonal scope
   * @param provider supported source owner
   * @param initialImport permits qualified historical references absent from the current catalog
   * @param organizerReferences selected source bindings
   * @param window provider-specific match windows at admission
   * @param afterId exclusive last visited pool identity, or null for the first batch
   * @param missingSetPointsAfter exclusive lower bound, or null to omit this evidence
   * @param missingSetPointsThrough inclusive upper bound, or null to omit this evidence
   * @param sharedWithPoints FFVB pools with verified set points on the same shared publication
   * @return qualified calendar/standings references for at most 200 selected pools
   */
  List<AcquisitionReference> acquisitionPools(
      UUID seasonId,
      CollectionProviderEnum provider,
      Set<String> organizerReferences,
      boolean initialImport,
      AcquisitionWindow window,
      UUID afterId,
      Instant missingSetPointsAfter,
      Instant missingSetPointsThrough,
      Set<UUID> sharedWithPoints);

  /**
   * Reads qualified detail references in bounded owner pages.
   *
   * @param poolIds bounded set of already eligible contextual pools
   * @param window provider-specific match windows at admission
   * @param afterPoolId pool identity of the last visited match, or null to start
   * @param afterMatchId last visited match identity within that pool, or null to start
   * @param missingPointsAfter exclusive lower bound for a points-only read, or null
   * @param missingPointsThrough inclusive upper bound for a points-only read, or null
   * @return current professional detail references
   */
  List<AcquisitionReference> acquisitionDetails(
      Set<UUID> poolIds,
      AcquisitionWindow window,
      UUID afterPoolId,
      UUID afterMatchId,
      Instant missingPointsAfter,
      Instant missingPointsThrough);

  /**
   * Reads seasonless identities without personal locality.
   *
   * @param geocoding select current unresolved club-location candidates rather than club-sheet
   *     references
   * @param afterId exclusive last visited club identity, or null for the first batch
   * @return stable club references and current normal-result metadata without personal values
   */
  List<ClubAcquisitionReference> acquisitionClubs(boolean geocoding, UUID afterId);

  /**
   * Resolves currently permitted localities in one batch.
   *
   * @param clubIds current organizations from a bounded target page
   * @return permitted localities and their revisions by identity, omitting removed organizations
   */
  Map<UUID, ClubLocalityView> clubLocalities(List<UUID> clubIds);

  /**
   * Reads acquisition lifecycle on the canonical season.
   *
   * @param id canonical season identity
   * @return its current acquisition lifecycle without exposing persistence
   */
  Optional<SportingViews.CollectionSeasonView> collectionSeason(UUID id);

  /**
   * Lists acquisition configuration without reading provider data.
   *
   * @return canonical seasons in newest-first order
   */
  List<SportingViews.CollectionSeasonView> collectionSeasons();

  /**
   * Reads only canonical seasons needed by the current collection configuration.
   *
   * @param ids requested season identities; empty selects nothing
   * @return existing acquisition states keyed by canonical identity
   */
  Map<UUID, SportingViews.CollectionSeasonView> collectionSeasons(Set<UUID> ids);

  /**
   * Activates periodic acquisition after the first qualified source launch.
   *
   * @param id canonical season already exclusively locked by the caller
   * @return accepted canonical lifecycle
   */
  SportingViews.CollectionSeasonView activateCollectionSeason(UUID id);

  /**
   * Closes the canonical acquisition lifecycle under its caller's exclusive season lock.
   *
   * @param id authorized open season whose exact label has been checked
   * @return accepted terminal state; sporting data remain intact
   */
  SportingViews.CollectionSeasonView closeCollectionSeason(UUID id);

  /**
   * Finds a canonical season by its qualified start year.
   *
   * @param year qualified start year
   * @return existing canonical identity
   */
  Optional<SeasonView> seasonByYear(long year);

  /**
   * Creates the canonical season without acquisition lifecycle changes.
   *
   * @param year qualified start year
   * @param label canonical label
   * @return created season
   */
  SeasonView createSeason(long year, String label);

  /**
   * Reads a canonical season identity.
   *
   * @param id established season
   * @return canonical identity
   */
  Optional<SeasonView> season(UUID id);

  /**
   * Holds the existing season row through the caller-owned write transaction.
   *
   * @param id established season to lock through the caller's write transaction
   */
  void lockSeason(UUID id);

  /** Holds the season stable against lifecycle and classification changes through commit. */
  void lockSeasonForShare(UUID id);

  /**
   * Locks the pool's canonical season before loading mutable sporting state.
   *
   * @param poolId established contextual pool
   */
  void lockPoolSeason(UUID poolId);

  /**
   * Reads the minimal division state and its controlled discovery terms.
   *
   * @param id division identity
   * @return current minimal classification owner
   */
  Optional<DivisionView> division(UUID id);

  /**
   * Finds the exact native compound pool context.
   *
   * @param key qualified compound identity
   * @return established pool
   */
  Optional<PoolView> pool(PoolKey key);

  /**
   * Reads the established pool identity.
   *
   * @param id pool identity
   * @return established pool
   */
  Optional<PoolView> pool(UUID id);

  /**
   * Creates the pool and reuses its native grouping in the locked season.
   *
   * @param key qualified compound identity
   * @param packReference native grouping
   * @param sourceName attributable label
   * @param classification accepted complete classification
   * @return established pool
   */
  PoolView createPool(
      PoolKey key, String packReference, String sourceName, SportingClassification classification);

  /**
   * Finds a persistent organization by its exact provider reference.
   *
   * @param provider reference owner
   * @param reference exact native reference
   * @return persistent club
   */
  Optional<ClubView> club(CollectionProviderEnum provider, String reference);

  /**
   * Reads the persistent organization.
   *
   * @param id persistent club identity
   * @return available organization data
   */
  Optional<ClubView> club(UUID id);

  /**
   * Creates an attributable organization without waiting for page details.
   *
   * @param provider reference owner
   * @param reference exact reference
   * @param sourceName available label
   * @return new club
   */
  ClubView createClub(CollectionProviderEnum provider, String reference, String sourceName);

  /**
   * Finds the existing FFVB club/classification/name identity.
   *
   * @param seasonId seasonal context
   * @param clubId established club
   * @param classification complete sporting context
   * @param name comparison key
   * @return matching FFVB team
   */
  Optional<TeamView> ffvbTeam(
      UUID seasonId, UUID clubId, SportingClassification classification, String name);

  /**
   * Resolves only the explicitly qualified current alias.
   *
   * @param pool qualified alias context
   * @param clubId established club
   * @param name exact normalized alias
   * @return explicitly associated team
   */
  Optional<TeamView> teamAlias(PoolView pool, UUID clubId, String name);

  /**
   * Finds the native professional identity in its championship.
   *
   * @param pool qualified championship context
   * @param reference native TeamID
   * @return matching professional team
   */
  Optional<TeamView> lnvTeam(PoolView pool, String reference);

  /**
   * Reads the established seasonal team.
   *
   * @param id seasonal team identity
   * @return detached team
   */
  Optional<TeamView> team(UUID id);

  /**
   * Creates one identified calendar participant under the locked season.
   *
   * @param pool established pool
   * @param clubId attributable club or null for LNV
   * @param candidate identified participant
   * @param comparisonName narrow normalized name
   * @return created team
   */
  TeamView createTeam(PoolView pool, UUID clubId, TeamCandidate candidate, String comparisonName);

  /**
   * Refreshes only the original source label.
   *
   * @param id existing team
   * @param sourceName current attributable label; never a manual presentation value
   * @return whether the source label changed
   */
  boolean updateTeamSourceName(UUID id, String sourceName);

  /**
   * Retains one unique compatible team/pool relation.
   *
   * @param teamId established team
   * @param poolId compatible established pool
   */
  void participate(UUID teamId, UUID poolId);

  /**
   * Finds the native encounter within its pool.
   *
   * @param poolId qualified pool
   * @param reference native match code
   * @return existing encounter
   */
  Optional<MatchView> match(UUID poolId, String reference);

  /**
   * Reads the stable encounter identity.
   *
   * @param id match identity
   * @return detached encounter identity
   */
  Optional<MatchView> match(UUID id);

  /**
   * Resolves the immutable pool reference without loading mutable match state before fencing.
   *
   * @param id existing match identity
   * @return owning pool identity, or empty when the match is absent
   */
  Optional<UUID> matchPoolId(UUID id);

  /**
   * Creates the encounter from already established participants.
   *
   * @param poolId qualified pool
   * @param reference native code
   * @param homeTeamId established home team
   * @param awayTeamId established away team
   * @return created encounter
   */
  MatchView createMatch(UUID poolId, String reference, UUID homeTeamId, UUID awayTeamId);

  /**
   * Exchanges the two established sides and their retained scores under the match lock.
   *
   * @param matchId existing encounter with a verified reversal
   * @return the same encounter in the corrected order
   */
  MatchView reverseMatchSides(UUID matchId);

  /**
   * Locks the pack's canonical season before reading mutable classification.
   *
   * @param packId established native grouping
   * @throws SportingResourceNotFoundException if no pack exists
   */
  void lockPackSeason(UUID packId);

  /**
   * Reads the current pack default.
   *
   * @param id native grouping
   * @return current setting, or empty
   */
  Optional<PackView> pack(UUID id);

  /**
   * Reads a pool's published identity and independent acquisition override.
   *
   * @param id contextual pool
   * @return current local editor state, or empty
   */
  Optional<PoolClassificationView> poolClassification(UUID id);

  /**
   * Reads all classification scopes within one pack, under the season transaction.
   *
   * @param packId locked native grouping
   * @return its pools, including explicit overrides
   */
  List<PoolClassificationView> packPools(UUID packId);

  /**
   * Returns distinct teams having a retained participation in the supplied pools.
   *
   * @param poolIds affected correction scopes
   * @return each affected team once, including absent participations
   */
  List<TeamView> teamsInPools(List<UUID> poolIds);

  /**
   * Returns every retained participation for the affected teams.
   *
   * @param teamIds affected stable identities
   * @return relationships with their current published classification
   */
  List<ParticipationView> participations(List<UUID> teamIds);

  /**
   * Resolves retained team memberships without loading participant or classification state.
   *
   * @param teamId stable sporting team
   * @return pool identities, including retained absent memberships; empty for an unknown team
   */
  List<UUID> teamPoolIds(UUID teamId);

  /**
   * Replaces a complete pack default.
   *
   * @param id locked pack
   * @param setting complete default, or null to remove it
   */
  void setPackClassification(UUID id, SportingClassification setting);

  /**
   * Replaces a complete pool override.
   *
   * @param id pool within the locked season
   * @param setting complete override, or null to restore inheritance
   */
  void setPoolClassification(UUID id, SportingClassification setting);

  /**
   * Updates validated published scopes without changing identities or relationships.
   *
   * @param poolIds all validated pool scopes
   * @param teamIds all validated affected teams
   * @param classification complete accepted replacement; never null
   */
  void correctClassification(
      List<UUID> poolIds, List<UUID> teamIds, SportingClassification classification);

  /**
   * Locks a division after season roots and before account roots.
   *
   * @param id existing target division
   * @return editing state and activity held stable through caller commit, or empty
   */
  Optional<DivisionDetail> lockDivision(UUID id);

  /**
   * Reads complete division editing state.
   *
   * @param id configured division
   * @return detached current values, or empty
   */
  Optional<DivisionDetail> divisionDetail(UUID id);

  /**
   * Lists divisions by case-folded name and UUID, optionally including inactive entries.
   *
   * @param includeInactive whether inactive choices are included
   * @return the ordered configuration list
   */
  List<DivisionDetail> divisions(boolean includeInactive);

  /**
   * Creates one active division with its validated optional image in the caller transaction.
   *
   * @param name nonblank unique display name
   * @param color validated primary sRGB color
   * @param gradient three validated colors, or null
   * @param logo uploaded reference, or null
   * @return committed-to-context identity
   * @throws SportingConflictException if the name already exists ignoring case
   */
  DivisionDetail createDivision(
      String name, String color, List<String> gradient, SportingPresentation.LogoObject logo);

  /**
   * Changes activity only.
   *
   * @param id division locked by the caller
   * @param active explicit desired activity
   * @return current editor state after the change
   */
  DivisionDetail setDivisionActive(UUID id, boolean active);

  /**
   * Finds FFVB canonical-name or qualified-alias collisions within the affected teams and against
   * existing teams in the proposed classification. The caller holds the season lock.
   *
   * @param teamIds teams in the locked season
   * @param target complete proposed classification
   * @return conflicting existing team identities
   */
  List<UUID> classificationCollisions(List<UUID> teamIds, SportingClassification target);

  /**
   * Reads the latest admitted/completed calendar tokens under the season lock.
   *
   * @param poolId qualified pool
   * @return current and completed tokens, possibly absent
   */
  CalendarState calendarState(UUID poolId);

  /**
   * Advances the currently admitted calendar without marking it complete.
   *
   * @param poolId qualified pool
   * @param order backend-resolved logical token
   */
  void beginCalendar(UUID poolId, ObservationOrder order);

  /**
   * Retains the latest actual FFVB match or standings change in the accepting transaction.
   *
   * @param poolId owner of the accepted facts
   * @param observedAt original source read instant
   */
  void recordSportingChange(UUID poolId, Instant observedAt);

  /**
   * Reconciles a qualified complete calendar under the season lock, retaining all absent rows.
   *
   * @param poolId qualified pool
   * @param order still-current token
   * @param observedAt original source read instant for a change in calendar presence
   * @param presentReferences exact successfully processed native encounter references
   * @param empty whether no encounters or recognized context slots were supplied
   * @return teams whose last visible participation was removed by this FFVB calendar
   */
  Set<UUID> completeCalendar(
      UUID poolId,
      ObservationOrder order,
      Instant observedAt,
      Set<String> presentReferences,
      boolean empty);

  /**
   * Restores only an attributable calendar item and its pool's calendar-empty reason. Catalog
   * absence and division activity remain independent.
   *
   * @param matchId accepted match already under the season/match lock
   * @return whether calendar presence or calendar-empty state changed
   */
  boolean restoreCalendarPresence(UUID matchId);

  /**
   * Reads accepted match order before any identity or fact mutation.
   *
   * @param matchId retained match identity
   * @return accepted order, or null before first acceptance
   */
  ObservationOrder matchOrder(UUID matchId);

  /** Locks the match row after the caller has acquired its preceding sporting locks. */
  void lockMatch(UUID matchId);

  /**
   * Locks an existing match after runtime, season and cycle locks and detaches its owned facts.
   *
   * @param matchId known encounter
   * @return current schedule and provenance
   */
  MatchSchedule lockMatchSchedule(UUID matchId);

  /**
   * Reads schedule facts without taking a sporting write lock.
   *
   * @param matchId existing encounter
   * @return current detached schedule, including unknown time
   */
  MatchSchedule matchSchedule(UUID matchId);

  /**
   * Stores application-decided schedule/reference state within the current match transaction.
   *
   * @param schedule immutable accepted state; identity and participants are unchanged
   */
  void saveMatchSchedule(MatchSchedule schedule);

  /**
   * Reads catalog replacement order under its canonical season lock.
   *
   * @param sourceId authorized source-season identity
   * @return current order, or null before first acceptance
   */
  ObservationOrder catalogOrder(UUID sourceId);

  /** Reads accepted catalogue evidence for the selected authorized source bindings. */
  Map<UUID, CatalogObservation.Evidence> catalogEvidence(List<UUID> sourceIds);

  /**
   * Stores qualified native presence without inventing a classification or any team.
   *
   * @param key complete source-season native identity
   * @param candidate qualified native reference and label
   * @return stable pool identity
   */
  UUID acceptCatalogPool(PoolKey key, CatalogObservation.Pool candidate);

  /**
   * Records read evidence against the admitted binding. An authoritative read also withdraws
   * omitted pools for its season, provider and organizer, across all packs and competitions.
   * Withdrawal retains pool identity, classification and independent calendar state.
   *
   * @param source admitted source binding that owns evidence and defines reconciliation scope
   * @param presentIds unique accepted pool identities when authoritative
   * @param authoritative whether this newer read establishes the binding's complete membership
   * @param order backend-resolved token
   * @param observation source timestamps and any submitted phase labels
   */
  void finishCatalog(
      CatalogObservation.Binding source,
      Set<UUID> presentIds,
      boolean authoritative,
      ObservationOrder order,
      CatalogObservation observation);

  /**
   * Reads the accepted overall result without hydrating match enrichment.
   *
   * @return current result, or null when absent
   */
  MatchObservation.Result matchResult(UUID matchId);

  /**
   * Reads current enrichment within the caller's read or mutation transaction.
   *
   * @param matchId existing match; the mutation owner acquires any required lock separately
   * @return detached facts and attribution
   */
  MatchDetails matchDetails(UUID matchId);

  /**
   * Stores decided enrichment without altering the match's identity or schedule.
   *
   * @param details decided current state under the match lock
   */
  void saveMatchDetails(MatchDetails details);

  /**
   * Reads current publication evidence and its retained table within the owning transaction.
   *
   * @param poolId known pool
   * @return current scope, or empty before any qualified observation
   */
  Optional<StandingsView> standings(UUID poolId);

  /**
   * Replaces the current publication scope atomically under the season fence.
   *
   * @param standings accepted state, including independently retained table freshness
   */
  void saveStandings(StandingsView standings);

  /**
   * Reads only current participants for conservative standings association.
   *
   * @param poolId qualified table scope
   * @return existing current participants; no identity or presence mutation
   */
  List<TeamView> currentPoolTeams(UUID poolId);

  /**
   * Locks the presentation root, taking the season first for teams and pools.
   *
   * @param kind club, team or pool
   * @param id established owner
   */
  void lockPresentation(Kind kind, UUID id);

  /**
   * Reads current independent names and dynamically inherited artwork without copying it.
   *
   * @param kind club, team or pool
   * @param id stable owner
   * @return current editor values, or empty for an unknown owner
   */
  Optional<SportingPresentation.View> presentation(Kind kind, UUID id);

  /**
   * Reads current scalar names and artwork presence for an already selected resource set.
   *
   * @param kind club, team or pool presentation owner
   * @param ids exact identities selected in the caller's transaction
   * @return current existing presentations; this operation does not authorize public visibility
   */
  Map<UUID, SportingPresentation.View> presentations(Kind kind, Set<UUID> ids);

  /**
   * Saves complete decided manual names and artwork under the caller's root/account locks.
   *
   * @param kind club, team or pool
   * @param id locked owner
   * @param manualName independent full name, or null for automatic naming
   * @param manualShortName independent short name, or null
   * @param logo accepted manual association, or null to leave only automatic artwork
   * @return current accepted state
   */
  SportingPresentation.View savePresentation(
      Kind kind,
      UUID id,
      String manualName,
      String manualShortName,
      SportingPresentation.LogoObject logo);

  /**
   * Saves division presentation without changing its activity.
   *
   * @param id locked division
   * @param name validated display name
   * @param color validated primary sRGB color
   * @param gradient three validated colors, or null
   * @param logo accepted manual association, or null to clear
   * @return current division editor state after a uniqueness-checked flush
   */
  DivisionDetail saveDivisionPresentation(
      UUID id,
      String name,
      String color,
      List<String> gradient,
      SportingPresentation.LogoObject logo);

  /**
   * Reads current contact modes, restrictions and source order.
   *
   * @param id known club
   * @return immutable permitted current state
   */
  SportingPresentation.Contacts clubContacts(UUID id);

  /**
   * Replaces decided contacts and optional source name, reconciling effective locality immediately.
   *
   * @param contacts complete current permitted state under the club lock
   * @param sourceName usable new attributable name, or null to preserve it
   */
  void saveClubContacts(SportingPresentation.Contacts contacts, String sourceName);

  /**
   * Reads current effective club-location context and point without a provider call.
   *
   * @param id established club
   * @return current locality context, point and accepted response order
   */
  SportingPresentation.Locality locality(UUID id);

  /**
   * Replaces a revision-qualified point or records qualified unresolved state.
   *
   * @param id locked club
   * @param observation validated current response
   * @param order admitted logical order held through commit
   */
  void saveLocality(
      UUID id, SportingPresentation.LocalityObservation observation, ObservationOrder order);

  /** Reads only the direct association in the caller's snapshot or lock, excluding fallbacks. */
  Optional<SportingPresentation.LogoObject> manualLogo(Kind kind, UUID id);

  /** Reads only the accepted supplier logo for the fenced team, independent of manual artwork. */
  Optional<SportingPresentation.LogoObject> sourceLogo(UUID id);

  /** Reads the last accepted source-image order after the team season is fenced. */
  ObservationOrder sourceLogoOrder(UUID id);

  /**
   * Publishes the selected source reference and freshness without changing manual artwork.
   *
   * @param id established team under its season lock
   * @param logo accepted supplier object, including an unchanged reference for a newer observation
   * @param order current admitted logical token
   * @param context independent freshness and source publication time
   * @return whether accepted source content changed
   */
  boolean saveSourceLogo(
      UUID id,
      SportingPresentation.LogoObject logo,
      ObservationOrder order,
      MatchObservation.Context context);

  /**
   * Resolves effective or automatic team artwork without duplicating an inherited reference.
   *
   * @param id stable seasonal team
   * @param selection effective includes the manual override; automatic ignores it
   * @return detached selected artwork reference, or empty when absent
   */
  Optional<SportingPresentation.LogoObject> teamLogo(UUID id, TeamLogoSelectionEnum selection);
}
