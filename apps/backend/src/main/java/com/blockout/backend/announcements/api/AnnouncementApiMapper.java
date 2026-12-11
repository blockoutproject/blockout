package com.blockout.backend.announcements.api;

import com.blockout.backend.announcements.application.AnnouncementDraft;
import com.blockout.backend.announcements.application.AnnouncementDraft.CardDraft;
import com.blockout.backend.announcements.application.AnnouncementDraft.DraftPage;
import com.blockout.backend.announcements.application.AnnouncementRefused;
import com.blockout.backend.announcements.application.AnnouncementRefused.Reason;
import com.blockout.backend.announcements.domain.Announcement.Action;
import com.blockout.backend.announcements.domain.Announcement.Banner;
import com.blockout.backend.announcements.domain.Announcement.Copy;
import com.blockout.backend.announcements.domain.Announcement.Page;
import com.blockout.backend.announcements.domain.Announcement.Palette;
import com.blockout.backend.announcements.domain.Announcement.Publication;
import com.blockout.backend.announcements.domain.Announcement.Slot;
import com.blockout.backend.announcements.domain.Announcement.TextMode;
import com.blockout.backend.config.MappingConfiguration;
import com.blockout.backend.generated.mobile.api.AnnouncementsApi;
import com.blockout.backend.generated.mobile.model.AnnouncementAction;
import com.blockout.backend.generated.mobile.model.AnnouncementActionDraft;
import com.blockout.backend.generated.mobile.model.AnnouncementBannerContent;
import com.blockout.backend.generated.mobile.model.AnnouncementBannerPublication;
import com.blockout.backend.generated.mobile.model.AnnouncementCardDraft;
import com.blockout.backend.generated.mobile.model.AnnouncementCardDraftPage;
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
import com.blockout.backend.shared.mapping.TemporalMapping;
import com.blockout.backend.shared.mapping.UriMapping;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.springframework.web.util.UriComponentsBuilder;

/** Maps generated contracts, keeping publication composition and explicit nulls at the boundary. */
@Mapper(
    config = MappingConfiguration.class,
    uses = {TemporalMapping.class, UriMapping.class})
public abstract class AnnouncementApiMapper {

  AnnouncementDraft toDraft(PublishAnnouncementRequest request) {
    var expected = request.getExpectedPublicationId();
    if (expected == null || !expected.isPresent()) {
      throw new AnnouncementRefused(Reason.INVALID_INPUT);
    }
    return new AnnouncementDraft(
        expected.get(),
        TemporalMapping.toInstant(request.getEndsAt()),
        cardDraft(request.getCard()),
        bannerDraft(request.getBanner()));
  }

  AnnouncementsResponse toSnapshot(List<Publication> active) {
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

  AnnouncementSettingsResponse toSettings(List<Slot> slots) {
    var response = new AnnouncementSettingsResponse();
    for (Slot slot : slots) {
      var summary =
          new AnnouncementSlotSummary(slot.publicationId())
              .endsAt(TemporalMapping.toDate(slot.endsAt()));
      switch (slot.format()) {
        case CARD -> response.setCard(summary);
        case BANNER -> response.setBanner(summary);
      }
    }
    return response;
  }

  @Mapping(target = "additionalProperties", ignore = true)
  abstract AnnouncementPublicationSummary toSummary(Publication publication);

  abstract CardDraft cardDraft(AnnouncementCardDraft card);

  @Mapping(target = "altText", qualifiedByName = "displayText")
  abstract DraftPage pageDraft(AnnouncementCardDraftPage page);

  @Mapping(target = "text", qualifiedByName = "displayText")
  abstract Banner bannerDraft(AnnouncementBannerContent banner);

  @Mapping(target = "label", qualifiedByName = "displayText")
  abstract Action actionDraft(AnnouncementActionDraft action);

  abstract Palette paletteDraft(AnnouncementPaletteDraft palette);

  Copy copyDraft(AnnouncementCopyDraft copy) {
    if (copy == null || (copy.getTitle() == null && copy.getSecondaryText() == null)) {
      return null;
    }
    return new Copy(displayText(copy.getTitle()), displayText(copy.getSecondaryText()));
  }

  @Named("displayText")
  String displayText(String value) {
    if (value == null) {
      return null;
    }
    String stripped = value.strip();
    if (stripped.isEmpty() || stripped.indexOf(0) >= 0) {
      throw new AnnouncementRefused(Reason.INVALID_INPUT);
    }
    return stripped;
  }

  private AnnouncementCardPublication toCard(Publication publication) {
    var card = publication.card();
    var media = UriComponentsBuilder.fromPath(AnnouncementsApi.PATH_GET_ANNOUNCEMENT_IMAGE).build();
    List<AnnouncementCardPage> pages =
        card.pages().stream()
            .map(
                page ->
                    toPage(page)
                        .imageUrl(
                            media
                                .expand(publication.publicationId(), page.position())
                                .toUriString()))
            .toList();
    return new AnnouncementCardPublication(
            publication.publicationId(), toTextMode(card.textMode()), pages)
        .endsAt(TemporalMapping.toDate(publication.endsAt()))
        .sharedCopy(toCopy(card.sharedCopy()))
        .action(toAction(card.action()))
        .palette(toPalette(card.palette()));
  }

  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(target = "text", source = "banner.text")
  @Mapping(target = "tone", source = "banner.tone")
  abstract AnnouncementBannerPublication toBanner(Publication publication);

  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(target = "imageUrl", ignore = true)
  abstract AnnouncementCardPage toPage(Page page);

  abstract AnnouncementTextModeEnum toTextMode(TextMode mode);

  @Mapping(target = "additionalProperties", ignore = true)
  abstract AnnouncementCopy toCopy(Copy copy);

  @Mapping(target = "additionalProperties", ignore = true)
  abstract AnnouncementAction toAction(Action action);

  @Mapping(target = "additionalProperties", ignore = true)
  abstract AnnouncementPalette toPalette(Palette palette);
}
