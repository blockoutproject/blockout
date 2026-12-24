package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionAttempt;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.CollectionState.UnfinishedPublicationTarget;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.service.FreezeCollectionTargets.Candidate;
import com.blockout.backend.collection.application.service.FreezeCollectionTargets.Passage;
import com.blockout.backend.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.generated.ingestion.model.FfvbReasonEnum;
import com.blockout.backend.sporting.application.model.AcquisitionReference;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.hc.core5.net.URIBuilder;

/** A complete FFVB publication can serve several roles and groups from one page and export. */
public final class FfvbCollectionPolicy extends CompetitionPolicy {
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

  URI publication(String url) {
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
            !roles.contains(new Role(target))
                && !publications.contains(publication(target.url()))
                && (target.aliasUrl() == null
                    || !publications.contains(publication(target.aliasUrl()))));
  }

  record Role(UUID scopeId, CollectionTargetKindEnum kind) {
    Role(Target target) {
      this(target.scopeId(), target.kind());
    }
  }

  /** A future role remains visible for the next wake-up and conditional same-page use. */
  public record Demand(
      Target target, List<FfvbDeadline> deadlines, boolean committed, Instant retryAt) {
    Demand(Target target, List<FfvbDeadline> deadlines, boolean committed) {
      this(target, deadlines, committed, null);
    }

    boolean available(Instant now) {
      return !committed && (retryAt == null || !now.isBefore(retryAt));
    }

    public Demand {
      deadlines = List.copyOf(deadlines);
    }

    FfvbDeadline earliest() {
      return deadlines.stream().min(Comparator.comparing(FfvbDeadline::at)).orElseThrow();
    }

    /** The initial coverage retains its first deadline without deciding request priority. */
    private Target coverage(Instant now) {
      FfvbDeadline first = earliest();
      if (!first.due(now)) {
        return null;
      }
      boolean active = false;
      boolean pointsOnly = true;
      Instant fastUntil = null;
      for (FfvbDeadline deadline : deadlines) {
        if (deadline.due(now)) {
          active |= deadline.active();
          pointsOnly &= deadline.reason() == FfvbReasonEnum.POINTS;
          if (deadline.fastUntil() != null
              && (fastUntil == null || deadline.fastUntil().isAfter(fastUntil))) {
            fastUntil = deadline.fastUntil();
          }
        }
      }
      return target.toBuilder()
          .dueAt(first.at())
          .intervalMinutes(first.intervalMinutes())
          .active(active)
          .fastWindowEndsAt(fastUntil)
          .pointsFollowUp(pointsOnly)
          .build();
    }
  }

  /** Re-evaluate the current needs without claiming work or changing the primary snapshot. */
  List<Demand> demand(Passage passage, FfvbAdmissionMetrics metrics) {
    FfvbSharing sharing = passage.ffvbSharing();
    List<Demand> demands = new ArrayList<>();
    passage.pools(
        sharing.sharedWithPoints(),
        references -> demands.addAll(evaluate(passage, references, sharing, metrics)));
    return demands;
  }

  @Override
  void select(Passage passage) {
    FfvbSharing sharing = passage.ffvbSharing();
    passage.pools(
        sharing.sharedWithPoints(),
        references -> {
          List<Target> selected;
          if (passage.periodic()) {
            selected = coverage(passage, evaluate(passage, references, sharing, null));
          } else {
            selected =
                passage.candidates(references).stream()
                    .map(Candidate::target)
                    .map(sharing::withAlias)
                    .toList();
          }
          sharing.retain(passage, selected);
        });
    sharing.finish(passage);
  }

  private List<Target> coverage(Passage passage, List<Demand> demands) {
    List<Target> selected = new ArrayList<>();
    Map<UUID, Target> calendars = new HashMap<>();
    List<Target> pendingTables = new ArrayList<>();
    for (Demand demand : demands) {
      if (!passage.free(demand.target())) {
        continue;
      }
      Target target = demand.coverage(passage.now());
      if (target == null) {
        if (demand.target().kind() == CollectionTargetKindEnum.STANDINGS) {
          pendingTables.add(demand.target());
        }
      } else {
        if (target.kind() == CollectionTargetKindEnum.CALENDAR) {
          calendars.put(target.poolId(), target);
        }
        selected.add(target);
      }
    }
    for (Target table : pendingTables) {
      Target calendar = calendars.get(table.poolId());
      if (calendar != null && publication(table.url()).equals(publication(calendar.url()))) {
        selected.add(table.toBuilder().afterFinalScoreOnly(true).build());
      }
    }
    return selected;
  }

  private List<Demand> evaluate(
      Passage passage,
      List<AcquisitionReference> references,
      FfvbSharing sharing,
      FfvbAdmissionMetrics metrics) {
    Map<UUID, FfvbChecks.Pending> checks = passage.checks(references);
    List<Demand> demands = new ArrayList<>();
    for (Candidate candidate : passage.candidates(references)) {
      Target target = sharing.withAlias(candidate.target());
      FfvbChecks.Pending pending = checks.get(target.poolId());
      List<FfvbDeadline> needs = deadlines(passage, candidate, pending);
      Demand demand = new Demand(target, needs, passage.committed(target));
      demands.add(demand);
      if (metrics != null && !passage.discovering(target)) {
        metrics.acquisition(target);
        if (target.kind() == CollectionTargetKindEnum.STANDINGS
            && pending != null
            && pending.doubtSince() != null) {
          metrics.unresolved(target);
        }
      }
    }
    return demands;
  }

  private List<FfvbDeadline> deadlines(
      Passage passage, Candidate candidate, FfvbChecks.Pending pending) {
    Target target = candidate.target();
    CompetitionScheduleProperties.Ffvb schedule = passage.ffvb();
    Instant now = passage.now();
    AcquisitionReference pool = candidate.reference();
    boolean calendar = target.kind() == CollectionTargetKindEnum.CALENDAR;
    Instant firstDue = passage.firstDueAt(target);
    if (firstDue == null) {
      firstDue = now;
    }
    CollectionAttempt attempt = candidate.attempt();
    Instant anchor = verifiedStart(attempt);
    List<FfvbDeadline> needs = new ArrayList<>();
    if (calendar) {
      boolean verifiedEmpty = !pool.hasFixtures() && attempt != null && attempt.complete();
      needs.addAll(schedule.calendar(now, firstDue, anchor, verifiedEmpty, pool.pendingStarts()));
      Instant missing = pool.missingSetPointsSince();
      if (missing != null) {
        Instant lastStart = attempt != null && attempt.complete() ? anchor : target.lastAttemptAt();
        boolean blocked =
            !missing.isAfter(CollectionCadence.missingPointsAfter(now))
                && passage.pointsBlocked(target, missing);
        FfvbDeadline points = CollectionCadence.ffvbPoints(missing, now, lastStart, blocked);
        if (points != null) {
          needs.add(points);
        }
      }
    } else {
      needs.add(FfvbDeadline.monitoring(anchor, firstDue, schedule.monitoring()));
    }
    if (pending != null) {
      FfvbChecks.Check check = pending.next(target.kind(), anchor);
      if (check != null) {
        FfvbReasonEnum reason = calendar ? FfvbReasonEnum.CONFIRMATION : FfvbReasonEnum.STANDINGS;
        needs.add(new FfvbDeadline(check.at(), check.interval(), reason, null));
      }
    }
    return needs;
  }

  /**
   * Only a matching acquisition and integration may anchor a retained read without start evidence.
   */
  static Instant verifiedStart(CollectionAttempt attempt) {
    if (attempt == null) {
      return null;
    }
    if (attempt.lastVerifiedStart() != null) {
      return attempt.lastVerifiedStart();
    }
    return attempt.complete() ? attempt.lastAttemptAt() : null;
  }
}
