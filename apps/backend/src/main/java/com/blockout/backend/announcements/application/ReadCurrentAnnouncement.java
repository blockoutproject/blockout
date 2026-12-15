package com.blockout.backend.announcements.application;

import static com.blockout.backend.shared.mapping.TemporalMapping.toDate;

import com.blockout.backend.announcements.infrastructure.AnnouncementEntity;
import com.blockout.backend.announcements.infrastructure.AnnouncementRepository;
import com.blockout.backend.announcements.infrastructure.OrderedImageRepository;
import com.blockout.backend.generated.mobile.api.AnnouncementsApi;
import com.blockout.backend.generated.mobile.model.AnnouncementMessageResponse;
import com.blockout.backend.generated.mobile.model.CurrentAnnouncementResponse;
import com.blockout.backend.generated.mobile.model.VisibleAnnouncementResponse;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriTemplate;

/** Each consultation observes the live publication independently of any earlier display. */
@Service
@RequiredArgsConstructor
public class ReadCurrentAnnouncement {
  private static final UriTemplate IMAGE_PATH =
      new UriTemplate(AnnouncementsApi.PATH_GET_ANNOUNCEMENT_IMAGE);
  private final AnnouncementRepository announcements;
  private final OrderedImageRepository images;
  private final AnnouncementImages files;
  private final PublishingMapper mapper;
  private final Clock clock;

  @Transactional(readOnly = true)
  public CurrentAnnouncementResponse current() {
    CurrentAnnouncementResponse response = new CurrentAnnouncementResponse();
    announcements
        .active(PublishAnnouncement.observationTime(clock))
        .map(this::visible)
        .ifPresent(response::announcement);
    return response;
  }

  private VisibleAnnouncementResponse visible(AnnouncementEntity row) {
    AnnouncementMessageResponse message =
        mapper.message(
            row.getMessage(),
            row.getImages(),
            imageId -> IMAGE_PATH.expand(row.getId(), imageId).toString());
    // The editor can retain wording from the other mode.
    switch (message.getWordingMode()) {
      case SHARED -> message.getImages().forEach(image -> image.title(null).text(null));
      case PER_IMAGE -> message.title(null).text(null);
    }
    return new VisibleAnnouncementResponse(row.getId(), toDate(row.getEndsAt()), message);
  }

  @Transactional(propagation = Propagation.NEVER)
  public Optional<AnnouncementImages.Image> image(UUID id, UUID imageId) {
    return images.active(id, imageId, PublishAnnouncement.observationTime(clock)).map(files::read);
  }
}
