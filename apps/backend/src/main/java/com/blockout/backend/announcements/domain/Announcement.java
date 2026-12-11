package com.blockout.backend.announcements.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Values that describe an accepted announcement independently of transport and storage. */
public final class Announcement {
  private Announcement() {}

  /** One independently editable publication slot. */
  public enum Format {
    CARD,
    BANNER
  }

  /** Selects where both optional text fields are defined. */
  public enum TextMode {
    SHARED,
    PER_IMAGE
  }

  /** Existing destinations available to an announcement action. */
  public enum ActionKind {
    HTTPS,
    MATCH,
    TEAM,
    POOL,
    CLUB,
    PRO
  }

  /** Shared theme roles available to a banner. */
  public enum Tone {
    INFORMATIONAL,
    DISRUPTION
  }

  /** Administrative view of a slot, including its identity once expired. */
  public record Slot(Format format, UUID publicationId, Instant endsAt) {}

  /** Complete snapshot of the content currently stored in a slot. */
  public record Publication(
      Format format, UUID publicationId, Instant endsAt, Card card, Banner banner) {}

  /** Ordered card artwork and optional publication-wide presentation. */
  public record Card(
      TextMode textMode, Copy sharedCopy, Action action, Palette palette, List<Page> pages) {
    public Card {
      pages = List.copyOf(pages);
    }
  }

  /** Image metadata and optional text for one page. */
  public record Page(
      int position,
      String objectKey,
      String mediaType,
      int width,
      int height,
      String altText,
      Copy copy) {}

  /** Independently optional lines in the card footer. */
  public record Copy(String title, String secondaryText) {}

  /** Optional editor overrides of the theme default colors. */
  public record Palette(String footerColor, String actionColor) {}

  /** Explicit action label with a qualified destination. */
  public record Action(String label, ActionKind kind, UUID resourceId, String url) {}

  /** One line of editorial or disruption information. */
  public record Banner(String text, Tone tone) {}
}
