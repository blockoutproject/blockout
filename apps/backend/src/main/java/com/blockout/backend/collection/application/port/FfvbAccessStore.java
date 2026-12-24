package com.blockout.backend.collection.application.port;

import com.blockout.backend.generated.ingestion.model.FfvbHoldEnum;
import java.time.Instant;
import java.util.UUID;
import lombok.Builder;

/** One access decision shared by all FFVB readers in the environment. */
public interface FfvbAccessStore {
  /**
   * A reservation survives its collector. Only a correlated outcome or clearance can release it.
   */
  @Builder(toBuilder = true)
  record State(
      UUID reservationId,
      UUID incarnationId,
      UUID validationCycleId,
      Instant nextStart,
      int startsUntilBackground,
      int consecutiveFailures,
      FfvbHoldEnum hold,
      Instant retryAfter,
      boolean probe) {}

  State read();

  /** Acquire after the runtime fence and before locking any season, control or cycle. */
  State lock();

  void update(State state);
}
