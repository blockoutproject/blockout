package com.blockout.backend.announcements.infrastructure;

import com.blockout.backend.announcements.application.AnnouncementStore;
import com.blockout.backend.announcements.domain.Announcement.Format;
import com.blockout.backend.announcements.domain.Announcement.Page;
import com.blockout.backend.announcements.domain.Announcement.Publication;
import com.blockout.backend.announcements.domain.Announcement.Slot;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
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
    List<Tuple> rows =
        entities
            .createQuery(
                """
                SELECT s AS slot, p AS page
                FROM AnnouncementSlotEntity s
                LEFT JOIN AnnouncementCardPageEntity p ON p.id.publicationId = s.publicationId
                WHERE s.publicationId IS NOT NULL AND (s.endsAt IS NULL OR s.endsAt > :now)
                ORDER BY s.format, p.id.position
                """,
                Tuple.class)
            .setParameter("now", now)
            .getResultList();

    var slots = new EnumMap<Format, AnnouncementSlotEntity>(Format.class);
    var cardPages = new ArrayList<Page>();
    for (Tuple row : rows) {
      AnnouncementSlotEntity slot = row.get("slot", AnnouncementSlotEntity.class);
      slots.put(slot.getFormat(), slot);
      AnnouncementCardPageEntity page = row.get("page", AnnouncementCardPageEntity.class);
      if (page != null) {
        cardPages.add(page.snapshot());
      }
    }
    return slots.values().stream()
        .map(slot -> slot.snapshot(slot.getFormat() == Format.CARD ? cardPages : List.of()))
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
    List<Page> pages = format == Format.CARD ? pages(slot.getPublicationId()) : List.of();
    return Optional.of(slot.snapshot(pages));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Page> readImage(UUID publicationId, int position, Instant now) {
    return entities
        .createQuery(
            """
            SELECT p FROM AnnouncementCardPageEntity p
            JOIN AnnouncementSlotEntity s ON s.publicationId = p.id.publicationId
            WHERE s.format = :format AND p.id.publicationId = :publicationId
              AND p.id.position = :position AND (s.endsAt IS NULL OR s.endsAt > :now)
            """,
            AnnouncementCardPageEntity.class)
        .setParameter("format", Format.CARD)
        .setParameter("publicationId", publicationId)
        .setParameter("position", position)
        .setParameter("now", now)
        .getResultList()
        .stream()
        .findFirst()
        .map(AnnouncementCardPageEntity::snapshot);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void replace(Format format, Publication publication) {
    AnnouncementSlotEntity slot = slot(format);
    removePages(slot);
    slot.setPublication(publication);
    if (publication.card() != null) {
      for (Page page : publication.card().pages()) {
        entities.persist(new AnnouncementCardPageEntity(publication.publicationId(), page));
      }
    }
    // Surface a known database refusal before commit so the caller can clean up staged assets.
    entities.flush();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void clear(Format format) {
    AnnouncementSlotEntity slot = slot(format);
    removePages(slot);
    slot.setPublication(null);
    entities.flush();
  }

  private AnnouncementSlotEntity slot(Format format) {
    AnnouncementSlotEntity slot = entities.find(AnnouncementSlotEntity.class, format);
    if (slot == null) {
      throw new DataAccessResourceFailureException("Required announcement slot is missing");
    }
    return slot;
  }

  private List<Page> pages(UUID publicationId) {
    return entities
        .createQuery(
            """
            FROM AnnouncementCardPageEntity p
            WHERE p.id.publicationId = :publicationId
            ORDER BY p.id.position
            """,
            AnnouncementCardPageEntity.class)
        .setParameter("publicationId", publicationId)
        .getResultList()
        .stream()
        .map(AnnouncementCardPageEntity::snapshot)
        .toList();
  }

  private void removePages(AnnouncementSlotEntity slot) {
    if (slot.getFormat() == Format.CARD && slot.getPublicationId() != null) {
      entities
          .createQuery(
              """
              DELETE FROM AnnouncementCardPageEntity p
              WHERE p.id.publicationId = :publicationId
              """)
          .setParameter("publicationId", slot.getPublicationId())
          .executeUpdate();
    }
  }
}
