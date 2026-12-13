package com.blockout.backend.sporting.application.exception;

/**
 * Refuses one unassociable item without guessing a replacement or changing its retained identity.
 */
public class UnresolvedSportingIdentityException extends RuntimeException {
  /** Closed set of causes safe for grouped calendar diagnostics. */
  public enum Reason {
    UNKNOWN_SEASON,
    UNDETERMINED_PARTICIPANT,
    UNCLASSIFIED_POOL,
    SAME_TEAM,
    MISSING_FFVB_CLUB,
    UNRECOGNIZED_FFVB_CLUB,
    MISSING_LNV_TEAM_REFERENCE,
    UNRECOGNIZED_PARTICIPANT,
    REVERSED_PARTICIPANTS,
    DIFFERENT_KNOWN_PARTICIPANT,
    INCOMPATIBLE_TEAM_CLASSIFICATION
  }

  private final Reason reason;

  public UnresolvedSportingIdentityException(Reason reason) {
    super(reason.name());
    this.reason = reason;
  }

  public Reason reason() {
    return reason;
  }
}
