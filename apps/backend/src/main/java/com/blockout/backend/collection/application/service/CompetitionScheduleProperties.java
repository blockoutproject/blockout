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
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Server-selected competition windows for the existing phase and match-detail reader. */
@Validated
@ConfigurationProperties(prefix = "blockout.collection.schedules", ignoreUnknownFields = false)
public record CompetitionScheduleProperties(@Valid @NotNull Lnv lnv) {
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

  /** The admission grid distributes individual match reads across ticks of the interval. */
  record Opportunity(Duration interval, int distributionKey) {}

  public record Lnv(
      @NotNull @Valid Hours hours,
      @NotNull Duration fast,
      @NotNull Duration day,
      @NotNull Duration quiet,
      @NotNull Duration details) {
    @AssertTrue(message = "LNV intervals must fit the five-minute grid within two hours")
    public boolean isScheduleValid() {
      return aligned(fast, day, quiet) && aligned(fast, details);
    }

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
