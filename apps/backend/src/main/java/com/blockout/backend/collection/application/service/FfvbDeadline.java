package com.blockout.backend.collection.application.service;

import com.blockout.backend.generated.ingestion.model.FfvbReasonEnum;
import java.time.Duration;
import java.time.Instant;

/** One reason for a read. Only the collector can compare all reasons at the actual start. */
public record FfvbDeadline(
    Instant at, Duration interval, FfvbReasonEnum reason, Instant fastUntil) {
  static FfvbDeadline monitoring(Instant verifiedStart, Instant firstDueAt, Duration interval) {
    Instant at = verifiedStart == null ? firstDueAt : verifiedStart.plus(interval);
    return new FfvbDeadline(at, interval, FfvbReasonEnum.MONITORING, null);
  }

  boolean due(Instant now) {
    return !now.isBefore(at);
  }

  public int intervalMinutes() {
    return Math.toIntExact(interval.toMinutes());
  }

  public boolean active() {
    return switch (reason) {
      case PENDING, CONFIRMATION, STANDINGS -> true;
      default -> false;
    };
  }
}
