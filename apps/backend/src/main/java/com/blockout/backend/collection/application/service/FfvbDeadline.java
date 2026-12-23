package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.Target;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** Deadline for one role. Keep the actual observation time intact on the admitted target. */
record FfvbDeadline(Instant at, Instant fastUntil, boolean pointsOnly) {
  static FfvbDeadline points(Instant missingSince) {
    return new FfvbDeadline(missingSince.plus(CompetitionScheduleProperties.TICK), null, true);
  }

  static FfvbDeadline periodic(Target target, Instant now, Duration interval) {
    Instant last = target.lastAttemptAt();
    return new FfvbDeadline(
        last == null ? now : last.truncatedTo(ChronoUnit.MINUTES).plus(interval), null, false);
  }

  boolean due(Instant now) {
    return !now.isBefore(at);
  }

  /** A late hourly check and a due score check still require just one active calendar. */
  FfvbDeadline include(Instant check, Instant windowEnd) {
    Instant earliest = check.isBefore(at) ? check : at;
    Instant end = fastUntil;
    if (windowEnd != null && (end == null || windowEnd.isAfter(end))) {
      end = windowEnd;
    }
    return new FfvbDeadline(earliest, end, false);
  }
}
