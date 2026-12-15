package com.blockout.backend.announcements.infrastructure;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Calendar lookups use half-open periods, including the start and excluding the end. */
public interface AnnouncementRepository extends Repository<AnnouncementEntity, UUID> {
  AnnouncementEntity save(AnnouncementEntity publication);

  void delete(AnnouncementEntity publication);

  Optional<AnnouncementEntity> findById(UUID id);

  Optional<AnnouncementEntity> findByIdAndEndsAtAfter(UUID id, Instant now);

  @EntityGraph(attributePaths = "images")
  List<AnnouncementEntity> findByEndsAtAfterOrderByStartsAt(Instant now);

  /**
   * Match the microsecond precision used when accepting a publication. Rounding up in JDBC can
   * otherwise cross a boundary before the operator's Java clock reaches it.
   */
  static Instant observationTime(Clock clock) {
    return clock.instant().truncatedTo(ChronoUnit.MICROS);
  }

  /** Public content and its image URLs must expire at the same instant. */
  String ACTIVE = "a.startsAt <= :now AND a.endsAt > :now";

  @EntityGraph(attributePaths = "images")
  @Query("SELECT a FROM AnnouncementEntity a WHERE " + ACTIVE)
  Optional<AnnouncementEntity> active(Instant now);

  @Query("SELECT a FROM AnnouncementEntity a WHERE a.startsAt < :end AND a.endsAt > :start")
  List<AnnouncementEntity> overlapping(Instant start, Instant end);

  interface HistoryEntry {
    AnnouncementEntity getPublication();

    OrderedImageEntity getCover();
  }

  /** Ended periods are immutable, so the last ID identifies both continuation keys. */
  @Query(
      """
      SELECT a AS publication, i AS cover FROM AnnouncementEntity a
      LEFT JOIN a.images i ON i.position = 0
      WHERE a.endsAt <= :now AND (:cursor IS NULL OR (a.endsAt, a.id) <
        (SELECT p.endsAt, p.id FROM AnnouncementEntity p WHERE p.id = :cursor))
      ORDER BY a.endsAt DESC, a.id DESC
      """)
  Slice<HistoryEntry> history(Instant now, UUID cursor, Pageable page);

  /** A delayed interaction still belongs to the original publication after it ends. */
  String STARTED = " WHERE id = :id AND startsAt <= :now";

  @Modifying
  @Query("UPDATE AnnouncementEntity SET automaticDisplays = automaticDisplays + 1" + STARTED)
  void countAutomaticDisplay(UUID id, Instant now);

  @Modifying
  @Query("UPDATE AnnouncementEntity SET voluntaryOpenings = voluntaryOpenings + 1" + STARTED)
  void countVoluntaryOpening(UUID id, Instant now);

  @Modifying
  @Query("UPDATE AnnouncementEntity SET linkClicks = linkClicks + 1" + STARTED)
  void countLinkClick(UUID id, Instant now);
}
