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
        if (target.aliasUrl() != null) {
          publications.add(publication(target.aliasUrl()));
        }
      }
    }
    return new FollowUpReservations(
        unfinished,
        target ->
            !roles.contains(new Role(target.scopeId(), target.kind()))
                && !publications.contains(publication(target.url()))
                && (target.aliasUrl() == null
                    || !publications.contains(publication(target.aliasUrl()))));
  }

  private record Role(UUID scopeId, CollectionTargetKindEnum kind) {}

  @Override
  void select(Passage passage) {
    FfvbAdmissionMetrics demand = passage.ffvbDemand();
    FfvbSharing sharing = passage.ffvbSharing();
    passage.pools(
        sharing.sharedWithPoints(),
        references -> selectPools(passage, references, demand, sharing));
    sharing.finish(passage);
    if (passage.periodic()) {
      demand.record();
    }
  }

  /** A shared URL is already a publication key across all pages of the frozen selection. */
  private void selectPools(
      Passage passage,
      List<AcquisitionReference> references,
      FfvbAdmissionMetrics demand,
      FfvbSharing sharing) {
    Map<UUID, FfvbChecks.Pending> checks = passage.checks(references);
    List<Target> selected = new ArrayList<>();
    Map<UUID, Target> calendars = new HashMap<>();
    List<Target> pendingTables = new ArrayList<>();
    for (Candidate candidate : passage.candidates(references)) {
      Target target = sharing.withAlias(candidate.target());
      boolean free = target.aliasUrl() == null ? candidate.free() : passage.free(target);
      if (!passage.periodic()) {
        selected.add(target);
        continue;
      }
      demand.acquisition(target);
      boolean calendar = target.kind() == CollectionTargetKindEnum.CALENDAR;
      FfvbChecks.Pending pending = checks.get(target.poolId());
      if (!calendar && pending != null && pending.doubtSince() != null) {
        demand.unresolved(target);
      }
      FfvbDeadline deadline = deadline(passage, candidate, pending);
      if (!deadline.due(passage.now())) {
        if (!calendar && free) {
          pendingTables.add(target);
        }
        continue;
      }
      demand.due(target, free, deadline.at());
      if (!free) {
        continue;
      }
      target = deadline.freeze(target);
      if (calendar) {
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
    sharing.retain(passage, selected);
  }

  /** A regular calendar read already covers any eligible missing set points. */
  private FfvbDeadline deadline(Passage passage, Candidate candidate, FfvbChecks.Pending pending) {
    Target target = candidate.target();
    CompetitionScheduleProperties.Ffvb schedule = passage.ffvb();
    Instant now = passage.now();
    AcquisitionReference pool = candidate.reference();
    boolean calendar = target.kind() == CollectionTargetKindEnum.CALENDAR;
    boolean verified = candidate.attempt() != null && candidate.attempt().complete();
    FfvbDeadline deadline =
        calendar
            ? schedule.calendar(target, now, pool.hasFixtures(), pool.pendingStarts(), verified)
            : FfvbDeadline.periodic(target, now, schedule.monitoring());
    if (pending != null) {
      FfvbChecks.Check check = pending.next(target.kind(), target.lastAttemptAt());
      if (check != null) {
        deadline = deadline.include(now, check.at(), check.interval(), true, null);
      }
    }
    Instant missing = pool.missingSetPointsSince();
    if (calendar
        && !deadline.due(now)
        && passage.missingPointsDue(missing, target.lastAttemptAt())
        && CollectionCadence.ffvbPointsOpportunity(missing, now)) {
      return FfvbDeadline.points(missing);
    }
    return deadline;
  }
}
