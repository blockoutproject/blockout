package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionAttempt;
import com.blockout.backend.collection.application.model.CollectionStageMapper;
import com.blockout.backend.collection.application.model.CollectionState.Control;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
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
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.sporting.application.model.AcquisitionReference;
import com.blockout.backend.sporting.application.model.AcquisitionWindow;
import com.blockout.backend.sporting.application.model.SportingViews.CollectionSeasonView;
import com.blockout.backend.sporting.application.service.ReadSportingAcquisition;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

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

  /**
   * Persists the due or explicitly requested scope inside the admission transaction. Mutable club
   * and pool eligibility advances by identity so changes behind a visited boundary cannot repeat or
   * skip retained resources; newly eligible earlier identities wait for the next admission.
   *
   * @param cycle current admitted context, not yet returned to the collector
   * @param control locked family and exact pending selections
   * @param season locked canonical season, absent for the two seasonless families
   * @param previous previous primary passage, when present
   * @param previousFast previous overlapping FFVB passage, when present
   * @throws CollectionConflictException when the selected family or source configuration is invalid
   */
  @org.springframework.transaction.annotation.Transactional(
      propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
  public void freeze(
      Cycle cycle,
      Control control,
      CollectionSeasonView season,
      Cycle previous,
      Cycle previousFast) {
    if (season == null) {
      if (control.family() != CollectionFamilyEnum.CLUB_SHEETS
          && control.family() != CollectionFamilyEnum.GEOCODING) {
        throw invalid();
      }
      UUID afterClub = null;
      while (true) {
        ReadClubAcquisition.TargetBatch references =
            clubs.targets(control, cycle.mode() != CollectionModeEnum.PERIODIC, afterClub);
        if (references.lastClubId() == null) {
          break;
        }
        retainScheduled(cycle, references.items());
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
  @org.springframework.transaction.annotation.Transactional(
      propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
  public void freezeFollowUp(
      Cycle cycle, Control control, CollectionSeasonView season, Cycle primary) {
    FollowUpReservations reservations =
        FollowUpReservations.forPrimary(store, control.competitionProvider(), primary);
    if (freezeCompetition(
            cycle,
            control,
            season,
            reservations,
            CollectionCadence.missingPointsAfter(cycle.startedAt()))
        == 0) {
      throw invalid();
    }
  }

  /** FFVB can only reuse the selected export's own page. LNV has a separate table read. */
  private void retainConditionalStandings(
      Cycle cycle,
      List<Target> pools,
      Set<UUID> scheduledStandings,
      Map<UUID, Target> scoreSources) {
    List<Target> conditional = new ArrayList<>();
    for (Target table : pools) {
      if (table.kind() != CollectionTargetKindEnum.STANDINGS
          || scheduledStandings.contains(table.poolId())) {
        continue;
      }
      Target source = scoreSources.get(table.poolId());
      if (source != null
          && (table.provider() == CollectionProviderEnum.LNV
              || SourceReference.ffvbPublication(table.url())
                  .equals(SourceReference.ffvbPublication(source.url())))) {
        conditional.add(table.toBuilder().afterFinalScoreOnly(true).build());
      }
    }
    store.addTargets(cycle.id(), conditional);
  }

  private int freezeCompetition(
      Cycle cycle,
      Control control,
      CollectionSeasonView season,
      FollowUpReservations followUp,
      Instant missingPointsAfter) {
    CollectionProviderEnum provider = control.competitionProvider();
    if (provider == null) {
      throw invalid();
    }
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
      throw invalid();
    }
    Map<String, Source> bindings = new LinkedHashMap<>();
    for (Source candidate : sources) {
      Source source;
      if (!candidate.hasQualifiedReference()) {
        throw invalid();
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
      retainScheduled(cycle, withAttempts(control, discovery));
    }
    if (bindings.isEmpty() || (!initialImport && !CollectionLifecycle.activeOrSeasonless(season))) {
      return 0;
    }
    Function<AcquisitionReference, Target> toTarget =
        reference ->
            mapper.toTarget(
                reference, bindings.get(reference.poolKey().organizerReference()), season);
    Instant missingPointsThrough =
        missingPointsAfter == null
            ? null
            : CollectionCadence.missingPointsThrough(cycle.startedAt());
    AcquisitionWindow window = cadence.window(provider, cycle.startedAt());
    boolean periodicFfvb =
        provider == CollectionProviderEnum.FFVB && cycle.mode() == CollectionModeEnum.PERIODIC;
    int selected = 0;
    UUID afterPool = null;
    while (true) {
      List<AcquisitionReference> references =
          acquisitionReads.acquisitionPools(
              season.id(),
              provider,
              bindings.keySet(),
              initialImport,
              window,
              afterPool,
              missingPointsAfter,
              missingPointsThrough);
      if (references.isEmpty()) {
        break;
      }
      afterPool = references.getLast().poolId();
      List<Target> pools = references.stream().map(toTarget).toList();
      if (provider == CollectionProviderEnum.FFVB && followUp != null) {
        pools = pools.stream().filter(followUp.free()).toList();
        if (pools.isEmpty()) {
          continue;
        }
      }
      Map<AttemptKey, CollectionAttempt> attempts = readAttempts(control, pools);
      Map<UUID, Boolean> stability = periodicFfvb ? poolStability(references, attempts) : Map.of();
      pools = withAttempts(control, pools, attempts);
      boolean lnvFollowUp = provider == CollectionProviderEnum.LNV && followUp != null;
      List<Target> poolWork = pools;
      if (lnvFollowUp) {
        List<Target> freeCalendarsAndTables = followUp.freeLnvPools(pools);
        Set<UUID> dueCalendars =
            freeCalendarsAndTables.stream()
                .filter(target -> target.kind() == CollectionTargetKindEnum.CALENDAR)
                .filter(target -> cadence.due(target, cycle.startedAt(), false))
                .map(Target::poolId)
                .collect(Collectors.toSet());
        poolWork =
            freeCalendarsAndTables.stream()
                .filter(target -> dueCalendars.contains(target.poolId()))
                .toList();
      }
      List<Target> scheduled =
          retainScheduled(
              cycle,
              poolWork,
              missingPointsSince(references),
              missingPointsAfter,
              false,
              stability);
      selected += scheduled.size();
      Map<UUID, Target> scoreSources = new HashMap<>();
      Set<UUID> scheduledStandings = new HashSet<>();
      for (Target role : scheduled) {
        if (role.kind() == CollectionTargetKindEnum.CALENDAR) {
          scoreSources.put(role.poolId(), role);
        } else {
          scheduledStandings.add(role.poolId());
        }
      }
      if (provider == CollectionProviderEnum.LNV) {
        Set<UUID> reservedStandingsPools =
            lnvFollowUp
                ? pools.stream()
                    .filter(target -> target.kind() == CollectionTargetKindEnum.STANDINGS)
                    .filter(followUp.free().negate())
                    .map(Target::poolId)
                    .collect(Collectors.toSet())
                : Set.of();
        Set<UUID> poolIds =
            references.stream()
                .map(AcquisitionReference::poolId)
                .filter(poolId -> !reservedStandingsPools.contains(poolId))
                .collect(Collectors.toSet());
        UUID afterDetailPool = null;
        UUID afterMatch = null;
        while (!poolIds.isEmpty()) {
          List<AcquisitionReference> details =
              acquisitionReads.acquisitionDetails(
                  poolIds,
                  window,
                  afterDetailPool,
                  afterMatch,
                  lnvFollowUp ? missingPointsAfter : null,
                  lnvFollowUp ? missingPointsThrough : null);
          if (details.isEmpty()) {
            break;
          }
          List<Target> detailTargets =
              withAttempts(
                  control,
                  details.stream()
                      .map(toTarget)
                      .filter(target -> !lnvFollowUp || followUp.free().test(target))
                      .toList());
          List<Target> scheduledDetails =
              retainScheduled(
                  cycle,
                  detailTargets,
                  missingPointsSince(details),
                  missingPointsAfter,
                  lnvFollowUp,
                  Map.of());
          selected += scheduledDetails.size();
          scheduledDetails.forEach(target -> scoreSources.put(target.poolId(), target));
          AcquisitionReference lastMatch = details.getLast();
          afterDetailPool = lastMatch.poolId();
          afterMatch = lastMatch.matchId();
        }
      }
      if (cycle.mode() == CollectionModeEnum.PERIODIC && !scoreSources.isEmpty()) {
        retainConditionalStandings(cycle, pools, scheduledStandings, scoreSources);
      }
    }
    return selected;
  }

  /** The scope lookup includes both roles even if the primary passage reserved one of them. */
  private Map<UUID, Boolean> poolStability(
      List<AcquisitionReference> references, Map<AttemptKey, CollectionAttempt> attempts) {
    Map<UUID, Boolean> stability = new HashMap<>();
    for (AcquisitionReference reference : references) {
      if (reference.quietWindowEligible()) {
        CollectionAttempt attempt =
            attempts.get(new AttemptKey(reference.scopeId(), stages.toStage(reference.kind())));
        stability.merge(
            reference.poolId(), attempt != null && attempt.complete(), Boolean::logicalAnd);
      }
    }
    return stability;
  }

  private Map<AttemptKey, CollectionAttempt> readAttempts(Control control, List<Target> targets) {
    return store
        .attempts(control.id(), targets.stream().map(Target::scopeId).distinct().toList())
        .stream()
        .collect(
            Collectors.toMap(
                attempt -> new AttemptKey(attempt.scopeId(), attempt.stage()),
                Function.identity()));
  }

  private List<Target> withAttempts(Control control, List<Target> targets) {
    return withAttempts(control, targets, readAttempts(control, targets));
  }

  /** Applies the control's exact selection and attaches evidence used for scheduling. */
  private List<Target> withAttempts(
      Control control, List<Target> targets, Map<AttemptKey, CollectionAttempt> attempts) {
    return targets.stream()
        .filter(
            target -> control.scopeIds().isEmpty() || control.scopeIds().contains(target.scopeId()))
        .map(
            target -> {
              CollectionAttempt attempt =
                  attempts.get(new AttemptKey(target.scopeId(), stages.toStage(target.kind())));
              return attempt == null
                  ? target
                  : target.toBuilder()
                      .lastAttemptAt(attempt.lastAttemptAt())
                      .lastSuccessAt(attempt.lastSuccessAt())
                      .lastSportingDetailAttemptAt(attempt.lastSportingDetailAttemptAt())
                      .build();
            })
        .toList();
  }

  private Map<UUID, Instant> missingPointsSince(List<AcquisitionReference> references) {
    return references.stream()
        .filter(reference -> reference.missingSetPointsSince() != null)
        .collect(
            Collectors.toMap(
                AcquisitionReference::scopeId, AcquisitionReference::missingSetPointsSince));
  }

  private List<Target> retainScheduled(Cycle cycle, List<Target> targets) {
    return retainScheduled(cycle, targets, Map.of(), null, false, Map.of());
  }

  /** Persists the selected work and its initial-import coverage. */
  private List<Target> retainScheduled(
      Cycle cycle,
      List<Target> targets,
      Map<UUID, Instant> missingPointsSince,
      Instant missingPointsAfter,
      boolean pointsRequired,
      Map<UUID, Boolean> stability) {
    List<Target> selected = new ArrayList<>();
    for (Target target : targets) {
      boolean needsPoints =
          CollectionCadence.dueForMissingPoints(
              target,
              missingPointsSince.get(target.scopeId()),
              missingPointsAfter,
              cycle.startedAt());
      if (pointsRequired && !needsPoints) {
        continue;
      }
      if (cycle.mode() != CollectionModeEnum.PERIODIC
          || cadence.due(
              target, cycle.startedAt(), stability.getOrDefault(target.scopeId(), false))) {
        selected.add(target);
      } else if (needsPoints) {
        selected.add(target.toBuilder().pointsFollowUp(true).build());
      }
    }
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
    return selected;
  }

  /** Scope/stage distinguishes independent actual attempts in one bounded lookup. */
  private record AttemptKey(UUID scopeId, CollectionStageEnum stage) {}

  /**
   * Creates the canonical incomplete-configuration refusal.
   *
   * @return safe refusal for incomplete or conflicting acquisition configuration
   */
  private CollectionConflictException invalid() {
    return new CollectionConflictException("invalid-cycle-context");
  }
}
