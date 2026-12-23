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
import java.time.Instant;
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

  /** Keep consultation links intact and reserve the actual complete publication. */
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
  void select(Passage passage) {
    FfvbAdmissionMetrics demand = passage.ffvbDemand();
    passage.pools(references -> selectPools(passage, references, demand));
    if (passage.periodic()) {
      demand.record();
    }
  }

  /** A shared URL is already a publication key across all pages of the frozen selection. */
  private void selectPools(
      Passage passage, List<AcquisitionReference> references, FfvbAdmissionMetrics demand) {
    List<Target> selected = new ArrayList<>();
    Map<UUID, Target> calendars = new HashMap<>();
    List<Target> pendingTables = new ArrayList<>();
    for (Candidate candidate : passage.candidates(references)) {
      Target target = candidate.target();
      if (!passage.periodic()) {
        selected.add(target);
        continue;
      }
      boolean calendar = target.kind() == CollectionTargetKindEnum.CALENDAR;
      FfvbDeadline deadline = deadline(passage, candidate);
      if (!deadline.due(passage.now())) {
        if (!calendar && candidate.free()) {
          pendingTables.add(target);
        }
        continue;
      }
      demand.due(target, candidate.free(), deadline.at());
      if (!candidate.free()) {
        continue;
      }
      if (calendar) {
        target =
            target.toBuilder()
                .fastWindowEndsAt(deadline.fastUntil())
                .pointsFollowUp(deadline.pointsOnly())
                .build();
        calendars.put(target.poolId(), target);
      }
      selected.add(target);
    }
    for (Target table : pendingTables) {
      Target calendar = calendars.get(table.poolId());
      if (calendar != null && publication(table.url()).equals(publication(calendar.url()))) {
        selected.add(table.toBuilder().afterFinalScoreOnly(true).build());
      }
    }
    passage.retain(selected);
  }

  /** A regular calendar read already covers any eligible missing set points. */
  private FfvbDeadline deadline(Passage passage, Candidate candidate) {
    Target target = candidate.target();
    CompetitionScheduleProperties.Ffvb schedule = passage.ffvb();
    if (target.kind() == CollectionTargetKindEnum.STANDINGS) {
      return FfvbDeadline.periodic(target, passage.now(), schedule.monitoring());
    }
    AcquisitionReference pool = candidate.reference();
    boolean verified = candidate.attempt() != null && candidate.attempt().complete();
    FfvbDeadline calendar =
        schedule.calendar(
            target, passage.now(), pool.hasFixtures(), pool.pendingStarts(), verified);
    Instant missing = pool.missingSetPointsSince();
    if (!calendar.due(passage.now())
        && passage.missingPointsDue(missing, target.lastAttemptAt())
        && CollectionCadence.ffvbPointsOpportunity(missing, passage.now())) {
      return FfvbDeadline.points(missing);
    }
    return calendar;
  }
}
