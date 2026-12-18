package com.blockout.backend.sporting.application.source;

import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.sporting.application.exception.UnresolvedSportingIdentityException;
import com.blockout.backend.sporting.application.exception.UnresolvedSportingIdentityException.Reason;
import com.blockout.backend.sporting.application.model.CatalogObservation;
import com.blockout.backend.sporting.application.model.MatchObservation.Result;
import com.blockout.backend.sporting.application.model.SportingViews.PoolView;
import com.blockout.backend.sporting.application.model.SportingViews.SourceCatalogueEntries;
import com.blockout.backend.sporting.application.model.TeamCandidate;
import com.blockout.backend.sporting.application.port.SportingStore;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class LnvSource extends SportingSource {
  private static final Pattern SPECIAL =
      Pattern.compile("[FP]|(?:[0-9]+|[FP])/[FP]|[FP]/(?:[0-9]+|[FP])");

  @Override
  public boolean acceptsCatalog(
      CatalogObservation.Binding binding, CatalogObservation observation) {
    String championship = binding.organizerReference();
    for (CatalogObservation.Pool pool : observation.pools()) {
      if (!championship.equals(pool.competitionReference())
          || !championship.equals(pool.packReference())) {
        return false;
      }
    }
    if (observation.phaseLabels() == null || observation.phaseLabels().isEmpty()) {
      return true;
    }
    // Several groups can share a label, but every named phase must occur in this read.
    Set<String> phases =
        observation.pools().stream()
            .map(CatalogObservation.Pool::poolReference)
            .collect(Collectors.toSet());
    return phases.containsAll(observation.phaseLabels().keySet());
  }

  @Override
  public SourceCatalogueEntries catalogue(SportingStore store, Source source) {
    return new SourceCatalogueEntries(List.of(), store.cataloguePhases(source));
  }

  @Override
  public CalendarScope calendarScope() {
    return CalendarScope.PHASE;
  }

  @Override
  public boolean suppliesCalendarPoints() {
    return false;
  }

  @Override
  public boolean tracksPoolChanges() {
    return false;
  }

  @Override
  public boolean professional() {
    return true;
  }

  /** Neither the published label nor an optional club attachment participates in TeamID. */
  @Override
  public TeamLookup lookupTeam(
      SportingStore store,
      PoolView pool,
      TeamCandidate candidate,
      String comparisonName,
      boolean discovery) {
    String reference = candidate.nativeReference();
    if (reference == null || reference.isBlank()) {
      throw new UnresolvedSportingIdentityException(Reason.MISSING_LNV_TEAM_REFERENCE);
    }
    return new TeamLookup(null, store.teamByNativeReference(pool, reference).orElse(null));
  }

  @Override
  Result interpretNotation(Result proposal) {
    return SPECIAL.matcher(proposal.specialLabel()).matches() ? proposal : null;
  }
}
