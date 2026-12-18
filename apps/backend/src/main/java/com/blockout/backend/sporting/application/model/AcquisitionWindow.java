package com.blockout.backend.sporting.application.model;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Sporting time bounds for one admission, shared by pool selection and individual match reads.
 *
 * @param now admission instant
 * @param zone provider zone used to match untimed fixtures against their local date
 * @param before time before kickoff when fast reads begin
 * @param after time after kickoff when fast reads end
 * @param proximity distance on either side of kickoff protecting routine reads, zero to disable
 * @param recent protection following a real sporting change
 */
public record AcquisitionWindow(
    Instant now,
    ZoneId zone,
    Duration before,
    Duration after,
    Duration proximity,
    Duration recent) {

  /** Earliest kickoff that is still in its fast window. */
  public Instant fastFrom() {
    return now.minus(after);
  }

  /** Latest kickoff that has entered its fast window. */
  public Instant fastThrough() {
    return now.plus(before);
  }

  /** Include the full fast window even when the proximity interval is shorter or disabled. */
  public Instant earliestStart() {
    return proximity.compareTo(after) > 0 ? now.minus(proximity) : fastFrom();
  }

  /** Upper inclusive bound for the same combined pool query. */
  public Instant latestStart() {
    return proximity.compareTo(before) > 0 ? now.plus(proximity) : fastThrough();
  }

  /** A date-only match protects its provider-local day without creating a kickoff instant. */
  public LocalDate protectedDate() {
    return now.atZone(zone).toLocalDate();
  }

  /** End of an active fast window, absent for unknown or out-of-window kickoffs. */
  public Instant fastWindowEndsAt(Instant start) {
    if (start == null || start.isBefore(fastFrom()) || start.isAfter(fastThrough())) {
      return null;
    }
    return start.plus(after);
  }

  /** Only a pool without nearby matches or recent changes may enter the quiet schedule. */
  public boolean quietWindowEligible(boolean nearbyMatch, Instant lastChange) {
    return !proximity.isZero()
        && !nearbyMatch
        && (lastChange == null || !lastChange.isAfter(now.minus(recent)));
  }
}
