package com.blockout.backend.collection.application.service;

import static com.blockout.backend.collection.application.service.CompetitionScheduleProperties.TICK;

import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.service.CompetitionSchedule.Opportunity;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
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

  /** A delayed replacement gets one chance on release, even between five-minute polls. */
  static boolean ffvbPointsOpportunity(Instant missingSince, Instant now) {
    return !missingSince.isAfter(missingPointsAfter(now))
        || Math.floorMod(now.getEpochSecond() / 60, TICK.toMinutes()) == 0;
  }

  CompetitionScheduleProperties.Ffvb ffvb() {
    return schedules.ffvb();
  }

  /** An incomplete FFVB menu retries independently of the ordinary sweep. */
  Target discovery(Target menu, Instant now, boolean complete) {
    if (menu.provider() != CollectionProviderEnum.FFVB) {
      return due(menu, now) ? menu : null;
    }
    FfvbDeadline deadline =
        complete && menu.lastAttemptAt() != null
            ? new FfvbDeadline(nextMenu(menu), ffvb().discovery(), false, null, false)
            : FfvbDeadline.periodic(
                menu,
                now,
                menu.lastAttemptAt() == null ? ffvb().discovery() : DISCOVERY.interval());
    return deadline.due(now) ? deadline.freeze(menu) : null;
  }

  /** FFVB roles use their own per-match deadlines. Only LNV uses the five-minute phase grid. */
  boolean due(Target target, Instant now) {
    if (target.lastAttemptAt() == null) {
      return true;
    }
    return switch (target.kind()) {
      case CLUB_SHEET -> !now.isBefore(target.lastAttemptAt().plus(Duration.ofDays(1)));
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
