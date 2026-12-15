package com.blockout.backend.announcements.application;

import static com.blockout.backend.access.domain.Permission.MANAGE_ANNOUNCEMENTS;

import com.blockout.backend.access.application.CurrentPermissions;
import com.blockout.backend.announcements.application.ManageDraft.Submission;
import com.blockout.backend.announcements.domain.InvalidAnnouncement;
import com.blockout.backend.announcements.domain.PublicationPeriod;
import com.blockout.backend.announcements.infrastructure.AnnouncementEntity;
import com.blockout.backend.announcements.infrastructure.AnnouncementRepository;
import com.blockout.backend.generated.mobile.model.AnnouncementStageEnum;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Use the shared editorial lock but change only the requested publication. */
@Service
@RequiredArgsConstructor
public class ManageAnnouncement {
  private final ManageDraft drafts;
  private final CurrentPermissions permissions;
  private final AnnouncementRepository announcements;
  private final AnnouncementImages images;
  private final PublishAnnouncement publications;
  private final PublishingMapper mapper;

  @Transactional
  public EditableAnnouncementResponse change(
      UUID actor,
      UUID id,
      AnnouncementStageEnum expectedStage,
      Submission input,
      UUID expectedActiveId) {
    var target = targetForWrite(actor, id);
    var message = input.confirmedMessage();
    var ordered = images.replacePublication(target, input.images());

    var now = publications.acceptanceTime();
    requireStage(target, expectedStage, now);
    PublicationPeriod period;
    if (expectedStage == AnnouncementStageEnum.ACTIVE) {
      if (input.startDate() != null || expectedActiveId != null) {
        throw new InvalidAnnouncement();
      }
      period = PublicationPeriod.correcting(target.getStartsAt(), input.endDate(), now);
    } else {
      period = PublicationPeriod.starting(input.startDate(), input.endDate(), now);
    }
    publications.reserve(period, now, expectedActiveId, id);
    target.replace(message, period);
    return mapper.editable(target, ordered, now);
  }

  @Transactional
  public void remove(UUID actor, UUID id, AnnouncementStageEnum expectedStage) {
    permissions.requireForRead(actor, MANAGE_ANNOUNCEMENTS);
    var target = targetForWrite(actor, id);
    var now = publications.acceptanceTime();
    requireStage(target, expectedStage, now);
    if (expectedStage == AnnouncementStageEnum.SCHEDULED) {
      images.replacePublication(target, List.of());
      announcements.delete(target);
    } else {
      target.endAt(now);
    }
  }

  private AnnouncementEntity targetForWrite(UUID actor, UUID id) {
    drafts.lockForWrite(actor);
    return announcements.findById(id).orElseThrow(ReadPublishing.NotFound::new);
  }

  private static void requireStage(
      AnnouncementEntity target, AnnouncementStageEnum expected, Instant now) {
    if (!target.getEndsAt().isAfter(now)) {
      throw new ReadPublishing.NotFound();
    }
    boolean expectScheduled = expected == AnnouncementStageEnum.SCHEDULED;
    if (target.isScheduledAt(now) != expectScheduled) {
      throw new StageConflict();
    }
  }

  public static final class StageConflict extends RuntimeException {}
}
