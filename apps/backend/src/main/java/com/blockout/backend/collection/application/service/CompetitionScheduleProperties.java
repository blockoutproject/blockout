package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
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

/**
 * Provider strategies for scheduled competition work. Discovery and urgent reads stay independent.
 */
@Validated
@ConfigurationProperties(prefix = "blockout.collection.schedules", ignoreUnknownFields = false)
public record CompetitionScheduleProperties(@Valid @NotNull Ffvb ffvb, @Valid @NotNull Lnv lnv) {
  static final Duration TICK = Duration.ofMinutes(5);

  CompetitionSchedule forProvider(CollectionProviderEnum provider) {
    return switch (provider) {
      case FFVB -> ffvb;
      case LNV -> lnv;
    };
  }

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
      @NotNull @Valid Hours hours,
      @NotNull Duration fast,
      @NotNull Duration active,
      @NotNull Duration stable,
      @NotNull Duration quiet,
      @NotNull @DurationMin(inclusive = false) Duration proximity,
      @NotNull @DurationMin(inclusive = false) Duration recent)
      implements CompetitionSchedule {
    @AssertTrue(message = "FFVB intervals must nest on the five-minute grid within two hours")
    public boolean isScheduleValid() {
      return aligned(fast, active, stable, quiet);
    }

    @Override
    public AcquisitionWindow window(Instant now) {
      return hours.window(now, proximity, recent);
    }

    @Override
    public Opportunity opportunity(Target target, Instant now, boolean stablePool) {
      Duration interval = active;
      if (target.fastWindowEndsAt() != null) {
        interval = fast;
      } else if (stablePool) {
        interval = hours.quietAt(now) ? quiet : stable;
      }
      // Calendar and standings keep the phase of the stored URL, even for legacy references.
      return new Opportunity(interval, target.url().hashCode());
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
      return hours.window(now, Duration.ZERO, Duration.ZERO);
    }

    @Override
    public Opportunity opportunity(Target target, Instant now, boolean stablePool) {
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

    AcquisitionWindow window(Instant now, Duration proximity, Duration recent) {
      return new AcquisitionWindow(now, zone, before, after, proximity, recent);
    }
  }
}
