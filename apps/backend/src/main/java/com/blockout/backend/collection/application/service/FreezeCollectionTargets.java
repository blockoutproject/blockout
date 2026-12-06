package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionAttempt;
import com.blockout.backend.collection.application.model.CollectionStageMapper;
import com.blockout.backend.collection.application.model.CollectionState.Control;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.CollectionState.UnfinishedFfvbTarget;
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
import com.blockout.backend.sporting.application.model.SportingViews.CollectionSeasonView;
import com.blockout.backend.sporting.application.service.ReadSportingAcquisition;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.hc.core5.net.URIBuilder;
import org.springframework.stereotype.Service;

/**
 * Freezes current eligible targets in bounded owner pages, keeping personal locality out of
 * snapshots.
 */
@Service
@RequiredArgsConstructor
public class FreezeCollectionTargets {
  private static final Duration COMPETITION_TICK = Duration.ofMinutes(5);
  private static final Duration SET_POINTS_WAIT = Duration.ofMinutes(5);
  private static final Duration SET_POINTS_WINDOW = Duration.ofMinutes(15);
  private static final Duration SET_POINTS_OVERRUN_CAP = Duration.ofMinutes(30);

  private final CollectionStore store;
  private final CollectionWorkMapper mapper;
  private final ReadSportingAcquisition acquisitionReads;
  private final ReadClubAcquisition clubs;
  private final CollectionStageMapper stages;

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
        cycle, control, season, null, missingPointsAfter(cycle, previous, previousFast));
  }

  /**
   * Freezes fast and missing-point FFVB reads that can run alongside the existing passage.
   *
   * @param cycle new periodic follow-up
   * @param control current authorized FFVB control
   * @param season locked active season
   * @param primary existing running periodic passage
   */
  @org.springframework.transaction.annotation.Transactional(
      propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
  public void freezeFastFfvb(
      Cycle cycle, Control control, CollectionSeasonView season, Cycle primary) {
    Set<UUID> discoveringBindings = new HashSet<>();
    Set<URI> publications = new HashSet<>();
    Set<AttemptKey> scopes = new HashSet<>();
    for (UnfinishedFfvbTarget target : store.unfinishedFfvbTargets(primary)) {
      if (target.kind() == CollectionTargetKindEnum.DISCOVERY) {
        // Discovery uses the source binding as its scope.
        discoveringBindings.add(target.scopeId());
      } else {
        publications.add(ffvbPublication(target.url()));
        scopes.add(new AttemptKey(target.scopeId(), stages.toStage(target.kind())));
      }
    }
    Predicate<Target> unclaimed =
        target ->
            !discoveringBindings.contains(target.sourceBindingId())
                && !scopes.contains(new AttemptKey(target.scopeId(), stages.toStage(target.kind())))
                && !publications.contains(ffvbPublication(target.url()));
    if (freezeCompetition(
            cycle, control, season, unclaimed, cycle.startedAt().minus(SET_POINTS_WINDOW))
        == 0) {
      throw invalid();
    }
  }

  private URI ffvbPublication(String url) {
    try {
      // Match the complete-calendar URI used by the FFVB collector for publication sharing.
      return new URIBuilder(url).setParameter("calend", "COMPLET").build();
    } catch (URISyntaxException invalidUrl) {
      throw invalid();
    }
  }

  private int freezeCompetition(
      Cycle cycle,
      Control control,
      CollectionSeasonView season,
      Predicate<Target> overlappingSelection,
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
    Instant missingPointsThrough =
        missingPointsAfter == null ? null : cycle.startedAt().minus(SET_POINTS_WAIT);
    int selected = 0;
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
      if (overlappingSelection == null) {
        retainScheduled(
            cycle, withAttempts(control, List.of(mapper.toDiscoveryTarget(source, season))));
      }
      if (!initialImport && !CollectionLifecycle.activeOrSeasonless(season)) {
        continue;
      }
      UUID afterPool = null;
      while (true) {
        List<AcquisitionReference> references =
            acquisitionReads.acquisitionPools(
                season.id(),
                provider,
                source.organizerReference(),
                initialImport,
                cycle.startedAt(),
                afterPool,
                missingPointsAfter,
                missingPointsThrough);
        if (references.isEmpty()) {
          break;
        }
        List<Target> pools =
            references.stream()
                .map(reference -> mapper.toTarget(reference, source, season))
                .toList();
        if (overlappingSelection != null) {
          pools = pools.stream().filter(overlappingSelection).toList();
        }
        pools = withAttempts(control, pools);
        List<Target> scheduled =
            retainScheduled(
                cycle,
                pools,
                missingPointsSince(references),
                missingPointsAfter,
                overlappingSelection != null);
        selected += scheduled.size();
        if (provider == CollectionProviderEnum.LNV) {
          Set<UUID> scorePools = new HashSet<>();
          scheduled.stream()
              .filter(target -> target.kind() == CollectionTargetKindEnum.CALENDAR)
              .map(Target::poolId)
              .forEach(scorePools::add);
          Set<UUID> poolIds =
              references.stream().map(AcquisitionReference::poolId).collect(Collectors.toSet());
          UUID afterDetailPool = null;
          UUID afterMatch = null;
          while (true) {
            List<AcquisitionReference> details =
                acquisitionReads.acquisitionDetails(
                    poolIds, cycle.startedAt(), afterDetailPool, afterMatch);
            if (details.isEmpty()) {
              break;
            }
            List<Target> detailTargets =
                withAttempts(
                    control,
                    details.stream()
                        .map(reference -> mapper.toTarget(reference, source, season))
                        .toList());
            retainScheduled(
                    cycle, detailTargets, missingPointsSince(details), missingPointsAfter, false)
                .stream()
                .map(Target::poolId)
                .forEach(scorePools::add);
            AcquisitionReference lastMatch = details.getLast();
            afterDetailPool = lastMatch.poolId();
            afterMatch = lastMatch.matchId();
          }
          if (cycle.mode() == CollectionModeEnum.PERIODIC) {
            store.addTargets(
                cycle.id(),
                pools.stream()
                    .filter(target -> target.kind() == CollectionTargetKindEnum.STANDINGS)
                    .filter(
                        target ->
                            scorePools.contains(target.poolId()) && !due(target, cycle.startedAt()))
                    .map(target -> target.toBuilder().afterFinalScoreOnly(true).build())
                    .toList());
          }
        }
        afterPool = references.getLast().poolId();
      }
    }
    return selected;
  }

  /** Applies the control's exact selection and attaches evidence used for scheduling. */
  private List<Target> withAttempts(Control control, List<Target> targets) {
    Map<AttemptKey, CollectionAttempt> attempts =
        store
            .attempts(control.id(), targets.stream().map(Target::scopeId).distinct().toList())
            .stream()
            .collect(
                Collectors.toMap(
                    attempt -> new AttemptKey(attempt.scopeId(), attempt.stage()),
                    Function.identity()));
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
    return retainScheduled(cycle, targets, Map.of(), null, false);
  }

  /** Persists the selected work and its initial-import coverage. */
  private List<Target> retainScheduled(
      Cycle cycle,
      List<Target> targets,
      Map<UUID, Instant> missingPointsSince,
      Instant missingPointsAfter,
      boolean overlapping) {
    List<Target> selected = new ArrayList<>();
    for (Target target : targets) {
      if (cycle.mode() != CollectionModeEnum.PERIODIC
          || ((!overlapping || target.fastWindowEndsAt() != null)
              && due(target, cycle.startedAt()))) {
        selected.add(target);
      } else if (dueForMissingPoints(
          target,
          missingPointsSince.get(target.scopeId()),
          missingPointsAfter,
          cycle.startedAt())) {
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

  /** The retained passage can contribute a grace period only to its first replacement. */
  private Instant missingPointsAfter(Cycle cycle, Cycle previous, Cycle previousFast) {
    if (cycle.mode() != CollectionModeEnum.PERIODIC) {
      return null;
    }
    Instant now = cycle.startedAt();
    Instant ordinary = now.minus(SET_POINTS_WINDOW);
    if (previous == null
        || previous.mode() != CollectionModeEnum.PERIODIC
        || previous.completedAt() == null
        || previous.startedAt().isAfter(ordinary)
        || (previousFast != null && previousFast.completedAt() == null)) {
      return ordinary;
    }
    Instant releasedAt = previous.completedAt();
    if (previousFast != null && previousFast.completedAt().isAfter(releasedAt)) {
      releasedAt = previousFast.completedAt();
    }
    if (competitionOpportunity(now) > competitionOpportunity(releasedAt) + 1) {
      return ordinary;
    }
    Instant sincePassageStart = previous.startedAt().minus(1, ChronoUnit.MICROS);
    Instant capped = now.minus(SET_POINTS_OVERRUN_CAP);
    return sincePassageStart.isBefore(capped) ? capped : sincePassageStart;
  }

  /** A recorded sporting attempt after the wait consumes this result's one extra opportunity. */
  private boolean dueForMissingPoints(
      Target target, Instant missingSince, Instant missingPointsAfter, Instant now) {
    if (missingSince == null
        || missingPointsAfter == null
        || !missingSince.isAfter(missingPointsAfter)
        || (target.kind() != CollectionTargetKindEnum.CALENDAR
            && target.kind() != CollectionTargetKindEnum.DETAILS)) {
      return false;
    }
    Instant eligibleAt = missingSince.plus(SET_POINTS_WAIT);
    Instant lastAttempt =
        target.kind() == CollectionTargetKindEnum.DETAILS
            ? target.lastSportingDetailAttemptAt()
            : target.lastAttemptAt();
    return !now.isBefore(eligibleAt)
        && (lastAttempt == null
            || (lastAttempt.isBefore(eligibleAt)
                && competitionOpportunity(now) > competitionOpportunity(lastAttempt)));
  }

  /**
   * Selects attempted competition work only at its scheduled cadence opportunity, allowing
   * admission delay within the current five-minute poll. Read duration never shifts that schedule,
   * and missed opportunities are skipped. Seasonless work retains its full actual-attempt delay.
   *
   * @param target qualified target with actual prior attempt
   * @param now current admission instant
   * @return whether its current cadence is due; a never-attempted target is immediately eligible
   */
  static boolean due(Target target, Instant now) {
    if (target.lastAttemptAt() == null) {
      return true;
    }
    Duration cadence =
        switch (target.kind()) {
          case DISCOVERY -> Duration.ofMinutes(30);
          case CALENDAR, STANDINGS ->
              Duration.ofMinutes(target.fastWindowEndsAt() == null ? 30 : 5);
          case DETAILS -> Duration.ofMinutes(target.fastWindowEndsAt() == null ? 60 : 5);
          case CLUB_SHEET -> Duration.ofDays(1);
          case GEOCODING -> Duration.ofHours(1);
        };
    if (target.kind() == CollectionTargetKindEnum.CLUB_SHEET
        || target.kind() == CollectionTargetKindEnum.GEOCODING) {
      return !now.isBefore(target.lastAttemptAt().plus(cadence));
    }
    long opportunities = cadence.dividedBy(COMPETITION_TICK);
    long phase = 0;
    if (target.provider() == CollectionProviderEnum.FFVB
        && target.fastWindowEndsAt() == null
        && (target.kind() == CollectionTargetKindEnum.CALENDAR
            || target.kind() == CollectionTargetKindEnum.STANDINGS)) {
      // The qualified calendar and standings URI is the shared resource key, including for rounds.
      phase = Math.floorMod(target.url().hashCode(), opportunities);
    } else if (target.provider() == CollectionProviderEnum.LNV
        && target.kind() == CollectionTargetKindEnum.DETAILS
        && target.fastWindowEndsAt() == null) {
      phase = Math.floorMod(target.scopeId().hashCode(), opportunities);
    }
    long opportunity = competitionOpportunity(now);
    long lastAttempt = competitionOpportunity(target.lastAttemptAt());
    return Math.floorMod(opportunity, opportunities) == phase && opportunity > lastAttempt;
  }

  private static long competitionOpportunity(Instant at) {
    return Math.floorDiv(at.getEpochSecond(), COMPETITION_TICK.toSeconds());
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
