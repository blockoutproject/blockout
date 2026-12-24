package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.sporting.application.model.AcquisitionWindow;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Provider strategies for scheduled competition work. Discovery and urgent reads stay independent.
 */
@Validated
@ConfigurationProperties(prefix = "blockout.collection.schedules", ignoreUnknownFields = false)
public record CompetitionScheduleProperties(@Valid @NotNull Ffvb ffvb, @Valid @NotNull Lnv lnv) {
  static final Duration TICK = Duration.ofMinutes(5);

  /** Intervals must fit the collector's recurring two-hour rotation without moving phases. */
  private static boolean aligned(Duration... intervals) {
    long previous = TICK.toSeconds();
    for (Duration interval : intervals) {
      if (interval == null
          || !interval.isPositive()
          || interval.getNano() != 0
          || interval.toSeconds() % previous != 0) {
        return false;
      }
      previous = interval.toSeconds();
    }
    return Duration.ofHours(2).toSeconds() % previous == 0;
  }

  public record Ffvb(
      @NotNull Duration preMatch,
      @NotNull Duration fastFrom,
      @NotNull Duration fastUntil,
      @NotNull Duration activeUntil,
      @NotNull Duration fast,
      @NotNull Duration active,
      @NotNull Duration monitoring,
      @NotNull Duration empty,
      @NotNull Duration discovery)
      implements CompetitionSchedule {
    @AssertTrue(message = "FFVB windows must be ordered and use positive whole minutes")
    public boolean isScheduleValid() {
      for (Duration interval :
          new Duration[] {
            preMatch, fastFrom, fastUntil, activeUntil, fast, active, monitoring, empty, discovery
          }) {
        if (interval == null
            || !interval.isPositive()
            || !interval.equals(interval.truncatedTo(ChronoUnit.MINUTES))) {
          return false;
        }
      }
      return fastFrom.compareTo(fastUntil) < 0 && fastUntil.compareTo(activeUntil) < 0;
    }

    @Override
    public AcquisitionWindow window(Instant now) {
      return new AcquisitionWindow(now, preMatch, activeUntil);
    }

    /**
     * Fixed boundaries follow the verified kickoff. Only periodic checks follow the read minute.
     */
    FfvbDeadline calendar(
        Target target,
        Instant now,
        boolean hasFixtures,
        List<Instant> pendingStarts,
        boolean verified) {
      FfvbDeadline next =
          FfvbDeadline.periodic(target, now, hasFixtures || !verified ? monitoring : empty);
      for (Instant start : pendingStarts) {
        Instant first = start.plus(fastFrom);
        Instant transition = start.plus(fastUntil);
        Instant end = start.plus(activeUntil);
        if (now.isBefore(first)) {
          Instant check = start.minus(preMatch);
          Instant success = verified ? target.lastSuccessAt() : null;
          if (!now.isBefore(check)
              && (success == null || !success.isAfter(check.minus(preMatch)))
              && (target.lastAttemptAt() == null || target.lastAttemptAt().isBefore(check))) {
            next = next.include(now, check, monitoring, false, null);
          }
        } else if (now.isBefore(end)) {
          boolean rapid = now.isBefore(transition);
          Instant entry = rapid ? first : transition;
          Duration interval = rapid ? fast : active;
          Instant attempt = target.lastAttemptAt();
          Instant due =
              attempt == null || attempt.isBefore(entry)
                  ? entry
                  : attempt.truncatedTo(ChronoUnit.MINUTES).plus(interval);
          Instant windowEnd = rapid ? transition : end;
          next = next.include(now, due, interval, true, windowEnd);
        }
      }
      return next;
    }
  }

  public record Lnv(
      @NotNull @Valid Hours hours,
      @NotNull Duration fast,
      @NotNull Duration day,
      @NotNull Duration quiet,
      @NotNull Duration details)
      implements CompetitionSchedule {
    @AssertTrue(message = "LNV intervals must fit the five-minute grid within two hours")
    public boolean isScheduleValid() {
      return aligned(fast, day, quiet) && aligned(fast, details);
    }

    @Override
    public AcquisitionWindow window(Instant now) {
      return new AcquisitionWindow(now, hours.before(), hours.after());
    }

    Opportunity opportunity(Target target, Instant now) {
      boolean accelerated = target.fastWindowEndsAt() != null;
      if (target.kind() == CollectionTargetKindEnum.DETAILS) {
        return new Opportunity(accelerated ? fast : details, target.scopeId().hashCode());
      }
      Duration ordinary = hours.quietAt(now) ? quiet : day;
      return new Opportunity(accelerated ? fast : ordinary, 0);
    }
  }

  public record Hours(
      @NotNull ZoneId zone,
      @NotNull LocalTime quietStart,
      @NotNull LocalTime quietEnd,
      @NotNull @DurationMin(inclusive = false) Duration before,
      @NotNull @DurationMin(inclusive = false) Duration after) {
    @AssertTrue(message = "Use an IANA zone and distinct quiet hours")
    public boolean isLocalRangeValid() {
      return zone != null
          && ZoneId.getAvailableZoneIds().contains(zone.getId())
          && quietStart != null
          && !quietStart.equals(quietEnd);
    }

    /** Local wall time can skip or repeat. Elapsed windows and admission ticks remain absolute. */
    boolean quietAt(Instant now) {
      LocalTime time = now.atZone(zone).toLocalTime();
      boolean started = !time.isBefore(quietStart);
      boolean beforeEnd = time.isBefore(quietEnd);
      return quietStart.isBefore(quietEnd) ? started && beforeEnd : started || beforeEnd;
    }
  }
}
