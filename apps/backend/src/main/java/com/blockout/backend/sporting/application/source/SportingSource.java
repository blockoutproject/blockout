package com.blockout.backend.sporting.application.source;

import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.sporting.application.exception.UnresolvedSportingIdentityException;
import com.blockout.backend.sporting.application.exception.UnresolvedSportingIdentityException.Reason;
import com.blockout.backend.sporting.application.model.CatalogObservation;
import com.blockout.backend.sporting.application.model.MatchObservation.Result;
import com.blockout.backend.sporting.application.model.SportingViews.PoolView;
import com.blockout.backend.sporting.application.model.SportingViews.SourceCatalogueEntries;
import com.blockout.backend.sporting.application.model.SportingViews.TeamView;
import com.blockout.backend.sporting.application.model.TeamCandidate;
import com.blockout.backend.sporting.application.port.SportingStore;
import com.blockout.backend.sporting.domain.MatchFacts;
import com.blockout.backend.sporting.domain.MatchFacts.SetScore;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Source conventions selected only from the admitted binding or a retained sporting identity. */
public abstract sealed class SportingSource permits FfvbSource, LnvSource {
  private static final SportingSource FFVB = new FfvbSource();
  private static final SportingSource LNV = new LnvSource();

  public static SportingSource of(CollectionProviderEnum provider) {
    return switch (provider) {
      case FFVB -> FFVB;
      case LNV -> LNV;
    };
  }

  public abstract boolean acceptsCatalog(
      CatalogObservation.Binding binding, CatalogObservation observation);

  public abstract SourceCatalogueEntries catalogue(SportingStore store, Source source);

  /** Scope over which a kickoff affects the calendar and standings reads. */
  public enum CalendarScope {
    POOL,
    PHASE
  }

  public abstract CalendarScope calendarScope();

  /** Whether the calendar itself can fill in missing points during an ordinary read. */
  public abstract boolean suppliesCalendarPoints();

  public abstract boolean tracksPoolChanges();

  public abstract boolean professional();

  /** Includes the attributable club even if discovery still needs to create its team. */
  public record TeamLookup(UUID clubId, TeamView team) {}

  public abstract TeamLookup lookupTeam(
      SportingStore store,
      PoolView pool,
      TeamCandidate candidate,
      String comparisonName,
      boolean discovery);

  /** Called only for an exact exchange of the two retained participants, under the match lock. */
  public UnaryOperator<String> verdictReversal() {
    throw new UnresolvedSportingIdentityException(Reason.REVERSED_PARTICIPANTS);
  }

  /** Returns null for uninterpreted input. The caller handles explicit withdrawal separately. */
  public final Result interpret(Result proposal) {
    if (proposal.specialLabel() == null) {
      return MatchFacts.usableTotals(proposal.homeSets(), proposal.awaySets()) ? proposal : null;
    }
    return proposal.homeSets() == null && proposal.awaySets() == null
        ? interpretNotation(proposal)
        : null;
  }

  abstract Result interpretNotation(Result proposal);

  public final boolean compatible(Result result, List<SetScore> sets) {
    if (result == null) {
      return false;
    }
    return result.specialLabel() == null
        ? MatchFacts.compatibleSets(result.homeSets(), result.awaySets(), sets)
        : acceptsPlayedPoints(result, sets);
  }

  boolean acceptsPlayedPoints(Result verdict, List<SetScore> sets) {
    return false;
  }

  /** Used only when a final special result has no published points. */
  public List<SetScore> awardedSets(String notation) {
    return List.of();
  }
}
