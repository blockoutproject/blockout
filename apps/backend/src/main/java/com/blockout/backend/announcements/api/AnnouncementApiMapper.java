package com.blockout.backend.announcements.api;

import com.blockout.backend.announcements.application.AnnouncementDraft;
import com.blockout.backend.announcements.application.AnnouncementDraft.CardDraft;
import com.blockout.backend.announcements.application.AnnouncementDraft.DraftPage;
import com.blockout.backend.announcements.application.AnnouncementRefused;
import com.blockout.backend.announcements.application.AnnouncementRefused.Reason;
import com.blockout.backend.announcements.domain.Announcement.Action;
import com.blockout.backend.announcements.domain.Announcement.ActionKind;
import com.blockout.backend.announcements.domain.Announcement.Banner;
import com.blockout.backend.announcements.domain.Announcement.Copy;
import com.blockout.backend.announcements.domain.Announcement.Palette;
import com.blockout.backend.announcements.domain.Announcement.Publication;
import com.blockout.backend.announcements.domain.Announcement.Slot;
import com.blockout.backend.announcements.domain.Announcement.TextMode;
import com.blockout.backend.announcements.domain.Announcement.Tone;
import com.blockout.backend.generated.mobile.model.AnnouncementAction;
import com.blockout.backend.generated.mobile.model.AnnouncementActionDraft;
import com.blockout.backend.generated.mobile.model.AnnouncementActionKindEnum;
import com.blockout.backend.generated.mobile.model.AnnouncementBannerContent;
import com.blockout.backend.generated.mobile.model.AnnouncementBannerPublication;
import com.blockout.backend.generated.mobile.model.AnnouncementBannerToneEnum;
import com.blockout.backend.generated.mobile.model.AnnouncementCardDraft;
import com.blockout.backend.generated.mobile.model.AnnouncementCardPage;
import com.blockout.backend.generated.mobile.model.AnnouncementCardPublication;
import com.blockout.backend.generated.mobile.model.AnnouncementCopy;
import com.blockout.backend.generated.mobile.model.AnnouncementCopyDraft;
import com.blockout.backend.generated.mobile.model.AnnouncementPalette;
import com.blockout.backend.generated.mobile.model.AnnouncementPaletteDraft;
import com.blockout.backend.generated.mobile.model.AnnouncementPublicationSummary;
import com.blockout.backend.generated.mobile.model.AnnouncementSettingsResponse;
import com.blockout.backend.generated.mobile.model.AnnouncementSlotSummary;
import com.blockout.backend.generated.mobile.model.AnnouncementTextModeEnum;
import com.blockout.backend.generated.mobile.model.AnnouncementsResponse;
import com.blockout.backend.generated.mobile.model.PublishAnnouncementRequest;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** Maps accepted values to generated transport objects, including required nullable slot fields. */
final class AnnouncementApiMapper {
  private AnnouncementApiMapper() {}

  static AnnouncementDraft toDraft(PublishAnnouncementRequest request) {
    var expected = request.getExpectedPublicationId();
    if (expected == null || !expected.isPresent()) {
      throw new AnnouncementRefused(Reason.INVALID_INPUT);
    }
    return new AnnouncementDraft(
        expected.get(),
        request.getEndsAt() == null ? null : request.getEndsAt().toInstant(),
        cardDraft(request.getCard()),
        bannerDraft(request.getBanner()));
  }

  static AnnouncementsResponse toSnapshot(List<Publication> active) {
    AnnouncementCardPublication card = null;
    AnnouncementBannerPublication banner = null;
    for (Publication publication : active) {
      switch (publication.format()) {
        case CARD -> card = toCard(publication);
        case BANNER -> banner = toBanner(publication);
      }
    }
    return new AnnouncementsResponse(card, banner);
  }

  static AnnouncementSettingsResponse toSettings(List<Slot> slots) {
    var response = new AnnouncementSettingsResponse();
    for (Slot slot : slots) {
      var summary = new AnnouncementSlotSummary(slot.publicationId()).endsAt(utc(slot.endsAt()));
      switch (slot.format()) {
        case CARD -> response.setCard(summary);
        case BANNER -> response.setBanner(summary);
      }
    }
    return response;
  }

  static AnnouncementPublicationSummary toSummary(Publication publication) {
    return new AnnouncementPublicationSummary(publication.publicationId())
        .endsAt(utc(publication.endsAt()));
  }

  private static CardDraft cardDraft(AnnouncementCardDraft card) {
    if (card == null) {
      return null;
    }
    return new CardDraft(
        TextMode.valueOf(card.getTextMode().name()),
        copyDraft(card.getSharedCopy()),
        actionDraft(card.getAction()),
        paletteDraft(card.getPalette()),
        card.getPages().stream()
            .map(
                page -> {
                  if (page == null) {
                    throw new AnnouncementRefused(Reason.INVALID_INPUT);
                  }
                  return new DraftPage(displayText(page.getAltText()), copyDraft(page.getCopy()));
                })
            .toList());
  }

  private static Banner bannerDraft(AnnouncementBannerContent banner) {
    return banner == null
        ? null
        : new Banner(displayText(banner.getText()), Tone.valueOf(banner.getTone().name()));
  }

  private static Copy copyDraft(AnnouncementCopyDraft copy) {
    if (copy == null || (copy.getTitle() == null && copy.getSecondaryText() == null)) {
      return null;
    }
    return new Copy(displayText(copy.getTitle()), displayText(copy.getSecondaryText()));
  }

  private static Action actionDraft(AnnouncementActionDraft action) {
    return action == null
        ? null
        : new Action(
            displayText(action.getLabel()),
            ActionKind.valueOf(action.getKind().name()),
            action.getResourceId(),
            action.getUrl() == null ? null : action.getUrl().toString());
  }

  private static Palette paletteDraft(AnnouncementPaletteDraft palette) {
    if (palette == null || (palette.getFooterColor() == null && palette.getActionColor() == null)) {
      return null;
    }
    return new Palette(palette.getFooterColor(), palette.getActionColor());
  }

  private static String displayText(String value) {
    if (value == null) {
      return null;
    }
    String stripped = value.strip();
    if (stripped.isEmpty() || stripped.indexOf(0) >= 0) {
      throw new AnnouncementRefused(Reason.INVALID_INPUT);
    }
    return stripped;
  }

  private static AnnouncementCardPublication toCard(Publication publication) {
    var card = publication.card();
    List<AnnouncementCardPage> pages =
        card.pages().stream()
            .map(
                page ->
                    new AnnouncementCardPage(
                            page.position(),
                            "/announcements/"
                                + publication.publicationId()
                                + "/images/"
                                + page.position(),
                            page.width(),
                            page.height(),
                            page.altText())
                        .copy(toCopy(page.copy())))
            .toList();
    return new AnnouncementCardPublication(
            publication.publicationId(),
            AnnouncementTextModeEnum.valueOf(card.textMode().name()),
            pages)
        .endsAt(utc(publication.endsAt()))
        .sharedCopy(toCopy(card.sharedCopy()))
        .action(toAction(card.action()))
        .palette(toPalette(card.palette()));
  }

  private static AnnouncementBannerPublication toBanner(Publication publication) {
    var banner = publication.banner();
    return new AnnouncementBannerPublication(
            publication.publicationId(),
            banner.text(),
            AnnouncementBannerToneEnum.valueOf(banner.tone().name()))
        .endsAt(utc(publication.endsAt()));
  }

  private static AnnouncementCopy toCopy(Copy copy) {
    return copy == null
        ? null
        : new AnnouncementCopy().title(copy.title()).secondaryText(copy.secondaryText());
  }

  private static AnnouncementAction toAction(Action action) {
    return action == null
        ? null
        : new AnnouncementAction(
                action.label(), AnnouncementActionKindEnum.valueOf(action.kind().name()))
            .resourceId(action.resourceId())
            .url(action.url() == null ? null : URI.create(action.url()));
  }

  private static AnnouncementPalette toPalette(Palette palette) {
    return palette == null
        ? null
        : new AnnouncementPalette()
            .footerColor(palette.footerColor())
            .actionColor(palette.actionColor());
  }

  private static OffsetDateTime utc(Instant time) {
    return time == null ? null : time.atOffset(ZoneOffset.UTC);
  }
}
