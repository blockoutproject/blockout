package com.blockout.backend.sporting.application.service;

import com.blockout.backend.generated.mobile.model.TeamLogoSelectionEnum;
import com.blockout.backend.sporting.application.SportingProjectionChanges;
import com.blockout.backend.sporting.application.SportingProjectionChanges.Scope;
import com.blockout.backend.sporting.application.exception.SportingResourceNotFoundException;
import com.blockout.backend.sporting.application.model.MatchObservation.Result;
import com.blockout.backend.sporting.application.model.SportingIndexInput;
import com.blockout.backend.sporting.application.model.SportingModelMapper;
import com.blockout.backend.sporting.application.model.SportingPresentation;
import com.blockout.backend.sporting.application.model.SportingPresentation.LogoObject;
import com.blockout.backend.sporting.application.model.SportingSearchEligibility;
import com.blockout.backend.sporting.application.model.SportingViews.ClubView;
import com.blockout.backend.sporting.application.model.SportingViews.DivisionDetail;
import com.blockout.backend.sporting.application.model.SportingViews.DivisionView;
import com.blockout.backend.sporting.application.model.SportingViews.MatchView;
import com.blockout.backend.sporting.application.model.SportingViews.SeasonView;
import com.blockout.backend.sporting.application.model.SportingViews.TeamView;
import com.blockout.backend.sporting.application.model.SportingVisibility;
import com.blockout.backend.sporting.application.model.SportingVisibility.Kind;
import com.blockout.backend.sporting.application.model.StandingsView;
import com.blockout.backend.sporting.application.port.SportingReadStore;
import com.blockout.backend.sporting.application.port.SportingStore;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Current sporting facts and public eligibility for dependent use cases. */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class ReadSportingData {
  private final SportingStore store;
  private final SportingModelMapper mapper;
  private final SportingReadStore publicReads;

  /**
   * Rechecks current eligibility independently of index documents, follows and old links.
   *
   * @param kind owning resource kind
   * @param id stable identity
   * @return all current restrictions, or empty for an unknown identity
   */
  public Optional<SportingVisibility> visibility(Kind kind, UUID id) {
    return publicReads.visibility(kind, id);
  }

  /**
   * Checks current visibility without loading a presentation. Dependent public reads share the
   * caller's transaction.
   *
   * @param kind owning resource kind
   * @param id stable identity
   * @throws SportingResourceNotFoundException when the resource is hidden or unknown
   */
  public void requireViewable(Kind kind, UUID id) {
    visibility(kind, id)
        .filter(SportingVisibility::viewable)
        .orElseThrow(SportingResourceNotFoundException::new);
  }

  /** Reads explicit F02 finality for a retained match without loading its enrichment. */
  public boolean hasDefinitiveMatchResult(UUID matchId) {
    return Result.isFinal(store.matchResult(matchId));
  }

  /**
   * Reads current filter seasons directly from sporting visibility, independently of an index.
   *
   * @param kind TEAM or POOL
   * @return distinct canonical seasons newest first, including viewable closed seasons
   */
  public List<SeasonView> publicSeasons(Kind kind) {
    return publicReads.viewableSeasons(kind);
  }

  /**
   * Reads all active divisions independently of the current result set.
   *
   * @return effective division presentation ordered by case-folded name, then UUID
   */
  public List<DivisionDetail> publicDivisions() {
    return store.divisions(false);
  }

  /**
   * Reads current club seasons directly from eligible sporting teams, independently of search.
   *
   * @param clubId exact organization
   * @return distinct canonical seasons newest first, including viewable closed seasons
   */
  public List<SeasonView> publicClubSeasons(UUID clubId) {
    return publicReads.viewableClubSeasons(clubId);
  }

  /**
   * Reads all eligible teams in an exact club season without the search hydration batch limit.
   *
   * @param clubId exact organization already admitted by the caller
   * @param seasonId explicit canonical season
   * @return current team identities within the caller's existing club/season read transaction
   */
  public List<TeamView> publicClubTeams(UUID clubId, UUID seasonId) {
    return publicReads.viewableClubTeams(clubId, seasonId);
  }

  /**
   * Reads current viewable participation identities independently of search presentation.
   *
   * @param teamId exact seasonal team already admitted by the caller
   * @return currently visible pool identities in stable UUID order
   */
  public List<UUID> publicTeamPoolIds(UUID teamId) {
    return publicReads.viewableTeamPoolIds(teamId);
  }

  /**
   * Returns current city and filter facts for visible candidates in the caller's search snapshot.
   *
   * @param kind club, team or pool
   * @param ids at most 200 native candidate identities
   * @return visible sporting identities with their authorized city and classification
   */
  public List<SportingSearchEligibility> searchEligibility(Kind kind, Set<UUID> ids) {
    requireSearchBatch(ids);
    return publicReads.searchEligibility(kind, ids);
  }

  /** Reads the public matching vocabulary and filters for a targeted index update. */
  public List<SportingIndexInput> indexInputs(Kind kind, Set<UUID> ids) {
    requireSearchBatch(ids);
    return publicReads.indexInputs(kind, ids);
  }

  private void requireSearchBatch(Set<UUID> ids) {
    if (ids.size() > 200) {
      throw new IllegalArgumentException("At most 200 identities per read");
    }
  }

  /**
   * Supplies bounded current inputs for a consumer-owned rebuild in stable UUID order.
   *
   * @param kind club, team or pool
   * @param page zero-based page
   * @param size from 1 through 200
   * @return eligible current inputs; an empty page ends traversal
   */
  public List<SportingIndexInput> indexInputs(Kind kind, int page, int size) {
    if (page < 0 || size < 1 || size > 200) {
      throw new IllegalArgumentException("Invalid page bounds");
    }
    return publicReads.indexInputs(kind, page, size);
  }

  /**
   * Expands affected sporting identities without filtering hidden resources needing index removal.
   *
   * @param scopes changed owner identities/scopes from an after-commit request
   * @return immutable dependent club/team/pool identities
   */
  public Set<Scope> projectionDependents(Set<Scope> scopes) {
    return publicReads.projectionDependents(scopes);
  }

  /**
   * Resolves an existing encounter only while its date, pool and participation permit consultation.
   *
   * @param id stable identity from a link or personal follow
   * @return current eligible encounter, without replacement or identity transfer
   */
  public Optional<MatchView> publicMatch(UUID id) {
    return visibility(Kind.MATCH, id)
        .filter(SportingVisibility::viewable)
        .flatMap(ignored -> store.match(id));
  }

  /**
   * Keeps official row order and labels while removing links to currently unavailable participants.
   *
   * @param poolId current pool identity
   * @return authorized retained official table, or empty when none is retained
   * @throws SportingResourceNotFoundException when the pool is hidden or unknown
   */
  public Optional<StandingsView> publicStandings(UUID poolId) {
    requireViewable(Kind.POOL, poolId);
    return store
        .standings(poolId)
        .map(
            table -> {
              Set<UUID> eligible = publicReads.viewablePoolTeamIds(poolId);
              return table.toBuilder()
                  .rows(
                      table.rows().stream()
                          .map(
                              row ->
                                  mapper.toRow(
                                      row,
                                      row.teamId() != null && eligible.contains(row.teamId())
                                          ? row.teamId()
                                          : null))
                          .toList())
                  .build();
            });
  }

  /**
   * Reads a canonical season without lifecycle mutation.
   *
   * @param id canonical season
   * @return current identity
   */
  public Optional<SeasonView> season(UUID id) {
    return store.season(id);
  }

  /**
   * Reads the currently known persistent organization.
   *
   * @param id persistent organization
   * @return current known data
   */
  public Optional<ClubView> club(UUID id) {
    return store.club(id);
  }

  /**
   * Reads current division identity, state and search terms.
   *
   * @param id division owner
   * @return current identity/activity/search terms
   */
  public Optional<DivisionView> division(UUID id) {
    return store.division(id);
  }

  /**
   * Supplies effective permitted contacts to public consumers without source/manual metadata.
   *
   * @param clubId stable organization
   * @return immutable current field values; restricted and deliberately absent values are null
   */
  public Map<SportingPresentation.ContactField, String> publicClubContacts(UUID clubId) {
    if (visibility(Kind.CLUB, clubId).filter(SportingVisibility::viewable).isEmpty()) {
      return Map.of();
    }
    Map<SportingPresentation.ContactField, String> result =
        new EnumMap<>(SportingPresentation.ContactField.class);
    store
        .clubContacts(clubId)
        .fields()
        .forEach((field, value) -> result.put(field, value.effectiveValue()));
    return Collections.unmodifiableMap(result);
  }

  /**
   * Supplies the current permitted club point; no provider attempt is made here.
   *
   * @param clubId stable organization
   * @return current context and point, or empty for an unknown club
   */
  public Optional<SportingPresentation.Locality> publicLocality(UUID clubId) {
    return visibility(Kind.CLUB, clubId)
        .filter(SportingVisibility::viewable)
        .map(ignored -> store.locality(clubId));
  }

  /** Resolve the club reference, including legacy artwork, in the same visibility snapshot. */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Optional<LogoObject> publicClubLogoObject(UUID id) {
    return visibility(Kind.CLUB, id)
        .filter(SportingVisibility::viewable)
        .flatMap(ignored -> store.manualLogo(SportingProjectionChanges.Kind.CLUB, id));
  }

  /** Division artwork follows the division's explicit activity in the same snapshot. */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Optional<LogoObject> publicDivisionLogoObject(UUID id) {
    return store
        .division(id)
        .filter(DivisionView::active)
        .flatMap(ignored -> store.manualLogo(SportingProjectionChanges.Kind.DIVISION, id));
  }

  /**
   * Resolves the selected team artwork and its inherited fallback under the same snapshot.
   *
   * @param teamId seasonal team
   * @param selection effective or automatic fallback independent of the manual override
   * @return selected object, or empty for a hidden/unknown team or absent association
   */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Optional<LogoObject> publicTeamLogoObject(UUID teamId, TeamLogoSelectionEnum selection) {
    return visibility(Kind.TEAM, teamId)
        .filter(SportingVisibility::viewable)
        .flatMap(ignored -> store.teamLogo(teamId, selection));
  }
}
