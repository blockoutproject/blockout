package com.blockout.backend.announcements.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A publication includes its first instant and excludes its end. */
public record PublicationPeriod(Instant startsAt, Instant endsAt) {
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

  public static LocalDate today(Instant now) {
    return LocalDate.ofInstant(now, PARIS);
  }

  /** A start today takes effect at acceptance. The last selected Paris day is included in full. */
  public static PublicationPeriod starting(LocalDate first, LocalDate last, Instant now) {
    LocalDate today = today(now);
    if (first == null || first.isBefore(today)) {
      throw new InvalidAnnouncement();
    }
    Instant start = first.equals(today) ? now : first.atStartOfDay(PARIS).toInstant();
    return new PublicationPeriod(start, endAfter(last, first));
  }

  /** A correction can change the last day, never the original public start. */
  public static PublicationPeriod correcting(Instant originalStart, LocalDate last, Instant now) {
    return new PublicationPeriod(originalStart, endAfter(last, today(now)));
  }

  private static Instant endAfter(LocalDate last, LocalDate earliest) {
    if (last == null || last.isBefore(earliest)) {
      throw new InvalidAnnouncement();
    }
    return last.plusDays(1).atStartOfDay(PARIS).toInstant();
  }

  /** Only an immediate start can replace a live row. Resolve every other overlap first. */
  public void requireAvailable(
      Instant now, UUID expectedActiveId, List<? extends Overlap> overlaps) {
    UUID activeId = null;
    for (Overlap row : overlaps) {
      if (!startsAt.equals(now) || row.isScheduledAt(now) || activeId != null) {
        throw new ScheduleConflict();
      }
      activeId = row.getId();
    }
    if (!Objects.equals(activeId, expectedActiveId)) {
      throw new ReplacementConflict();
    }
  }

  /** A row starting before this period ends and ending after this period starts. */
  public interface Overlap {
    UUID getId();

    Instant getStartsAt();

    default boolean isScheduledAt(Instant now) {
      return getStartsAt().isAfter(now);
    }
  }

  public static final class ScheduleConflict extends RuntimeException {}

  public static final class ReplacementConflict extends RuntimeException {}
}
