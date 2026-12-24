package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.Candidate;
import com.blockout.backend.collection.application.model.CollectionState.Control;
import com.blockout.backend.collection.application.model.CollectionState.ControlWork;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.service.FfvbCollectionPolicy.Demand;
import com.blockout.backend.collection.application.service.FfvbCollectionPolicy.Role;
import com.blockout.backend.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionSeasonStateEnum;
import com.blockout.backend.sporting.application.model.SportingViews.CollectionSeasonView;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A single read of eligible work. Even a complete projection conveys no right to send. */
@Service
@RequiredArgsConstructor
public class ReadFfvbDemand {
  private final ReadCollectionWork work;
  private final FreezeCollectionTargets targets;
  private final FfvbRoleGrants grants;
  private final FfvbAccess access;
  private final FfvbRetries retries;
  private final CollectionCadence cadence;
  private final FfvbDispatchMetrics metrics;
  private final Clock clock;
  private final MeterRegistry meters;

  public record Group(ControlWork control, List<Demand> needs) {}

  public record Evaluation(
      Instant evaluatedAt,
      Instant nextDueAt,
      FfvbAccess.Status access,
      List<Group> controls,
      List<Candidate> validations) {}

  @Transactional
  public Evaluation evaluate(UUID incarnationId) {
    try {
      return project(work.snapshot(incarnationId));
    } catch (RuntimeException failure) {
      metrics.unavailable();
      throw failure;
    }
  }

  private Evaluation project(ReadCollectionWork.Snapshot snapshot) {
    Instant now = clock.instant();
    FfvbAdmissionMetrics admission = new FfvbAdmissionMetrics(meters, now);
    List<Group> groups = new ArrayList<>();
    Instant next = null;
    for (int i = 0; i < snapshot.configuration().size(); i++) {
      Control control = snapshot.configuration().get(i);
      if (control.family() != CollectionFamilyEnum.FFVB
          && control.family() != CollectionFamilyEnum.CLUB_SHEETS) {
        continue;
      }
      ControlWork context = snapshot.work().controls().get(i);
      CollectionSeasonView season =
          control.seasonId() == null ? null : snapshot.seasons().get(control.seasonId());
      Cycle primary =
          context.runningCycleId() == null ? null : snapshot.cycles().get(context.runningCycleId());
      if (context.seasonState() == CollectionSeasonStateEnum.CLOSED
          || !eligible(control, primary)) {
        continue;
      }
      List<Demand> needs = forControl(control, season, primary, now, admission);
      groups.add(new Group(context, needs));
      for (Demand demand : needs) {
        admission.due(demand);
        for (FfvbDeadline due : demand.deadlines()) {
          Instant wake =
              demand.retryAt() != null && demand.retryAt().isAfter(due.at())
                  ? demand.retryAt()
                  : due.at();
          if (!demand.committed() && wake.isAfter(now) && (next == null || wake.isBefore(next))) {
            next = wake;
          }
        }
      }
    }
    List<Candidate> validations =
        snapshot.work().validations().stream()
            .filter(c -> c.provider() == CollectionProviderEnum.FFVB)
            .toList();
    Evaluation result = new Evaluation(now, next, access.status(), groups, validations);
    admission.record();
    metrics.evaluated(result);
    return result;
  }

  static boolean eligible(Control control, Cycle primary) {
    return control.enabled()
        || (primary != null && primary.mode() == CollectionModeEnum.INITIAL_IMPORT);
  }

  List<Demand> forControl(
      Control control,
      CollectionSeasonView season,
      Cycle primary,
      Instant now,
      FfvbAdmissionMetrics measure) {
    List<Demand> needs = needs(control, season, primary, now, measure);
    Map<Role, Instant> delayed = retries.deadlines(needs.stream().map(Demand::target).toList());
    if (delayed.isEmpty()) {
      return needs;
    }
    return needs.stream()
        .map(
            need ->
                new Demand(
                    need.target(),
                    need.deadlines(),
                    need.committed(),
                    delayed.get(new Role(need.target()))))
        .toList();
  }

  /** Explicit selections and the daily club run use only the remaining admitted targets. */
  private List<Demand> needs(
      Control control,
      CollectionSeasonView season,
      Cycle primary,
      Instant now,
      FfvbAdmissionMetrics measure) {
    if (control.family() == CollectionFamilyEnum.FFVB
        && (primary == null || primary.mode() == CollectionModeEnum.PERIODIC)) {
      return targets.ffvbDemand(control, season, now, measure);
    }
    if (primary == null) {
      return List.of();
    }
    return grants.unserved(control, season, primary).stream()
        .map(
            target ->
                new Demand(
                    target, List.of(cadence.admittedFfvb(target, primary.startedAt())), false))
        .toList();
  }
}
