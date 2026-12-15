package com.blockout.backend.announcements.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Calendar lookups use half-open periods, including the start and excluding the end. */
public interface AnnouncementRepository extends Repository<AnnouncementEntity, UUID> {
  AnnouncementEntity save(AnnouncementEntity publication);

  void delete(AnnouncementEntity publication);

  Optional<AnnouncementEntity> findById(UUID id);

  @Transactional(readOnly = true)
  boolean existsByIdAndEndsAtAfter(UUID id, Instant now);

  Optional<AnnouncementEntity> findByIdAndEndsAtAfter(UUID id, Instant now);

  @EntityGraph(attributePaths = "images")
  List<AnnouncementEntity> findByEndsAtAfterOrderByStartsAt(Instant now);

  @EntityGraph(attributePaths = "images")
  @Query("select a from AnnouncementEntity a where a.startsAt <= :now and a.endsAt > :now")
  Optional<AnnouncementEntity> active(Instant now);

  @Query("select a from AnnouncementEntity a where a.startsAt < :end and a.endsAt > :start")
  List<AnnouncementEntity> overlapping(Instant start, Instant end);

  interface HistoryEntry {
    AnnouncementEntity getPublication();

    OrderedImageEntity getCover();
  }

  /** Ended periods are immutable, so the last ID identifies both continuation keys. */
  @Query(
      """
      select a as publication, i as cover from AnnouncementEntity a
      left join a.images i on i.position = 0
      where a.endsAt <= :now and (:cursor is null or (a.endsAt, a.id) <
        (select p.endsAt, p.id from AnnouncementEntity p where p.id = :cursor))
      order by a.endsAt desc, a.id desc
      """)
  Slice<HistoryEntry> history(Instant now, UUID cursor, Pageable page);

  String STARTED = " where id = :id and startsAt <= :now";

  @Modifying
  @Query("update AnnouncementEntity set automaticDisplays = automaticDisplays + 1" + STARTED)
  void countAutomaticDisplay(UUID id, Instant now);

  @Modifying
  @Query("update AnnouncementEntity set voluntaryOpenings = voluntaryOpenings + 1" + STARTED)
  void countVoluntaryOpening(UUID id, Instant now);

  @Modifying
  @Query("update AnnouncementEntity set linkClicks = linkClicks + 1" + STARTED)
  void countLinkClick(UUID id, Instant now);
}
