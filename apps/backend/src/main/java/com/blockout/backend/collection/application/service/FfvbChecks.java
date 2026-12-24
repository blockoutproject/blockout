package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.infrastructure.persistence.FfvbCheckEntity;
import com.blockout.backend.collection.infrastructure.persistence.FfvbCheckRepository;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.sporting.application.model.SportingPublicationChange;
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
      case FINAL_RESULT -> recordFinal(change.poolId(), observed);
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

  private void recordFinal(UUID poolId, Instant observed) {
    FfvbCheckEntity state = checks.findById(poolId).orElse(null);
    if (state == null) {
      checks.save(new FfvbCheckEntity(poolId, observed));
      return;
    }
    // A later observation cannot prove when the calendar request started. Keep each change
    // independently and leave elapsed checks to the reader with verified start evidence.
    state.getFinalChanges().add(observed);
    if (state.getDoubtSince() == null) {
      state.setDoubtSince(observed);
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

  /** A resolved or exhausted table check does not cancel an independent calendar check. */
  record Pending(Instant doubtSince, Set<Instant> finalChanges) {
    Pending {
      finalChanges = Set.copyOf(finalChanges);
    }
  }
}
