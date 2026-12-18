package com.blockout.backend.sporting.application.source;

import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.generated.ingestion.model.ResultStateEnum;
import com.blockout.backend.sporting.application.exception.UnresolvedSportingIdentityException;
import com.blockout.backend.sporting.application.exception.UnresolvedSportingIdentityException.Reason;
import com.blockout.backend.sporting.application.model.CatalogObservation;
import com.blockout.backend.sporting.application.model.MatchObservation.Result;
import com.blockout.backend.sporting.application.model.SportingViews.ClubView;
import com.blockout.backend.sporting.application.model.SportingViews.PoolView;
import com.blockout.backend.sporting.application.model.SportingViews.SourceCatalogueEntries;
import com.blockout.backend.sporting.application.model.SportingViews.TeamView;
import com.blockout.backend.sporting.application.model.TeamCandidate;
import com.blockout.backend.sporting.application.port.SportingStore;
import com.blockout.backend.sporting.domain.MatchFacts;
import com.blockout.backend.sporting.domain.MatchFacts.SetScore;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class FfvbSource extends SportingSource {
  private static final Pattern ADMINISTRATIVE =
      Pattern.compile("([1-3])/[FP]|[FP](?:/[FP]|/([1-3]))?");

  @Override
  public boolean acceptsCatalog(
      CatalogObservation.Binding binding, CatalogObservation observation) {
    return observation.phaseLabels() == null || observation.phaseLabels().isEmpty();
  }

  @Override
  public SourceCatalogueEntries catalogue(SportingStore store, Source source) {
    return new SourceCatalogueEntries(store.cataloguePacks(source), List.of());
  }

  @Override
  public CalendarScope calendarScope() {
    return CalendarScope.POOL;
  }

  @Override
  public boolean suppliesCalendarPoints() {
    return true;
  }

  @Override
  public boolean tracksPoolChanges() {
    return true;
  }

  @Override
  public boolean professional() {
    return false;
  }

  /** The verified alias is scoped more narrowly than the seasonal club/name identity. */
  @Override
  public TeamLookup lookupTeam(
      SportingStore store,
      PoolView pool,
      TeamCandidate candidate,
      String comparisonName,
      boolean discovery) {
    String reference = candidate.clubReference();
    if (reference == null || reference.isBlank()) {
      throw new UnresolvedSportingIdentityException(Reason.MISSING_FFVB_CLUB);
    }
    ClubView club = store.club(pool.key().provider(), reference).orElse(null);
    if (club == null) {
      if (!discovery) {
        throw new UnresolvedSportingIdentityException(Reason.UNRECOGNIZED_FFVB_CLUB);
      }
      club = store.createClub(pool.key().provider(), reference, candidate.clubSourceName());
    }
    UUID clubId = club.id();
    TeamView team =
        store
            .teamByClubAndName(pool, clubId, comparisonName)
            .or(() -> store.teamAlias(pool, clubId, comparisonName))
            .orElse(null);
    return new TeamLookup(clubId, team);
  }

  @Override
  public UnaryOperator<String> verdictReversal() {
    return FfvbSource::reverseVerdict;
  }

  private static String reverseVerdict(String notation) {
    if (notation == null) {
      return null;
    }
    String[] sides = notation.split("/");
    return sides.length == 2 ? sides[1] + "/" + sides[0] : notation;
  }

  @Override
  Result interpretNotation(Result proposal) {
    if (!ADMINISTRATIVE.matcher(proposal.specialLabel()).matches()) {
      return null;
    }
    // Older collectors marked exact administrative verdicts as unconfirmed.
    return proposal.state() == ResultStateEnum.UNCONFIRMED
        ? new Result(ResultStateEnum.FINAL, null, null, proposal.specialLabel())
        : proposal;
  }

  /** The winners on court need not be the winners of the administrative decision. */
  @Override
  boolean acceptsPlayedPoints(Result verdict, List<SetScore> sets) {
    return Result.isFinal(verdict) && MatchFacts.usableSetScores(sets);
  }

  @Override
  public List<SetScore> awardedSets(String notation) {
    Matcher score = ADMINISTRATIVE.matcher(notation);
    if (score.matches()) {
      String home = score.group(1);
      String away = score.group(2);
      if (home != null) {
        return Collections.nCopies(Integer.parseInt(home), new SetScore(25, 0));
      }
      if (away != null) {
        return Collections.nCopies(Integer.parseInt(away), new SetScore(0, 25));
      }
    }
    return List.of();
  }
}
