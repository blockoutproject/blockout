package com.blockout.backend.announcements.application;

import static com.blockout.backend.access.domain.Permission.MANAGE_ANNOUNCEMENTS;
import static com.blockout.backend.shared.mapping.TemporalMapping.toDate;

import com.blockout.backend.access.application.CurrentPermissions;
import com.blockout.backend.announcements.domain.PublicationPeriod;
import com.blockout.backend.announcements.infrastructure.AnnouncementEntity;
import com.blockout.backend.announcements.infrastructure.AnnouncementRepository;
import com.blockout.backend.announcements.infrastructure.OrderedImageRepository;
import com.blockout.backend.announcements.infrastructure.SharedDraftRepository;
import com.blockout.backend.generated.mobile.model.ActiveAnnouncementResponse;
import com.blockout.backend.generated.mobile.model.AnnouncementOverviewResponse;
import com.blockout.backend.generated.mobile.model.AnnouncementTotalsResponse;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import com.blockout.backend.generated.mobile.model.ScheduledAnnouncementResponse;
import com.blockout.backend.shared.image.ImageObjects;
import java.time.Clock;
import java.util.ArrayList;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Operator-only reads use the current grant and ignore any personal viewing state. */
@Service
@RequiredArgsConstructor
public class ReadPublishing {
  private final CurrentPermissions permissions;
  private final SharedDraftRepository drafts;
  private final AnnouncementRepository announcements;
  private final OrderedImageRepository images;
  private final ImageObjects objects;
  private final PublishingMapper mapper;
  private final Clock clock;

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public AnnouncementOverviewResponse overview(UUID actor) {
    permissions.requireForRead(actor, MANAGE_ANNOUNCEMENTS);
    var now = clock.instant();
    var overview =
        new AnnouncementOverviewResponse(
            PublicationPeriod.today(now), drafts.current().getMessage() != null, new ArrayList<>());
    for (var row : announcements.findByEndsAtAfterOrderByStartsAt(now)) {
      if (row.getStartsAt().isAfter(now)) {
        overview.addScheduledItem(scheduled(row));
      } else {
        overview.active(
            new ActiveAnnouncementResponse(
                row.getId(),
                toDate(row.getStartsAt()),
                toDate(row.getEndsAt()),
                mapper.message(row.getMessage(), row.getImages()),
                new AnnouncementTotalsResponse(
                    row.getAutomaticDisplays(), row.getVoluntaryOpenings(), row.getLinkClicks())));
      }
    }
    return overview;
  }

  private static ScheduledAnnouncementResponse scheduled(AnnouncementEntity row) {
    var first = row.getImages().isEmpty() ? null : row.getImages().getFirst();
    String label =
        row.getMessage()
            .label(first == null ? null : first.getTitle(), first == null ? null : first.getText());
    return new ScheduledAnnouncementResponse(
        row.getId(), label, toDate(row.getStartsAt()), toDate(row.getEndsAt()));
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public EditableAnnouncementResponse editable(UUID actor, UUID id) {
    permissions.requireForRead(actor, MANAGE_ANNOUNCEMENTS);
    var now = clock.instant();
    var row = announcements.findByIdAndEndsAtAfter(id, now).orElseThrow(NotFound::new);
    return mapper.editable(row, row.getImages(), now);
  }

  /** Fetch private bytes only after both current grant and ownership reads have completed. */
  public Image image(UUID actor, UUID id) {
    permissions.requireForRead(actor, MANAGE_ANNOUNCEMENTS);
    var image = images.editable(id, clock.instant()).orElseThrow(NotFound::new);
    return new Image(objects.read(image.getObjectKey()), image.getMediaType());
  }

  public record Image(byte[] bytes, String mediaType) {}

  public static final class NotFound extends RuntimeException {}
}
