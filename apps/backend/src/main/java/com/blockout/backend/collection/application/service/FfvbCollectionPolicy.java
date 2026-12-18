package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.CollectionState.UnfinishedPublicationTarget;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.service.FreezeCollectionTargets.Candidate;
import com.blockout.backend.collection.application.service.FreezeCollectionTargets.Passage;
import com.blockout.backend.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.sporting.application.model.AcquisitionReference;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.hc.core5.net.URIBuilder;

/** A complete FFVB publication can serve several roles and groups from one page and export. */
final class FfvbCollectionPolicy extends CompetitionPolicy {
  static final FfvbCollectionPolicy INSTANCE = new FfvbCollectionPolicy();
  static final URI UNSUPPORTED_CALENDAR_FORMAT =
      URI.create("urn:blockout:acquisition:ffvb-unsupported-calendar-format");

  @Override
  CompetitionSchedule schedule(CompetitionScheduleProperties schedules) {
    return schedules.ffvb();
  }

  @Override
  CollectionSourceScopeEnum sourceScope(CollectionSourceScopeEnum proposed) {
    return proposed;
  }

  /** Keep the stored URL for the cadence phase. Serve and reserve the complete publication. */
  @Override
  Target forRead(Target target) {
    if (target.kind() == CollectionTargetKindEnum.CALENDAR
        || target.kind() == CollectionTargetKindEnum.STANDINGS) {
      String url = publication(target.url()).toString();
      if (!url.equals(target.url())) {
        return target.toBuilder().url(url).build();
      }
    }
    return target;
  }

  private URI publication(String url) {
    try {
      return new URIBuilder(url).setParameter("calend", "COMPLET").build();
    } catch (URISyntaxException invalidUrl) {
      throw CollectionConflictException.invalidContext();
    }
  }

  /** An unfinished role stays reserved even if discovery has since changed its URL. */
  @Override
  FollowUpReservations reservations(CollectionStore store, Cycle primary) {
    List<UnfinishedPublicationTarget> unfinished =
        store.unfinishedPublicationTargets(
            primary,
            Set.of(
                CollectionTargetKindEnum.DISCOVERY,
                CollectionTargetKindEnum.CALENDAR,
                CollectionTargetKindEnum.STANDINGS));
    Set<Role> roles = new HashSet<>();
    Set<URI> publications = new HashSet<>();
    for (UnfinishedPublicationTarget target : unfinished) {
      if (target.kind() != CollectionTargetKindEnum.DISCOVERY) {
        roles.add(new Role(target.scopeId(), target.kind()));
        publications.add(publication(target.url()));
      }
    }
    return new FollowUpReservations(
        unfinished,
        target ->
            !roles.contains(new Role(target.scopeId(), target.kind()))
                && !publications.contains(publication(target.url())));
  }

  private record Role(UUID scopeId, CollectionTargetKindEnum kind) {}

  @Override
  void select(Passage passage, List<AcquisitionReference> references) {
    List<Candidate> pools = passage.candidates(references);
    Map<UUID, Boolean> stable = new HashMap<>();
    // Both roles count towards stability even when one is still reserved.
    for (Candidate candidate : pools) {
      if (candidate.reference().quietWindowEligible()) {
        stable.merge(
            candidate.target().poolId(),
            candidate.attempt() != null && candidate.attempt().complete(),
            Boolean::logicalAnd);
      }
    }
    List<Target> selected = new ArrayList<>();
    Map<UUID, Target> calendars = new HashMap<>();
    List<Target> pendingTables = new ArrayList<>();
    for (Candidate candidate : pools) {
      Target target = candidate.target();
      if (!candidate.free()) {
        continue;
      }
      if (!passage.due(target, stable.getOrDefault(target.poolId(), false))) {
        if (target.kind() == CollectionTargetKindEnum.STANDINGS) {
          pendingTables.add(target);
          continue;
        }
        if (!passage.missingPointsDue(
            candidate.reference().missingSetPointsSince(), target.lastAttemptAt())) {
          continue;
        }
        target = target.toBuilder().pointsFollowUp(true).build();
      }
      selected.add(target);
      if (target.kind() == CollectionTargetKindEnum.CALENDAR) {
        calendars.put(target.poolId(), target);
      }
    }
    for (Target table : pendingTables) {
      Target calendar = calendars.get(table.poolId());
      if (calendar != null && publication(table.url()).equals(publication(calendar.url()))) {
        selected.add(table.toBuilder().afterFinalScoreOnly(true).build());
      }
    }
    passage.retain(selected);
  }
}
