package com.blockout.backend.announcements.infrastructure;

import com.blockout.backend.announcements.domain.Announcement.Action;
import com.blockout.backend.announcements.domain.Announcement.ActionKind;
import com.blockout.backend.announcements.domain.Announcement.Banner;
import com.blockout.backend.announcements.domain.Announcement.Card;
import com.blockout.backend.announcements.domain.Announcement.Copy;
import com.blockout.backend.announcements.domain.Announcement.Format;
import com.blockout.backend.announcements.domain.Announcement.Page;
import com.blockout.backend.announcements.domain.Announcement.Palette;
import com.blockout.backend.announcements.domain.Announcement.Publication;
import com.blockout.backend.announcements.domain.Announcement.TextMode;
import com.blockout.backend.announcements.domain.Announcement.Tone;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** One migration-owned publication slot with its own optimistic version. */
@Entity
@Table(name = "announcement_slot")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class AnnouncementSlotEntity {
  @Id
  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private Format format;

  @Version
  @Column(nullable = false)
  private long revision;

  @Getter private UUID publicationId;

  private Instant endsAt;

  @Enumerated(EnumType.STRING)
  @Column(length = 16)
  private TextMode cardTextMode;

  @Column(columnDefinition = "text")
  private String cardTitle;

  @Column(columnDefinition = "text")
  private String cardSecondaryText;

  @Column(columnDefinition = "text")
  private String actionLabel;

  @Enumerated(EnumType.STRING)
  @Column(length = 16)
  private ActionKind actionKind;

  private UUID actionResourceId;

  @Column(columnDefinition = "text")
  private String actionUrl;

  @Column(length = 7)
  private String footerColor;

  @Column(length = 7)
  private String actionColor;

  @Column(columnDefinition = "text")
  private String bannerText;

  @Enumerated(EnumType.STRING)
  @Column(length = 16)
  private Tone bannerTone;

  @ElementCollection
  @CollectionTable(
      name = "announcement_card_page",
      joinColumns = @JoinColumn(name = "slot_format", nullable = false))
  @MapKeyColumn(name = "position", nullable = false)
  private Map<Integer, AnnouncementPageValue> pages = new HashMap<>();

  /** Converts this occupied slot to a detached publication with ordered pages. */
  Publication snapshot() {
    if (format == Format.BANNER) {
      return new Publication(
          format, publicationId, endsAt, null, new Banner(bannerText, bannerTone));
    }
    Copy copy =
        cardTitle == null && cardSecondaryText == null
            ? null
            : new Copy(cardTitle, cardSecondaryText);
    Action action =
        actionKind == null
            ? null
            : new Action(actionLabel, actionKind, actionResourceId, actionUrl);
    Palette palette =
        footerColor == null && actionColor == null ? null : new Palette(footerColor, actionColor);
    List<Page> orderedPages =
        pages.entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .map(entry -> entry.getValue().snapshot(entry.getKey()))
            .toList();
    return new Publication(
        format,
        publicationId,
        endsAt,
        new Card(cardTextMode, copy, action, palette, orderedPages),
        null);
  }

  /** Replaces this slot's snapshot, or clears it when the accepted publication is absent. */
  void setPublication(Publication publication) {
    publicationId = publication == null ? null : publication.publicationId();
    endsAt = publication == null ? null : publication.endsAt();

    Card card = publication == null ? null : publication.card();
    Copy shared = card == null ? null : card.sharedCopy();
    Action action = card == null ? null : card.action();
    Palette palette = card == null ? null : card.palette();
    cardTextMode = card == null ? null : card.textMode();
    cardTitle = shared == null ? null : shared.title();
    cardSecondaryText = shared == null ? null : shared.secondaryText();
    actionLabel = action == null ? null : action.label();
    actionKind = action == null ? null : action.kind();
    actionResourceId = action == null ? null : action.resourceId();
    actionUrl = action == null ? null : action.url();
    footerColor = palette == null ? null : palette.footerColor();
    actionColor = palette == null ? null : palette.actionColor();
    if (format == Format.CARD) {
      pages.clear();
      if (card != null) {
        for (Page page : card.pages()) {
          pages.put(page.position(), new AnnouncementPageValue(page));
        }
      }
    }

    Banner banner = publication == null ? null : publication.banner();
    bannerText = banner == null ? null : banner.text();
    bannerTone = banner == null ? null : banner.tone();
  }
}
