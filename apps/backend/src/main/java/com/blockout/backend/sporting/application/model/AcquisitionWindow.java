package com.blockout.backend.sporting.application.model;

import java.time.Duration;
import java.time.Instant;

/**
 * Sporting time bounds for one admission, shared by pool selection and individual match reads.
 *
 * @param now admission instant
 * @param before how far ahead to include reliable starts
 * @param after how far back to include reliable starts
 */
public record AcquisitionWindow(Instant now, Duration before, Duration after) {

  /** Earliest included kickoff. */
  public Instant fastFrom() {
    return now.minus(after);
  }

  /** Latest included kickoff. */
  public Instant fastThrough() {
    return now.plus(before);
  }

  /** End of an active fast window, absent for unknown or out-of-window kickoffs. */
  public Instant fastWindowEndsAt(Instant start) {
    if (start == null || start.isBefore(fastFrom()) || start.isAfter(fastThrough())) {
      return null;
    }
    return start.plus(after);
  }
}
