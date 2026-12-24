package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionAttempt;
import com.blockout.backend.collection.application.model.CollectionStageMapper;
import com.blockout.backend.collection.application.model.CollectionState.Control;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.FfvbPublication;
import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.CollectionWorkMapper;
import com.blockout.backend.collection.application.model.InitialCoverage;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import com.blockout.backend.sporting.application.model.AcquisitionReference;
import com.blockout.backend.sporting.application.model.AcquisitionWindow;
import com.blockout.backend.sporting.application.model.SportingViews.CollectionSeasonView;
import com.blockout.backend.sporting.application.service.ReadSportingAcquisition;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Freezes current eligible targets in bounded owner pages, keeping personal locality out of
 * snapshots.
 */
@Service
@RequiredArgsConstructor
public class FreezeCollectionTargets {
  private final CollectionStore store;
  private final CollectionWorkMapper mapper;
  private final ReadSportingAcquisition acquisitionReads;
  private final ReadClubAcquisition clubs;
  private final CollectionStageMapper stages;
  private final CollectionCadence cadence;
  private final FfvbChecks checks;
  private final MeterRegistry meters;

  /**
   * Persists the due or explicitly requested scope inside the admission transaction. Mutable club
   * and pool eligibility advances by identity so changes behind a visited boundary cannot repeat or
   * skip retained resources; newly eligible earlier identities wait for the next admission.
   *
   * @param cycle current admitted context, not yet returned to the collector
   * @param control locked family and exact pending selections
   * @param season locked canonical season, absent for the two seasonless families
   * @param previous previous primary passage, when present
   * @param previousFast previous overlapping publication passage, when present
   * @throws CollectionConflictException when the selected family or source configuration is invalid
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public void freeze(
      Cycle cycle,
      Control control,
      CollectionSeasonView season,
      Cycle previous,
      Cycle previousFast) {
    if (season == null) {
      if (control.family() != CollectionFamilyEnum.CLUB_SHEETS
          && control.family() != CollectionFamilyEnum.GEOCODING) {
        throw CollectionConflictException.invalidContext();
      }
      UUID afterClub = null;
      while (true) {
        ReadClubAcquisition.TargetBatch references =
            clubs.targets(control, cycle.mode() != CollectionModeEnum.PERIODIC, afterClub);
        if (references.lastClubId() == null) {
          break;
        }
        retainDue(cycle, references.items());
        afterClub = references.lastClubId();
      }
      return;
    }
    freezeCompetition(
        cycle,
        control,
        season,
        null,
        CollectionCadence.missingPointsAfter(cycle, previous, previousFast));
  }

  /**
   * Freezes only due publications that can run alongside the existing periodic passage.
   *
   * @param cycle new periodic follow-up
   * @param control current authorized competition control
   * @param season locked active season
   * @param primary existing running periodic passage
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public void freezeFollowUp(
      Cycle cycle, Control control, CollectionSeasonView season, Cycle primary) {
    if (freezeCompetition(
            cycle,
            control,
            season,
            primary,
            CollectionCadence.missingPointsAfter(cycle.startedAt()))
        == 0) {
      throw CollectionConflictException.invalidContext();
    }
  }

  private int freezeCompetition(
      Cycle cycle,
      Control control,
      CollectionSeasonView season,
      Cycle primary,
      Instant missingPointsAfter) {
    CollectionProviderEnum provider = control.competitionProvider();
    if (provider == null) {
      throw CollectionConflictException.invalidContext();
    }
    CompetitionPolicy policy = CompetitionPolicy.forProvider(provider);
    FollowUpReservations followUp = primary == null ? null : policy.reservations(store, primary);
    boolean initialImport = cycle.mode() == CollectionModeEnum.INITIAL_IMPORT;
    List<Source> sources =
        initialImport
            ? store.sources(season.id()).stream()
                .filter(source -> source.provider() == provider)
                .filter(source -> control.sourceBindingIds().contains(source.id()))
                .toList()
            : store.ordinarySources(season.id(), provider);
    if (sources.isEmpty()
        || (initialImport && sources.size() != control.sourceBindingIds().size())) {
      throw CollectionConflictException.invalidContext();
    }
    Map<String, Source> bindings = new LinkedHashMap<>();
    for (Source candidate : sources) {
      Source source;
      if (!candidate.hasQualifiedReference()) {
        throw CollectionConflictException.invalidContext();
      }
      if (!candidate.locked()) {
        CollectionRevision.requireAdvance(candidate.revision());
        source = store.lockAcceptedSource(candidate);
      } else {
        source = candidate;
      }
      if (followUp == null || !followUp.discoveringBindings().contains(source.id())) {
        bindings.put(source.organizerReference(), source);
      }
    }
    if (followUp == null) {
      List<Target> discovery =
          bindings.values().stream()
              .map(source -> mapper.toDiscoveryTarget(source, season))
              .toList();
      Map<AttemptKey, CollectionAttempt> attempts =
          readAttempts(control, discovery.stream().map(Target::scopeId).toList());
      List<Target> selected = new ArrayList<>();
      for (Target target : discovery) {
        if (requested(control, target)) {
          CollectionAttempt evidence = attempt(target, attempts);
          Target menu = withAttempt(target, evidence);
          if (cycle.mode() == CollectionModeEnum.PERIODIC) {
            menu =
                cadence.discovery(menu, cycle.startedAt(), evidence != null && evidence.complete());
          }
          if (menu != null) {
            selected.add(menu);
          }
        }
      }
      persist(cycle, selected);
    }
    if (bindings.isEmpty() || (!initialImport && !CollectionLifecycle.activeOrSeasonless(season))) {
      return 0;
    }
    PointsWindow points =
        missingPointsAfter == null
            ? PointsWindow.ALL
            : new PointsWindow(
                missingPointsAfter, CollectionCadence.missingPointsThrough(cycle.startedAt()));
    AcquisitionWindow window = cadence.window(provider, cycle.startedAt());
    Passage passage = new Passage(cycle, control, followUp, bindings, season, window, points);
    policy.select(passage);
    return passage.selected;
  }

  FfvbSharing sharing(Map<String, Source> bindings, CollectionSeasonView season) {
    List<FfvbPublication> proofs =
        store.ffvbPublications(bindings.values().stream().map(Source::id).toList());
    Set<UUID> pools = proofs.stream().map(FfvbPublication::poolId).collect(Collectors.toSet());
    Set<String> sharedUrls =
        proofs.stream().map(FfvbPublication::sharedUrl).collect(Collectors.toSet());
    return new FfvbSharing(
        proofs,
        pools.isEmpty()
            ? Map.of()
            : acquisitionReads.ffvbPools(season.id(), bindings.keySet(), pools, sharedUrls));
  }

  /** One admission's authorized bindings, timing and bounded evidence lookups. */
  @RequiredArgsConstructor
  final class Passage {
    private final Cycle cycle;
    private final Control control;
    private final FollowUpReservations followUp;
    private final Map<String, Source> bindings;
    private final CollectionSeasonView season;
    private final AcquisitionWindow window;
    private final PointsWindow points;
    private int selected;

    boolean periodic() {
      return cycle.mode() == CollectionModeEnum.PERIODIC;
    }

    boolean overlapping() {
      return followUp != null;
    }

    boolean free(Target target) {
      return followUp == null || followUp.free().test(target);
    }

    boolean due(Target target) {
      return !periodic() || cadence.due(target, cycle.startedAt());
    }

    Instant now() {
      return cycle.startedAt();
    }

    CompetitionScheduleProperties.Ffvb ffvb() {
      return cadence.ffvb();
    }

    Map<UUID, FfvbChecks.Pending> checks(List<AcquisitionReference> references) {
      return periodic()
          ? checks.pending(
              references.stream().map(AcquisitionReference::poolId).distinct().toList())
          : Map.of();
    }

    FfvbSharing ffvbSharing() {
      return sharing(bindings, season);
    }

    FfvbAdmissionMetrics ffvbDemand() {
      return new FfvbAdmissionMetrics(meters, now(), bindings);
    }

    /** Advances by the last visited pool even when the policy selects no work on a page. */
    void pools(Set<UUID> sharedWithPoints, Consumer<List<AcquisitionReference>> select) {
      UUID afterPool = null;
      while (true) {
        List<AcquisitionReference> references =
            acquisitionReads.acquisitionPools(
                season.id(),
                control.competitionProvider(),
                bindings.keySet(),
                cycle.mode() == CollectionModeEnum.INITIAL_IMPORT,
                window,
                afterPool,
                points.after(),
                points.through(),
                sharedWithPoints);
        if (references.isEmpty()) {
          return;
        }
        afterPool = references.getLast().poolId();
        select.accept(references);
      }
    }

    PointsWindow points() {
      return points;
    }

    boolean missingPointsDue(Instant missingSince, Instant lastAttempt) {
      return CollectionCadence.dueForMissingPoints(
          lastAttempt, missingSince, points.after(), cycle.startedAt());
    }

    /** FFVB also needs attempt evidence to distinguish overdue reservations from future work. */
    List<Candidate> candidates(List<AcquisitionReference> references) {
      List<Candidate> candidates = new ArrayList<>();
      Set<UUID> scopes = new LinkedHashSet<>();
      for (AcquisitionReference reference : references) {
        Target target =
            mapper.toTarget(
                reference, bindings.get(reference.poolKey().organizerReference()), season);
        if (requested(control, target)) {
          boolean free = free(target);
          candidates.add(new Candidate(target, reference, free, null));
          if (free || target.provider() == CollectionProviderEnum.FFVB) {
            scopes.add(target.scopeId());
          }
        }
      }
      if (!scopes.isEmpty()) {
        Map<AttemptKey, CollectionAttempt> attempts = readAttempts(control, List.copyOf(scopes));
        candidates.replaceAll(
            candidate -> candidate.withAttempt(attempt(candidate.target(), attempts)));
      }
      return candidates;
    }

    void details(Set<UUID> pools, PointsWindow restrictTo, Consumer<List<Candidate>> select) {
      UUID afterPool = null;
      UUID afterMatch = null;
      while (!pools.isEmpty()) {
        List<AcquisitionReference> details =
            acquisitionReads.acquisitionDetails(
                pools, window, afterPool, afterMatch, restrictTo.after(), restrictTo.through());
        if (details.isEmpty()) {
          break;
        }
        select.accept(candidates(details));
        AcquisitionReference last = details.getLast();
        afterPool = last.poolId();
        afterMatch = last.matchId();
      }
    }

    void retain(List<Target> targets) {
      persist(cycle, targets);
      selected += targets.size();
    }
  }

  record PointsWindow(Instant after, Instant through) {
    static final PointsWindow ALL = new PointsWindow(null, null);
  }

  record Candidate(
      Target target, AcquisitionReference reference, boolean free, CollectionAttempt attempt) {
    Candidate withAttempt(CollectionAttempt evidence) {
      return evidence == null
          ? this
          : new Candidate(
              FreezeCollectionTargets.withAttempt(target, evidence), reference, free, evidence);
    }
  }

  Map<AttemptKey, CollectionAttempt> readAttempts(Control control, List<UUID> scopeIds) {
    return store.attempts(control.id(), scopeIds).stream()
        .collect(
            Collectors.toMap(
                attempt -> new AttemptKey(attempt.scopeId(), attempt.stage()),
                Function.identity()));
  }

  private boolean requested(Control control, Target target) {
    return control.scopeIds().isEmpty() || control.scopeIds().contains(target.scopeId());
  }

  CollectionAttempt attempt(Target target, Map<AttemptKey, CollectionAttempt> attempts) {
    return attempts.get(new AttemptKey(target.scopeId(), stages.toStage(target.kind())));
  }

  static Target withAttempt(Target target, CollectionAttempt attempt) {
    return attempt == null
        ? target
        : target.toBuilder()
            .lastAttemptAt(attempt.lastAttemptAt())
            .lastSuccessAt(attempt.lastSuccessAt())
            .build();
  }

  private void retainDue(Cycle cycle, List<Target> targets) {
    persist(
        cycle,
        targets.stream()
            .filter(
                target ->
                    cycle.mode() != CollectionModeEnum.PERIODIC
                        || cadence.due(target, cycle.startedAt()))
            .toList());
  }

  /** Persists the selected work and its initial-import coverage. */
  private void persist(Cycle cycle, List<Target> selected) {
    store.addTargets(cycle.id(), selected);
    if (cycle.mode() == CollectionModeEnum.INITIAL_IMPORT) {
      for (Target target : selected) {
        for (CollectionPhaseEnum phase : CollectionPhaseEnum.values()) {
          store.saveInitialCoverage(
              new InitialCoverage(
                  target.sourceBindingId(),
                  target.scopeId(),
                  stages.toStage(target.kind()),
                  phase,
                  InitialCoverage.Status.REQUESTED,
                  cycle.id(),
                  cycle.cycleOrder(),
                  0,
                  null,
                  null));
        }
      }
    }
  }

  /** Scope/stage distinguishes independent actual attempts in one bounded lookup. */
  record AttemptKey(UUID scopeId, CollectionStageEnum stage) {}
}
