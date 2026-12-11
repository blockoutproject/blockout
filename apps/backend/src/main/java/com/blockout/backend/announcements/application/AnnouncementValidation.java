package com.blockout.backend.announcements.application;

import com.blockout.backend.announcements.application.AnnouncementDraft.CardDraft;
import com.blockout.backend.announcements.application.AnnouncementDraft.DraftPage;
import com.blockout.backend.announcements.application.AnnouncementRefused.Reason;
import com.blockout.backend.announcements.domain.Announcement.Action;
import com.blockout.backend.announcements.domain.Announcement.Banner;
import com.blockout.backend.announcements.domain.Announcement.TextMode;
import com.blockout.backend.shared.image.ImageDecoder;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Validates the complete draft and each original before any image is uploaded. */
final class AnnouncementValidation {
  private static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024;
  private static final long MAX_TOTAL_IMAGE_BYTES = 25L * 1024 * 1024;
  private static final int MAX_BANNER_LENGTH = 200;

  private AnnouncementValidation() {}

  static List<ValidatedPage> card(AnnouncementDraft draft, List<byte[]> images) {
    CardDraft card = draft.card();
    if (draft.banner() != null
        || card == null
        || card.textMode() == null
        || card.pages() == null
        || images.isEmpty()
        || images.size() > 7
        || card.pages().size() != images.size()
        || card.pages().stream().anyMatch(Objects::isNull)) {
      throw new AnnouncementRefused(Reason.INVALID_INPUT);
    }
    if ((card.textMode() == TextMode.PER_IMAGE && card.sharedCopy() != null)
        || (card.textMode() == TextMode.SHARED
            && card.pages().stream().anyMatch(page -> page.copy() != null))) {
      throw new AnnouncementRefused(Reason.INVALID_INPUT);
    }
    if (card.action() != null) {
      requireDestination(card.action());
    }
    requireImageSizes(images);

    List<ValidatedPage> pages = new ArrayList<>(images.size());
    for (int index = 0; index < images.size(); index++) {
      pages.add(decode(index + 1, images.get(index), card.pages().get(index)));
    }
    return pages;
  }

  static Banner banner(AnnouncementDraft draft, List<byte[]> images) {
    Banner banner = draft.banner();
    if (draft.card() != null
        || !images.isEmpty()
        || banner == null
        || banner.tone() == null
        || banner.text() == null
        || banner.text().isBlank()
        || banner.text().length() > MAX_BANNER_LENGTH) {
      throw new AnnouncementRefused(Reason.INVALID_INPUT);
    }
    return banner;
  }

  private static void requireDestination(Action action) {
    if (action.label() == null || action.label().isBlank() || action.kind() == null) {
      throw new AnnouncementRefused(Reason.INVALID_INPUT);
    }
    boolean valid =
        switch (action.kind()) {
          case HTTPS -> action.resourceId() == null && isHttps(action.url());
          case MATCH, TEAM, POOL, CLUB -> action.resourceId() != null && action.url() == null;
          case PRO -> action.resourceId() == null && action.url() == null;
        };
    if (!valid) {
      throw new AnnouncementRefused(Reason.INVALID_INPUT);
    }
  }

  private static boolean isHttps(String value) {
    if (value == null) {
      return false;
    }
    try {
      URI address = URI.create(value);
      return "https".equalsIgnoreCase(address.getScheme())
          && address.getHost() != null
          && address.getUserInfo() == null
          && address.getPort() <= 65535;
    } catch (IllegalArgumentException invalid) {
      return false;
    }
  }

  private static void requireImageSizes(List<byte[]> images) {
    long totalBytes = 0;
    for (byte[] bytes : images) {
      totalBytes += bytes.length;
      if (bytes.length > MAX_IMAGE_BYTES || totalBytes > MAX_TOTAL_IMAGE_BYTES) {
        throw new AnnouncementRefused(Reason.CONTENT_TOO_LARGE);
      }
    }
  }

  private static ValidatedPage decode(int position, byte[] bytes, DraftPage metadata) {
    try {
      var decoded =
          ImageDecoder.decode(
              bytes,
              true,
              header -> {
                if (!header.fitsApplicationImageBudget()) {
                  throw new AnnouncementRefused(Reason.INVALID_IMAGE);
                }
              });
      var pixels = decoded.pixels();
      try {
        return new ValidatedPage(
            position, bytes, decoded.mediaType(), pixels.getWidth(), pixels.getHeight(), metadata);
      } finally {
        pixels.flush();
      }
    } catch (ImageDecoder.UnsupportedFormatException unsupported) {
      throw new AnnouncementRefused(Reason.UNSUPPORTED_IMAGE);
    } catch (IOException invalid) {
      throw new AnnouncementRefused(Reason.INVALID_IMAGE);
    }
  }

  record ValidatedPage(
      int position, byte[] bytes, String mediaType, int width, int height, DraftPage metadata) {}
}
