package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.Target;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** One scheduled read. Preserve the most overdue need and any active work it covers. */
record FfvbDeadline(
    Instant at, Duration interval, boolean active, Instant fastUntil, boolean pointsOnly) {
  static FfvbDeadline points(Instant missingSince) {
    Duration wait = CompetitionScheduleProperties.TICK;
    return new FfvbDeadline(missingSince.plus(wait), wait, false, null, true);
  }

  static FfvbDeadline periodic(Target target, Instant now, Duration interval) {
    Instant last = target.lastAttemptAt();
    Instant at = last == null ? now : last.truncatedTo(ChronoUnit.MINUTES).plus(interval);
    return new FfvbDeadline(at, interval, false, null, false);
  }

  boolean due(Instant now) {
    return !now.isBefore(at);
  }

  Target freeze(Target target) {
    return target.toBuilder()
        .dueAt(at)
        .intervalMinutes(Math.toIntExact(interval.toMinutes()))
        .active(active)
        .fastWindowEndsAt(fastUntil)
        .pointsFollowUp(pointsOnly)
        .build();
  }

  /** Compare elapsed periods at admission. A future need cannot promote a due background read. */
  FfvbDeadline include(
      Instant now, Instant check, Duration period, boolean urgent, Instant windowEnd) {
    if (check.isAfter(now)) {
      return this;
    }
    double priority = (double) Duration.between(at, now).toMillis() / interval.toMinutes();
    double other = (double) Duration.between(check, now).toMillis() / period.toMinutes();
    boolean prefer =
        other > priority || (other == priority && (urgent && !active || check.isBefore(at)));
    Instant end = fastUntil;
    if (windowEnd != null && (end == null || windowEnd.isAfter(end))) {
      end = windowEnd;
    }
    return new FfvbDeadline(
        prefer ? check : at, prefer ? period : interval, active || urgent, end, false);
  }
}
