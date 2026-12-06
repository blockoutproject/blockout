package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionAttempt;
import com.blockout.backend.collection.application.model.CollectionStageMapper;
import com.blockout.backend.collection.application.model.CollectionState.Control;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.CollectionState.UnfinishedPublicationTarget;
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
   * @throws CollectionConflictException when the selected family or source configuration is invalid
   */
  @org.springframework.transaction.annotation.Transactional(
      propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
  public void freeze(Cycle cycle, Control control, CollectionSeasonView season) {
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
    freezeCompetition(cycle, control, season, null);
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
    Set<UUID> discoveringBindings = new HashSet<>();
    List<UnfinishedPublicationTarget> unfinished = store.unfinishedPublicationTargets(primary);
    for (UnfinishedPublicationTarget target : unfinished) {
      if (target.kind() == CollectionTargetKindEnum.DISCOVERY) {
        // Discovery uses the source binding as its scope.
        discoveringBindings.add(target.scopeId());
      }
    }
    Predicate<Target> free =
        switch (control.competitionProvider()) {
          case FFVB -> freeFfvb(unfinished);
          case LNV -> freeLnv(primary.id());
        };
    if (freezeCompetition(
            cycle,
            control,
            season,
            free.and(target -> !discoveringBindings.contains(target.sourceBindingId())))
        == 0) {
      throw invalid();
    }
  }

  private Predicate<Target> freeFfvb(List<UnfinishedPublicationTarget> unfinished) {
    Set<URI> publications = new HashSet<>();
    Set<AttemptKey> scopes = new HashSet<>();
    for (UnfinishedPublicationTarget target : unfinished) {
      if (target.kind() != CollectionTargetKindEnum.DISCOVERY) {
        publications.add(ffvbPublication(target.url()));
        scopes.add(new AttemptKey(target.scopeId(), stages.toStage(target.kind())));
      }
    }
    return target ->
        !scopes.contains(new AttemptKey(target.scopeId(), stages.toStage(target.kind())))
            && !publications.contains(ffvbPublication(target.url()));
  }

  private Predicate<Target> freeLnv(UUID primaryId) {
    Set<UUID> pools = new HashSet<>();
    Set<URI> publications = new HashSet<>();
    store
        .lnvReservations(primaryId)
        .forEach(
            reservation -> {
              pools.add(reservation.poolId());
              if (reservation.url() != null) {
                publications.add(URI.create(reservation.url()));
              }
            });
    return target ->
        !pools.contains(target.poolId()) && !publications.contains(URI.create(target.url()));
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
      Cycle cycle, Control control, CollectionSeasonView season, Predicate<Target> followUp) {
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
      if (followUp == null) {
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
                afterPool);
        if (references.isEmpty()) {
          break;
        }
        List<Target> pools =
            references.stream()
                .map(reference -> mapper.toTarget(reference, source, season))
                .toList();
        if (followUp != null) {
          pools =
              provider == CollectionProviderEnum.LNV
                  ? freeLnvPools(pools, followUp)
                  : pools.stream().filter(followUp).toList();
        }
        pools = withAttempts(control, pools);
        if (provider == CollectionProviderEnum.LNV && followUp != null) {
          Set<UUID> dueCalendars =
              pools.stream()
                  .filter(target -> target.kind() == CollectionTargetKindEnum.CALENDAR)
                  .filter(target -> due(target, cycle.startedAt()))
                  .map(Target::poolId)
                  .collect(Collectors.toSet());
          pools = pools.stream().filter(target -> dueCalendars.contains(target.poolId())).toList();
        }
        List<Target> scheduled = retainScheduled(cycle, pools);
        selected += scheduled.size();
        if (provider == CollectionProviderEnum.LNV) {
          Set<UUID> scorePools = new HashSet<>();
          scheduled.stream()
              .filter(target -> target.kind() == CollectionTargetKindEnum.CALENDAR)
              .map(Target::poolId)
              .forEach(scorePools::add);
          if (followUp == null) {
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
              retainScheduled(cycle, detailTargets).stream()
                  .map(Target::poolId)
                  .forEach(scorePools::add);
              AcquisitionReference lastMatch = details.getLast();
              afterDetailPool = lastMatch.poolId();
              afterMatch = lastMatch.matchId();
            }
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

  /** A follow-up must keep the standings capability of each accepted calendar. */
  private List<Target> freeLnvPools(List<Target> targets, Predicate<Target> free) {
    Set<UUID> blocked =
        targets.stream().filter(free.negate()).map(Target::poolId).collect(Collectors.toSet());
    return targets.stream().filter(target -> !blocked.contains(target.poolId())).toList();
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
                      .build();
            })
        .toList();
  }

  /** Persists the ordinarily selected work and its initial-import coverage. */
  private List<Target> retainScheduled(Cycle cycle, List<Target> targets) {
    List<Target> selected =
        targets.stream()
            .filter(
                target ->
                    cycle.mode() != CollectionModeEnum.PERIODIC || due(target, cycle.startedAt()))
            .toList();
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
    long opportunitySeconds = Duration.ofMinutes(5).toSeconds();
    long opportunities = cadence.toSeconds() / opportunitySeconds;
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
    long opportunity = Math.floorDiv(now.getEpochSecond(), opportunitySeconds);
    long lastAttempt = Math.floorDiv(target.lastAttemptAt().getEpochSecond(), opportunitySeconds);
    return Math.floorMod(opportunity, opportunities) == phase && opportunity > lastAttempt;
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
