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
   * @return stable match identity and whether participant source labels changed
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
    TeamView homeTeam = resolveTeam(pool, home, existing == null ? null : existing.homeTeamId());
    TeamView awayTeam = resolveTeam(pool, away, existing == null ? null : existing.awayTeamId());
    if (homeTeam.id().equals(awayTeam.id())) {
      throw new UnresolvedSportingIdentityException(Reason.SAME_TEAM);
    }
    boolean homeNameChanged = store.updateTeamSourceName(homeTeam.id(), home.sourceName());
    boolean awayNameChanged = store.updateTeamSourceName(awayTeam.id(), away.sourceName());
    store.participate(homeTeam.id(), poolId);
    store.participate(awayTeam.id(), poolId);
    MatchView match =
        existing == null
            ? store.createMatch(poolId, reference, homeTeam.id(), awayTeam.id())
            : existing;
    return new IdentifiedMatch(match, homeNameChanged || awayNameChanged);
  }

  /** Stable match identity and the source-label effects of participant resolution. */
  public record IdentifiedMatch(MatchView match, boolean namesChanged) {}

  private TeamView resolveTeam(PoolView pool, TeamCandidate candidate, UUID expectedTeam) {
    String comparisonName = new TeamName(candidate.sourceName()).comparisonKey();
    return switch (pool.key().provider()) {
      case FFVB -> resolveFfvbTeam(pool, candidate, comparisonName, expectedTeam);
      case LNV -> resolveLnvTeam(pool, candidate, comparisonName, expectedTeam);
    };
  }

  /** Uses the club, season, classification and comparison name secured by {@code uk_team_ffvb}. */
  private TeamView resolveFfvbTeam(
      PoolView pool, TeamCandidate candidate, String comparisonName, UUID expectedTeam) {
    String clubReference = candidate.clubReference();
    if (clubReference == null || clubReference.isBlank()) {
      throw new UnresolvedSportingIdentityException(Reason.MISSING_FFVB_CLUB);
    }
    ClubView club = store.club(CollectionProviderEnum.FFVB, clubReference).orElse(null);
    if (club == null) {
      if (expectedTeam != null) {
        throw new UnresolvedSportingIdentityException(Reason.UNRECOGNIZED_FFVB_CLUB);
      }
      club =
          store.createClub(CollectionProviderEnum.FFVB, clubReference, candidate.clubSourceName());
    }
    UUID clubId = club.id();
    TeamView knownTeam =
        store
            .ffvbTeam(pool.key().seasonId(), clubId, pool.classification(), comparisonName)
            .or(() -> store.teamAlias(pool, clubId, comparisonName))
            .orElse(null);
    return retainOrCreateTeam(pool, candidate, comparisonName, expectedTeam, clubId, knownTeam);
  }

  /** Uses the season, organizer, competition and native TeamID secured by {@code uk_team_lnv}. */
  private TeamView resolveLnvTeam(
      PoolView pool, TeamCandidate candidate, String comparisonName, UUID expectedTeam) {
    String nativeReference = candidate.nativeReference();
    if (nativeReference == null || nativeReference.isBlank()) {
      throw new UnresolvedSportingIdentityException(Reason.MISSING_LNV_TEAM_REFERENCE);
    }
    TeamView knownTeam = store.lnvTeam(pool, nativeReference).orElse(null);
    return retainOrCreateTeam(pool, candidate, comparisonName, expectedTeam, null, knownTeam);
  }

  /** A retained encounter fixes the participant, and a reused team must match the pool. */
  private TeamView retainOrCreateTeam(
      PoolView pool,
      TeamCandidate candidate,
      String comparisonName,
      UUID expectedTeam,
      UUID clubId,
      TeamView knownTeam) {
    if (expectedTeam != null) {
      if (knownTeam == null) {
        throw new UnresolvedSportingIdentityException(Reason.UNRECOGNIZED_PARTICIPANT);
      }
      if (!expectedTeam.equals(knownTeam.id())) {
        throw new UnresolvedSportingIdentityException(Reason.DIFFERENT_KNOWN_PARTICIPANT);
      }
    }
    if (knownTeam != null && !knownTeam.classification().equals(pool.classification())) {
      throw new UnresolvedSportingIdentityException(Reason.INCOMPATIBLE_TEAM_CLASSIFICATION);
    }
    return knownTeam == null
        ? store.createTeam(pool, clubId, candidate, comparisonName)
        : knownTeam;
  }
}
