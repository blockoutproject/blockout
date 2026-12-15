package com.blockout.collector.acquisition.application;

import java.util.Locale;
import java.util.UUID;
import lombok.Getter;

/**
 * Safe transport classification; raw HTTP bodies and credentials never become operational messages.
 */
@Getter
public class CollectionBackendFailure extends RuntimeException {
  /** Distinguishes definite refusal, supersession checks and unavailable/uncertain transport. */
  public enum Kind {
    CONFLICT,
    REJECTED,
    UNCONFIRMED
  }

  /** Backend exchanges that share the scheduler or passage failure boundary. */
  public enum Stage {
    WORK,
    CYCLE,
    TARGETS,
    COMPLETE,
    VALIDATE,
    INTERRUPT;

    @Override
    public String toString() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  private final Kind kind;
  private final Stage stage;
  private final UUID cycleId;

  /**
   * Preserves the boundary failure classification without exposing submitted values.
   *
   * @param kind owned failure category
   * @param cause original failure retained internally; do not render its provider body in logs
   */
  public CollectionBackendFailure(Kind kind, Throwable cause) {
    this(kind, cause, null, null);
  }

  /**
   * Keeps the failing exchange and its known cycle without retaining the request in diagnostics.
   */
  public CollectionBackendFailure(Kind kind, Throwable cause, Stage stage, UUID cycleId) {
    super("Collector backend operation was not confirmed", cause);
    this.kind = kind;
    this.stage = stage;
    this.cycleId = cycleId;
  }
}
