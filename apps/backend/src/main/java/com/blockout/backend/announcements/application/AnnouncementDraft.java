package com.blockout.backend.announcements.application;

import com.blockout.backend.announcements.domain.Announcement.Action;
import com.blockout.backend.announcements.domain.Announcement.Banner;
import com.blockout.backend.announcements.domain.Announcement.Copy;
import com.blockout.backend.announcements.domain.Announcement.Palette;
import com.blockout.backend.announcements.domain.Announcement.TextMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Detached publish input. Image bytes travel separately in the same page order. */
public record AnnouncementDraft(
    UUID expectedPublicationId, Instant endsAt, CardDraft card, Banner banner) {
  /** Publication-wide card input with matching page metadata. */
  public record CardDraft(
      TextMode textMode, Copy sharedCopy, Action action, Palette palette, List<DraftPage> pages) {}

  /** Optional text supplied with one binary part. */
  public record DraftPage(String altText, Copy copy) {}
}
