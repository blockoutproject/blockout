package com.blockout.backend.announcements.infrastructure;

import com.blockout.backend.announcements.domain.Announcement.Copy;
import com.blockout.backend.announcements.domain.Announcement.Page;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** One immutable page of the current card, identified by publication and display order. */
@Entity
@Table(name = "announcement_card_page")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class AnnouncementCardPageEntity {
  @Embeddable
  record PageId(UUID publicationId, int position) {}

  @EmbeddedId private PageId id;

  @Column(nullable = false, columnDefinition = "text")
  private String objectKey;

  @Column(nullable = false, length = 32)
  private String mediaType;

  @Column(nullable = false)
  private int width;

  @Column(nullable = false)
  private int height;

  @Column(columnDefinition = "text")
  private String altText;

  @Column(columnDefinition = "text")
  private String title;

  @Column(columnDefinition = "text")
  private String secondaryText;

  /** Initializes the accepted page fields for an assigned publication identity. */
  AnnouncementCardPageEntity(UUID publicationId, Page page) {
    id = new PageId(publicationId, page.position());
    objectKey = page.objectKey();
    mediaType = page.mediaType();
    width = page.width();
    height = page.height();
    altText = page.altText();
    Copy copy = page.copy();
    title = copy == null ? null : copy.title();
    secondaryText = copy == null ? null : copy.secondaryText();
  }

  /** Converts this row to a detached page without reading its stored binary. */
  Page snapshot() {
    Copy copy = title == null && secondaryText == null ? null : new Copy(title, secondaryText);
    return new Page(id.position(), objectKey, mediaType, width, height, altText, copy);
  }
}
