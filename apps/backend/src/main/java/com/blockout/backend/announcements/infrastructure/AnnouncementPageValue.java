package com.blockout.backend.announcements.infrastructure;

import com.blockout.backend.announcements.domain.Announcement.Copy;
import com.blockout.backend.announcements.domain.Announcement.Page;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** Artwork and optional copy at one position in the managed card slot. */
@Embeddable
record AnnouncementPageValue(
    @Column(nullable = false, columnDefinition = "text") String objectKey,
    @Column(nullable = false, length = 32) String mediaType,
    @Column(nullable = false) int width,
    @Column(nullable = false) int height,
    @Column(nullable = false, columnDefinition = "text") String altText,
    @Column(columnDefinition = "text") String title,
    @Column(columnDefinition = "text") String secondaryText) {

  AnnouncementPageValue(Page page) {
    this(
        page.objectKey(),
        page.mediaType(),
        page.width(),
        page.height(),
        page.altText(),
        page.copy() == null ? null : page.copy().title(),
        page.copy() == null ? null : page.copy().secondaryText());
  }

  Page snapshot(int position) {
    Copy copy = title == null && secondaryText == null ? null : new Copy(title, secondaryText);
    return new Page(position, objectKey, mediaType, width, height, altText, copy);
  }
}
