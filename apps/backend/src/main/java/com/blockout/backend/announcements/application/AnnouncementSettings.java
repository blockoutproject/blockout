package com.blockout.backend.announcements.application;

import com.blockout.backend.access.application.ActionAuthorization;
import com.blockout.backend.access.application.CurrentPermissions;
import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.announcements.application.AnnouncementRefused.Reason;
import com.blockout.backend.announcements.application.AnnouncementValidation.ValidatedPage;
import com.blockout.backend.announcements.domain.Announcement.Card;
import com.blockout.backend.announcements.domain.Announcement.Format;
import com.blockout.backend.announcements.domain.Announcement.Page;
import com.blockout.backend.announcements.domain.Announcement.Publication;
import com.blockout.backend.announcements.domain.Announcement.Slot;
import com.blockout.backend.shared.image.ImageObjects;
import com.blockout.backend.shared.image.ImageObjects.Category;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Applies a current operator grant and an exact publication target to each slot command. */
@Service
@RequiredArgsConstructor
public class AnnouncementSettings {
  private final AnnouncementStore store;
  private final CurrentPermissions permissions;
  private final ActionAuthorization authorization;
  private final ImageObjects images;

  /** Returns both operator slot summaries under the current grant. */
  @Transactional(readOnly = true)
  public List<Slot> read(UUID accountId) {
    permissions.requireForRead(accountId, Permission.MANAGE_ANNOUNCEMENTS);
    return store.readSettings();
  }

  /** Validates and publishes a fresh UUID, replacing only the confirmed slot. */
  @Transactional
  public Publication publish(
      UUID accountId, Format format, AnnouncementDraft draft, List<byte[]> originals) {
    authorization.require(accountId, Permission.MANAGE_ANNOUNCEMENTS);
    var current = store.current(format);
    if (!Objects.equals(
        current.map(Publication::publicationId).orElse(null), draft.expectedPublicationId())) {
      throw new AnnouncementRefused(Reason.STALE_PUBLICATION);
    }

    UUID id = UUID.randomUUID();
    Publication replacement =
        switch (format) {
          case CARD ->
              new Publication(format, id, draft.endsAt(), uploadCard(draft, originals), null);
          case BANNER ->
              new Publication(
                  format,
                  id,
                  draft.endsAt(),
                  null,
                  AnnouncementValidation.banner(draft, originals));
        };
    store.replace(format, replacement);
    current.ifPresent(this::retireImages);
    return replacement;
  }

  /** Clears a matching slot. An already empty slot has the same successful outcome. */
  @Transactional
  public void withdraw(UUID accountId, Format format, UUID publicationId) {
    authorization.require(accountId, Permission.MANAGE_ANNOUNCEMENTS);
    var current = store.current(format);
    if (current.isEmpty()) {
      return;
    }
    Publication publication = current.orElseThrow();
    if (!publication.publicationId().equals(publicationId)) {
      throw new AnnouncementRefused(Reason.STALE_PUBLICATION);
    }
    store.clear(format);
    retireImages(publication);
  }

  private Card uploadCard(AnnouncementDraft draft, List<byte[]> originals) {
    List<ValidatedPage> prepared = AnnouncementValidation.card(draft, originals);
    var card = draft.card();
    return new Card(
        card.textMode(),
        card.sharedCopy(),
        card.action(),
        card.palette(),
        prepared.stream().map(this::uploadPage).toList());
  }

  private Page uploadPage(ValidatedPage page) {
    String key = images.replace(Category.ANNOUNCEMENTS, null, page.bytes(), page.mediaType());
    return new Page(
        page.position(),
        key,
        page.mediaType(),
        page.width(),
        page.height(),
        page.metadata().altText(),
        page.metadata().copy());
  }

  private void retireImages(Publication publication) {
    if (publication.card() != null) {
      for (Page page : publication.card().pages()) {
        images.replace(Category.ANNOUNCEMENTS, page.objectKey(), null, null);
      }
    }
  }
}
