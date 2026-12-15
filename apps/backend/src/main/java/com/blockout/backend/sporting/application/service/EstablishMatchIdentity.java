package com.blockout.backend.sporting.application.service;

import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.sporting.application.exception.UnresolvedSportingIdentityException;
import com.blockout.backend.sporting.application.exception.UnresolvedSportingIdentityException.Reason;
import com.blockout.backend.sporting.application.model.SportingViews.ClubView;
import com.blockout.backend.sporting.application.model.SportingViews.MatchView;
import com.blockout.backend.sporting.application.model.SportingViews.PoolView;
import com.blockout.backend.sporting.application.model.SportingViews.TeamView;
import com.blockout.backend.sporting.application.model.TeamCandidate;
import com.blockout.backend.sporting.application.port.SportingStore;
import com.blockout.backend.sporting.domain.TeamName;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Establishes calendar identities inside the accepting command's already locked transaction.
 * Admission, root ordering and field acceptance stay with that command.
 */
@Service
@RequiredArgsConstructor
public class EstablishMatchIdentity {
  private final SportingStore store;

  /**
   * Establishes one identified calendar encounter atomically. Known participant ambiguity refuses
   * the item; database uniqueness conflicts roll back for a later ordinary collection, without
   * retry. The accepting caller already holds its F01 runtime fence, season, current division and
   * any existing match lock in owner order. This participant acquires no earlier root afterward.
   *
   * @param poolId existing qualified pool
   * @param reference native match reference, independent of date and participant pair
   * @param home identified home participant; null represents no identifiable encounter
   * @param away identified away participant; null represents no identifiable encounter
   * @param existing retained match for this pool and reference, or null on first discovery
   * @return current match identity and whether the encounter, roles or labels changed
   * @throws UnresolvedSportingIdentityException if the pool lacks a classification or the
   *     observation cannot establish two distinct compatible participants
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public IdentifiedMatch identifyMatch(
      UUID poolId, String reference, TeamCandidate home, TeamCandidate away, MatchView existing) {
    if (home == null || away == null) {
      throw new UnresolvedSportingIdentityException(Reason.UNDETERMINED_PARTICIPANT);
    }
    PoolView pool = store.pool(poolId).orElseThrow();
    if (pool.classification() == null) {
      throw new UnresolvedSportingIdentityException(Reason.UNCLASSIFIED_POOL);
    }
    boolean discovery = existing == null;
    TeamView homeTeam = resolveTeam(pool, home, discovery);
    TeamView awayTeam = resolveTeam(pool, away, discovery);
    boolean reversed =
        requiresReversal(pool.key().provider(), existing, homeTeam.id(), awayTeam.id());

    boolean homeNameChanged = store.updateTeamSourceName(homeTeam.id(), home.sourceName());
    boolean awayNameChanged = store.updateTeamSourceName(awayTeam.id(), away.sourceName());
    store.participate(homeTeam.id(), poolId);
    store.participate(awayTeam.id(), poolId);
    MatchView match = existing;
    if (discovery) {
      match = store.createMatch(poolId, reference, homeTeam.id(), awayTeam.id());
    } else if (reversed) {
      match = store.reverseMatchSides(existing.id());
    }
    return new IdentifiedMatch(match, discovery || reversed || homeNameChanged || awayNameChanged);
  }

  /** The current sides and any change from discovery, role correction or source labels. */
  public record IdentifiedMatch(MatchView match, boolean changed) {}

  /** Resolves a provider key in the pool. Only a new encounter can introduce a club or team. */
  private TeamView resolveTeam(PoolView pool, TeamCandidate candidate, boolean discovery) {
    String comparisonName = new TeamName(candidate.sourceName()).comparisonKey();
    TeamLookup lookup =
        switch (pool.key().provider()) {
          case FFVB -> lookupFfvbTeam(pool, candidate, comparisonName, discovery);
          case LNV -> lookupLnvTeam(pool, candidate);
        };
    if (lookup.team() == null) {
      if (!discovery) {
        throw new UnresolvedSportingIdentityException(Reason.UNRECOGNIZED_PARTICIPANT);
      }
      return store.createTeam(pool, lookup.clubId(), candidate, comparisonName);
    }
    if (!lookup.team().classification().equals(pool.classification())) {
      throw new UnresolvedSportingIdentityException(Reason.INCOMPATIBLE_TEAM_CLASSIFICATION);
    }
    return lookup.team();
  }

  /** Carries the attributable club even if discovery still needs to create its team. */
  private record TeamLookup(UUID clubId, TeamView team) {}

  /** Uses the club, season, classification and comparison name secured by {@code uk_team_ffvb}. */
  private TeamLookup lookupFfvbTeam(
      PoolView pool, TeamCandidate candidate, String comparisonName, boolean discovery) {
    String clubReference = candidate.clubReference();
    if (clubReference == null || clubReference.isBlank()) {
      throw new UnresolvedSportingIdentityException(Reason.MISSING_FFVB_CLUB);
    }
    ClubView club = store.club(CollectionProviderEnum.FFVB, clubReference).orElse(null);
    if (club == null) {
      if (!discovery) {
        throw new UnresolvedSportingIdentityException(Reason.UNRECOGNIZED_FFVB_CLUB);
      }
      club =
          store.createClub(CollectionProviderEnum.FFVB, clubReference, candidate.clubSourceName());
    }
    UUID clubId = club.id();
    TeamView team =
        store
            .ffvbTeam(pool.key().seasonId(), clubId, pool.classification(), comparisonName)
            .or(() -> store.teamAlias(pool, clubId, comparisonName))
            .orElse(null);
    return new TeamLookup(clubId, team);
  }

  /** Uses the season, organizer, competition and native TeamID secured by {@code uk_team_lnv}. */
  private TeamLookup lookupLnvTeam(PoolView pool, TeamCandidate candidate) {
    String nativeReference = candidate.nativeReference();
    if (nativeReference == null || nativeReference.isBlank()) {
      throw new UnresolvedSportingIdentityException(Reason.MISSING_LNV_TEAM_REFERENCE);
    }
    return new TeamLookup(null, store.lnvTeam(pool, nativeReference).orElse(null));
  }

  /** Compares both qualified identities before any retained label or match can change. */
  private static boolean requiresReversal(
      CollectionProviderEnum provider, MatchView existing, UUID home, UUID away) {
    if (home.equals(away)) {
      throw new UnresolvedSportingIdentityException(Reason.SAME_TEAM);
    }
    if (existing == null
        || (home.equals(existing.homeTeamId()) && away.equals(existing.awayTeamId()))) {
      return false;
    }
    if (!home.equals(existing.awayTeamId()) || !away.equals(existing.homeTeamId())) {
      throw new UnresolvedSportingIdentityException(Reason.DIFFERENT_KNOWN_PARTICIPANT);
    }
    if (provider != CollectionProviderEnum.FFVB) {
      throw new UnresolvedSportingIdentityException(Reason.REVERSED_PARTICIPANTS);
    }
    return true;
  }
}
