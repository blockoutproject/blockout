package com.blockout.backend.announcements.infrastructure;

import com.blockout.backend.announcements.application.AnnouncementStore;
import com.blockout.backend.announcements.domain.Announcement.Format;
import com.blockout.backend.announcements.domain.Announcement.Page;
import com.blockout.backend.announcements.domain.Announcement.Publication;
import com.blockout.backend.announcements.domain.Announcement.Slot;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists the two publication slots and their current pages without accessing image bytes. */
@Repository
@RequiredArgsConstructor
public class JpaAnnouncementStore implements AnnouncementStore {
  private final EntityManager entities;

  /** {@inheritDoc} */
  @Override
  public List<Publication> readActive(Instant now) {
    return entities
        .createQuery(
            """
            SELECT s FROM AnnouncementSlotEntity s
            LEFT JOIN FETCH s.pages
            WHERE s.publicationId IS NOT NULL AND (s.endsAt IS NULL OR s.endsAt > :now)
            ORDER BY s.format
            """,
            AnnouncementSlotEntity.class)
        .setParameter("now", now)
        .getResultList()
        .stream()
        .map(AnnouncementSlotEntity::snapshot)
        .toList();
  }

  /** {@inheritDoc} */
  @Override
  public List<Slot> readSettings() {
    return entities
        .createQuery(
            """
            SELECT NEW com.blockout.backend.announcements.domain.Announcement$Slot(
              s.format, s.publicationId, s.endsAt)
            FROM AnnouncementSlotEntity s
            ORDER BY s.format
            """,
            Slot.class)
        .getResultList();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public Optional<Publication> current(Format format) {
    AnnouncementSlotEntity slot = slot(format);
    if (slot.getPublicationId() == null) {
      return Optional.empty();
    }
    return Optional.of(slot.snapshot());
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Page> readImage(UUID publicationId, int position, Instant now) {
    var page =
        entities
            .createQuery(
                """
                SELECT p FROM AnnouncementSlotEntity s JOIN s.pages p
                WHERE s.format = :format AND s.publicationId = :publicationId
                  AND KEY(p) = :position AND (s.endsAt IS NULL OR s.endsAt > :now)
                """,
                AnnouncementPageValue.class)
            .setParameter("format", Format.CARD)
            .setParameter("publicationId", publicationId)
            .setParameter("position", position)
            .setParameter("now", now)
            .getSingleResultOrNull();
    return Optional.ofNullable(page).map(value -> value.snapshot(position));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void replace(Publication publication) {
    slot(publication.format()).setPublication(publication);
    // Surface a known database refusal before commit so the caller can clean up staged assets.
    entities.flush();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void clear(Format format) {
    slot(format).setPublication(null);
    entities.flush();
  }

  private AnnouncementSlotEntity slot(Format format) {
    AnnouncementSlotEntity slot = entities.find(AnnouncementSlotEntity.class, format);
    if (slot == null) {
      throw new DataAccessResourceFailureException("Required announcement slot is missing");
    }
    return slot;
  }
}
