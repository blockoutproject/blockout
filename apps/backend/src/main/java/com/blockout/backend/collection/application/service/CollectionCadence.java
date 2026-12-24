package com.blockout.backend.collection.application.service;

import static com.blockout.backend.collection.application.service.CompetitionScheduleProperties.TICK;

import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.service.CompetitionSchedule.Opportunity;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.FfvbReasonEnum;
import com.blockout.backend.sporting.application.model.AcquisitionWindow;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/** Computes scheduled opportunities from actual attempt times and the current admission instant. */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(CompetitionScheduleProperties.class)
class CollectionCadence {
  private static final Opportunity DISCOVERY = new Opportunity(Duration.ofMinutes(30), 0);
  private static final Duration CLUB_INTERVAL = Duration.ofDays(1);
  private static final Duration SET_POINTS_WAIT = Duration.ofMinutes(5);
  private static final Duration SET_POINTS_WINDOW = Duration.ofMinutes(15);
  private static final Duration SET_POINTS_OVERRUN_CAP = Duration.ofMinutes(30);

  private final CompetitionScheduleProperties schedules;

  /** Apply the same provider window to the phase and every individual match on this admission. */
  AcquisitionWindow window(CollectionProviderEnum provider, Instant now) {
    return CompetitionPolicy.forProvider(provider).schedule(schedules).window(now);
  }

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
      Instant lastAttempt, Instant missingSince, Instant missingPointsAfter, Instant now) {
    if (missingSince == null
        || missingPointsAfter == null
        || !missingSince.isAfter(missingPointsAfter)) {
      return false;
    }
    Instant eligibleAt = missingSince.plus(SET_POINTS_WAIT);
    return !now.isBefore(eligibleAt)
        && (lastAttempt == null
            || (lastAttempt.isBefore(eligibleAt)
                && competitionOpportunity(now) > competitionOpportunity(lastAttempt)));
  }

  /** Include possible release slots. Only proof of a blocked window can extend eligibility. */
  static Instant ffvbPointsAfter(Instant now) {
    return now.minus(SET_POINTS_OVERRUN_CAP);
  }

  /** A late confirmation can collect points at the same time, independently of LNV's grid. */
  static FfvbDeadline ffvbPoints(
      Instant missingSince, Instant now, Instant lastStart, boolean blockedWindow) {
    if (missingSince == null
        || !missingSince.isAfter(ffvbPointsAfter(now))
        || (!blockedWindow && !missingSince.isAfter(missingPointsAfter(now)))) {
      return null;
    }
    Instant at = missingSince.plus(SET_POINTS_WAIT);
    if (lastStart != null && !lastStart.isBefore(at)) {
      return null;
    }
    return new FfvbDeadline(at, SET_POINTS_WAIT, FfvbReasonEnum.POINTS, null);
  }

  CompetitionScheduleProperties.Ffvb ffvb() {
    return schedules.ffvb();
  }

  /** An incomplete FFVB menu retries independently of the ordinary sweep. */
  Target discovery(Target menu, Instant now, boolean complete) {
    if (menu.provider() != CollectionProviderEnum.FFVB) {
      return due(menu, now) ? menu : null;
    }
    FfvbDeadline deadline = ffvbDiscovery(menu, now, complete);
    if (!deadline.due(now)) {
      return null;
    }
    return menu.toBuilder()
        .dueAt(deadline.at())
        .intervalMinutes(deadline.intervalMinutes())
        .active(false)
        .build();
  }

  FfvbDeadline ffvbDiscovery(Target menu, Instant firstDueAt, boolean complete) {
    Instant last = menu.lastAttemptAt();
    Duration period = last == null || complete ? ffvb().discovery() : DISCOVERY.interval();
    Instant at = firstDueAt;
    if (last != null) {
      at = complete ? nextMenu(menu) : last.plus(period);
    }
    return new FfvbDeadline(at, period, FfvbReasonEnum.DISCOVERY, null);
  }

  /** Explicit work is ready at admission. Use its own family's period for relative delay. */
  FfvbDeadline admittedFfvb(Target target, Instant admittedAt) {
    return switch (target.kind()) {
      case DISCOVERY ->
          new FfvbDeadline(admittedAt, ffvb().discovery(), FfvbReasonEnum.DISCOVERY, null);
      case CLUB_SHEET ->
          new FfvbDeadline(admittedAt, CLUB_INTERVAL, FfvbReasonEnum.SUPPLEMENTAL, null);
      case CALENDAR, STANDINGS ->
          new FfvbDeadline(admittedAt, ffvb().monitoring(), FfvbReasonEnum.SUPPLEMENTAL, null);
      default -> throw new IllegalArgumentException("Expected an FFVB target");
    };
  }

  /** FFVB roles use their own per-match deadlines. Only LNV uses the five-minute phase grid. */
  boolean due(Target target, Instant now) {
    if (target.lastAttemptAt() == null) {
      return true;
    }
    return switch (target.kind()) {
      case CLUB_SHEET -> !now.isBefore(target.lastAttemptAt().plus(CLUB_INTERVAL));
      case GEOCODING -> !now.isBefore(target.lastAttemptAt().plus(Duration.ofHours(1)));
      case DISCOVERY -> scheduled(target, now, DISCOVERY);
      case CALENDAR, STANDINGS, DETAILS ->
          scheduled(target, now, schedules.lnv().opportunity(target, now));
    };
  }

  /** Spread menus across the sweep and keep one overdue need after a missed minute. */
  private Instant nextMenu(Target target) {
    long minutes = ffvb().discovery().toMinutes();
    long last = Math.floorDiv(target.lastAttemptAt().getEpochSecond(), 60);
    long delay = Math.floorMod(target.scopeId().hashCode() - last - 1, minutes) + 1;
    return Instant.ofEpochSecond((last + delay) * 60);
  }

  private boolean scheduled(Target target, Instant now, Opportunity schedule) {
    long opportunities = schedule.interval().toSeconds() / TICK.toSeconds();
    long phase = Math.floorMod(schedule.distributionKey(), opportunities);
    long opportunity = competitionOpportunity(now);
    long lastAttempt = competitionOpportunity(target.lastAttemptAt());
    return Math.floorMod(opportunity, opportunities) == phase && opportunity > lastAttempt;
  }

  private static long competitionOpportunity(Instant at) {
    return Math.floorDiv(at.getEpochSecond(), TICK.toSeconds());
  }
}
