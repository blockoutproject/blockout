package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** Computes scheduled opportunities from actual attempt times and the current admission instant. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
final class CollectionCadence {
  private static final Duration COMPETITION_TICK = Duration.ofMinutes(5);
  private static final Duration SET_POINTS_WAIT = Duration.ofMinutes(5);
  private static final Duration SET_POINTS_WINDOW = Duration.ofMinutes(15);
  private static final Duration SET_POINTS_OVERRUN_CAP = Duration.ofMinutes(30);

  /** Exclusive lower bound on the result timestamp for an ordinary points follow-up. */
  static Instant missingPointsAfter(Instant now) {
    return now.minus(SET_POINTS_WINDOW);
  }

  /** Inclusive upper bound on the result timestamp after the wait for set points. */
  static Instant missingPointsThrough(Instant now) {
    return now.minus(SET_POINTS_WAIT);
  }

  /** The retained passage can contribute a grace period only to its first replacement. */
  static Instant missingPointsAfter(Cycle cycle, Cycle previous, Cycle previousFast) {
    if (cycle.mode() != CollectionModeEnum.PERIODIC) {
      return null;
    }
    Instant now = cycle.startedAt();
    Instant ordinary = missingPointsAfter(now);
    if (previous == null
        || previous.mode() != CollectionModeEnum.PERIODIC
        || previous.completedAt() == null
        || previous.startedAt().isAfter(ordinary)
        || (previousFast != null && previousFast.completedAt() == null)) {
      return ordinary;
    }
    Instant releasedAt = previous.completedAt();
    if (previousFast != null && previousFast.completedAt().isAfter(releasedAt)) {
      releasedAt = previousFast.completedAt();
    }
    if (competitionOpportunity(now) > competitionOpportunity(releasedAt) + 1) {
      return ordinary;
    }
    Instant sincePassageStart = previous.startedAt().minus(1, ChronoUnit.MICROS);
    Instant capped = now.minus(SET_POINTS_OVERRUN_CAP);
    return sincePassageStart.isBefore(capped) ? capped : sincePassageStart;
  }

  /** A recorded sporting attempt after the wait consumes this result's one extra opportunity. */
  static boolean dueForMissingPoints(
      Target target, Instant missingSince, Instant missingPointsAfter, Instant now) {
    if (missingSince == null
        || missingPointsAfter == null
        || !missingSince.isAfter(missingPointsAfter)
        || (target.kind() != CollectionTargetKindEnum.CALENDAR
            && target.kind() != CollectionTargetKindEnum.DETAILS)) {
      return false;
    }
    Instant eligibleAt = missingSince.plus(SET_POINTS_WAIT);
    Instant lastAttempt =
        target.kind() == CollectionTargetKindEnum.DETAILS
            ? target.lastSportingDetailAttemptAt()
            : target.lastAttemptAt();
    return !now.isBefore(eligibleAt)
        && (lastAttempt == null
            || (lastAttempt.isBefore(eligibleAt)
                && competitionOpportunity(now) > competitionOpportunity(lastAttempt)));
  }

  /**
   * Selects attempted competition work only at its scheduled cadence opportunity, allowing
   * admission delay within the current five-minute poll. Read duration never shifts that schedule,
   * and missed opportunities are skipped. Seasonless work retains its full actual-attempt delay.
   *
   * @param target qualified target with actual prior attempt
   * @param now current admission instant
   * @return whether its current cadence is due; a never-attempted target is immediately eligible
   */
  static boolean due(Target target, Instant now) {
    if (target.lastAttemptAt() == null) {
      return true;
    }
    Duration cadence =
        switch (target.kind()) {
          case DISCOVERY -> Duration.ofMinutes(30);
          case CALENDAR, STANDINGS ->
              Duration.ofMinutes(target.fastWindowEndsAt() == null ? 30 : 5);
          case DETAILS -> Duration.ofMinutes(target.fastWindowEndsAt() == null ? 60 : 5);
          case CLUB_SHEET -> Duration.ofDays(1);
          case GEOCODING -> Duration.ofHours(1);
        };
    if (target.kind() == CollectionTargetKindEnum.CLUB_SHEET
        || target.kind() == CollectionTargetKindEnum.GEOCODING) {
      return !now.isBefore(target.lastAttemptAt().plus(cadence));
    }
    long opportunities = cadence.dividedBy(COMPETITION_TICK);
    long phase = 0;
    if (target.provider() == CollectionProviderEnum.FFVB
        && target.fastWindowEndsAt() == null
        && (target.kind() == CollectionTargetKindEnum.CALENDAR
            || target.kind() == CollectionTargetKindEnum.STANDINGS)) {
      // Keep the cadence of the stored reference, even when the publication needs a complete read
      // URL.
      phase = Math.floorMod(target.url().hashCode(), opportunities);
    } else if (target.provider() == CollectionProviderEnum.LNV
        && target.kind() == CollectionTargetKindEnum.DETAILS
        && target.fastWindowEndsAt() == null) {
      phase = Math.floorMod(target.scopeId().hashCode(), opportunities);
    }
    long opportunity = competitionOpportunity(now);
    long lastAttempt = competitionOpportunity(target.lastAttemptAt());
    return Math.floorMod(opportunity, opportunities) == phase && opportunity > lastAttempt;
  }

  private static long competitionOpportunity(Instant at) {
    return Math.floorDiv(at.getEpochSecond(), COMPETITION_TICK.toSeconds());
  }
}
