package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.infrastructure.persistence.FfvbCheckEntity;
import com.blockout.backend.collection.infrastructure.persistence.FfvbCheckRepository;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.sporting.application.model.SportingPublicationChange;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Retains only the FFVB evidence needed for post-final checks, independently of cycle retention.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class FfvbChecks {
  private static final Duration CONFIRMATION = Duration.ofMinutes(4);
  private static final List<Duration> STANDINGS =
      List.of(CONFIRMATION, Duration.ofMinutes(12), Duration.ofMinutes(30));

  private final FfvbCheckRepository checks;

  /** Record accepted changes synchronously, under the same collection lock and transaction. */
  @EventListener
  void record(SportingPublicationChange change) {
    if (change.provider() != CollectionProviderEnum.FFVB) {
      return;
    }
    // Compare the same HTML read across separate transactions at database precision.
    Instant observed = change.context().observedAt().truncatedTo(ChronoUnit.MICROS);
    switch (change.kind()) {
      case POOL_WITHDRAWN -> checks.deleteById(change.poolId());
      case OFFICIAL_STANDINGS -> resolveTable(change.poolId(), observed);
      case FINAL_RESULT -> recordFinal(change.poolId(), change.context().cycleId(), observed);
    }
  }

  /** An earlier HTML read cannot settle a result from a later CSV export. */
  private void resolveTable(UUID poolId, Instant observed) {
    FfvbCheckEntity state = checks.findById(poolId).orElse(null);
    if (state != null
        && state.getDoubtSince() != null
        && state.getFinalChanges().stream().noneMatch(time -> time.isAfter(observed))) {
      state.setDoubtSince(null);
    }
  }

  private void recordFinal(UUID poolId, UUID cycleId, Instant observed) {
    FfvbCheckEntity state = checks.findById(poolId).orElse(null);
    if (state == null) {
      checks.save(new FfvbCheckEntity(poolId, observed));
      return;
    }
    if (!state.getFinalChanges().add(observed)) {
      return;
    }
    // A GET preceding a deadline can finish after it, especially when it requires an export.
    if (state.getFinalChanges().stream()
        .anyMatch(time -> !time.plus(CONFIRMATION).isAfter(observed))) {
      Instant start = checks.lastVerifiedStart(cycleId, poolId, CollectionStageEnum.CALENDAR);
      if (start != null) {
        state.getFinalChanges().removeIf(time -> !time.plus(CONFIRMATION).isAfter(start));
      }
    }

    Instant first = state.getDoubtSince();
    if (first == null) {
      state.setDoubtSince(observed);
      return;
    }
    Instant deadline = first.plus(STANDINGS.getLast());
    if (!observed.isBefore(deadline)) {
      Instant start = checks.lastVerifiedStart(cycleId, poolId, CollectionStageEnum.STANDINGS);
      if (start != null && !start.isBefore(deadline)) {
        state.setDoubtSince(observed);
      }
    }
  }

  /** Load one admission page with its calendar timestamps before leaving the transaction. */
  Map<UUID, Pending> pending(List<UUID> poolIds) {
    Map<UUID, Pending> result = new HashMap<>();
    for (FfvbCheckEntity state : checks.findByPoolIdIn(poolIds)) {
      result.put(state.getPoolId(), new Pending(state.getDoubtSince(), state.getFinalChanges()));
    }
    return result;
  }

  record Check(Instant at, Duration interval) {}

  /** A resolved or exhausted table check does not cancel an independent calendar check. */
  record Pending(Instant doubtSince, Set<Instant> finalChanges) {
    Pending {
      finalChanges = Set.copyOf(finalChanges);
    }

    /** Only deadlines elapsed by the start of a useful, verified read are covered. */
    Check next(CollectionTargetKindEnum role, Instant verifiedStart) {
      if (role == CollectionTargetKindEnum.CALENDAR) {
        return finalChanges.stream()
            .map(time -> time.plus(CONFIRMATION))
            .filter(at -> verifiedStart == null || at.isAfter(verifiedStart))
            .min(Instant::compareTo)
            .map(at -> new Check(at, CONFIRMATION))
            .orElse(null);
      }
      if (role == CollectionTargetKindEnum.STANDINGS && doubtSince != null) {
        Duration previous = Duration.ZERO;
        for (Duration offset : STANDINGS) {
          Instant at = doubtSince.plus(offset);
          if (verifiedStart == null || at.isAfter(verifiedStart)) {
            return new Check(at, offset.minus(previous));
          }
          previous = offset;
        }
      }
      return null;
    }
  }
}
