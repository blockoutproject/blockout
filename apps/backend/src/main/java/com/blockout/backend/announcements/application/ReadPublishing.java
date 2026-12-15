package com.blockout.backend.announcements.application;

import static com.blockout.backend.shared.mapping.TemporalMapping.toDate;

import com.blockout.backend.access.application.CurrentPermissions;
import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.announcements.domain.PublicationPeriod;
import com.blockout.backend.announcements.infrastructure.AnnouncementEntity;
import com.blockout.backend.announcements.infrastructure.AnnouncementRepository;
import com.blockout.backend.announcements.infrastructure.OrderedImageEntity;
import com.blockout.backend.announcements.infrastructure.OrderedImageRepository;
import com.blockout.backend.announcements.infrastructure.SharedDraftRepository;
import com.blockout.backend.generated.mobile.model.ActiveAnnouncementResponse;
import com.blockout.backend.generated.mobile.model.AnnouncementOverviewResponse;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import com.blockout.backend.generated.mobile.model.ScheduledAnnouncementResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Operator-only reads use the current grant and ignore any personal viewing state. */
@Service
@RequiredArgsConstructor
public class ReadPublishing {
  private final CurrentPermissions permissions;
  private final SharedDraftRepository drafts;
  private final AnnouncementRepository announcements;
  private final OrderedImageRepository images;
  private final AnnouncementImages files;
  private final PublishingMapper mapper;
  private final Clock clock;

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public AnnouncementOverviewResponse overview(UUID actor) {
    permissions.requireForRead(actor, Permission.MANAGE_ANNOUNCEMENTS);
    Instant now = PublishAnnouncement.observationTime(clock);
    AnnouncementOverviewResponse overview =
        new AnnouncementOverviewResponse(
            PublicationPeriod.today(now), drafts.current().getMessage() != null, new ArrayList<>());
    for (AnnouncementEntity row : announcements.findByEndsAtAfterOrderByStartsAt(now)) {
      if (row.isScheduledAt(now)) {
        overview.addScheduledItem(scheduled(row));
      } else {
        overview.active(
            new ActiveAnnouncementResponse(
                row.getId(),
                toDate(row.getStartsAt()),
                toDate(row.getEndsAt()),
                mapper.message(row.getMessage(), row.getImages()),
                PublishingMapper.totals(row)));
      }
    }
    return overview;
  }

  private static ScheduledAnnouncementResponse scheduled(AnnouncementEntity row) {
    OrderedImageEntity first = row.getImages().isEmpty() ? null : row.getImages().getFirst();
    return new ScheduledAnnouncementResponse(
            row.getId(),
            PublishingMapper.label(row, first),
            toDate(row.getStartsAt()),
            toDate(row.getEndsAt()))
        .cover(PublishingMapper.cover(first));
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public EditableAnnouncementResponse editable(UUID actor, UUID id) {
    permissions.requireForRead(actor, Permission.MANAGE_ANNOUNCEMENTS);
    Instant now = PublishAnnouncement.observationTime(clock);
    AnnouncementEntity row =
        announcements.findByIdAndEndsAtAfter(id, now).orElseThrow(NotFound::new);
    return mapper.editable(row, row.getImages(), now);
  }

  /** Fetch private bytes only after both current grant and ownership reads have completed. */
  @Transactional(propagation = Propagation.NEVER)
  public Optional<AnnouncementImages.Image> image(UUID actor, UUID id) {
    permissions.requireForRead(actor, Permission.MANAGE_ANNOUNCEMENTS);
    return images.forOperator(id, PublishAnnouncement.observationTime(clock)).map(files::read);
  }

  public static final class NotFound extends RuntimeException {}
}
