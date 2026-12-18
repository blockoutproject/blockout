package com.blockout.backend.sporting.application.service;

import com.blockout.backend.sporting.application.exception.UnresolvedSportingIdentityException;
import com.blockout.backend.sporting.application.exception.UnresolvedSportingIdentityException.Reason;
import com.blockout.backend.sporting.application.model.SportingViews.MatchView;
import com.blockout.backend.sporting.application.model.SportingViews.PoolView;
import com.blockout.backend.sporting.application.model.SportingViews.TeamView;
import com.blockout.backend.sporting.application.model.TeamCandidate;
import com.blockout.backend.sporting.application.port.SportingStore;
import com.blockout.backend.sporting.application.source.SportingSource;
import com.blockout.backend.sporting.application.source.SportingSource.TeamLookup;
import com.blockout.backend.sporting.domain.TeamName;
import java.util.UUID;
import java.util.function.UnaryOperator;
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
    SportingSource source = SportingSource.of(pool.key().provider());
    TeamView homeTeam = resolveTeam(source, pool, home, discovery);
    TeamView awayTeam = resolveTeam(source, pool, away, discovery);
    UnaryOperator<String> reversal =
        requiresReversal(existing, homeTeam.id(), awayTeam.id()) ? source.verdictReversal() : null;

    boolean homeNameChanged = store.updateTeamSourceName(homeTeam.id(), home.sourceName());
    boolean awayNameChanged = store.updateTeamSourceName(awayTeam.id(), away.sourceName());
    store.participate(homeTeam.id(), poolId);
    store.participate(awayTeam.id(), poolId);
    MatchView match = existing;
    if (discovery) {
      match = store.createMatch(poolId, reference, homeTeam.id(), awayTeam.id());
    } else if (reversal != null) {
      match = store.reverseMatchSides(existing.id(), reversal);
    }
    return new IdentifiedMatch(
        match, discovery || reversal != null || homeNameChanged || awayNameChanged);
  }

  /** The current sides and any change from discovery, role correction or source labels. */
  public record IdentifiedMatch(MatchView match, boolean changed) {}

  /** Resolves a provider key in the pool. Only a new encounter can introduce a club or team. */
  private TeamView resolveTeam(
      SportingSource source, PoolView pool, TeamCandidate candidate, boolean discovery) {
    String comparisonName = new TeamName(candidate.sourceName()).comparisonKey();
    TeamLookup lookup = source.lookupTeam(store, pool, candidate, comparisonName, discovery);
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

  /** Compares both qualified identities before any retained label or match can change. */
  private static boolean requiresReversal(MatchView existing, UUID home, UUID away) {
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
    return true;
  }
}
