package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.backend.generated.ingestion.model.CollectionInterruptionReasonEnum;
import com.blockout.backend.generated.ingestion.model.SourceValidationStateEnum;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Ends the exact admitted cycle without changing its accepted observations. */
@Service
@RequiredArgsConstructor
public class InterruptCollectionCycle {
  private final CollectionCycleAccess cycleAccess;
  private final CollectionStore store;
  private final ChangeCollectionSourceState sourceChanges;

  /**
   * Records the actual end under the same fence as admitted writes, even after season closure.
   *
   * @param cycleId admitted control passage or candidate validation
   * @param incarnationId exact current runtime that admitted this cycle
   * @param interruptedAt actual end, normalized for terminal identity
   * @param reason bounded execution failure category
   * @return interrupted context; the identical retained terminal intent has no further effects
   * @throws CollectionConflictException when the context or terminal intent conflicts
   */
  @Transactional
  public Cycle interrupt(
      UUID cycleId,
      UUID incarnationId,
      Instant interruptedAt,
      CollectionInterruptionReasonEnum reason) {
    Objects.requireNonNull(reason);
    Cycle cycle = cycleAccess.lockForInterruption(cycleId, incarnationId);
    Instant endedAt = interruptedAt.truncatedTo(ChronoUnit.MICROS);
    if (cycle.state() == CollectionCycleStateEnum.INTERRUPTED
        && reason == cycle.interruptionReason()
        && endedAt.equals(cycle.completedAt())) {
      return cycle;
    }
    if (cycle.state() != CollectionCycleStateEnum.RUNNING || endedAt.isBefore(cycle.startedAt())) {
      throw CollectionConflictException.invalidContext();
    }
    if (cycle.sourceBindingId() != null) {
      Source source = store.lockSource(cycle.sourceBindingId());
      if (!cycleId.equals(source.currentCycleId())
          || source.revision() != cycle.revision()
          || source.validationState() != SourceValidationStateEnum.PENDING
          || source.locked()) {
        throw CollectionConflictException.invalidContext();
      }
      if (source.revision() < CollectionRevision.MAX_SAFE_INTEGER) {
        sourceChanges.save(
            source.toBuilder().validationState(SourceValidationStateEnum.UNVALIDATED).build());
      }
    }
    return store.interrupt(cycle, endedAt, reason);
  }
}
