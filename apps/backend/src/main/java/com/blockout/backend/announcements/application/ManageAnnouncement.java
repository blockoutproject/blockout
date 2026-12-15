package com.blockout.backend.announcements.application;

import com.blockout.backend.announcements.application.ManageDraft.Submission;
import com.blockout.backend.announcements.domain.InvalidAnnouncement;
import com.blockout.backend.announcements.domain.Message;
import com.blockout.backend.announcements.domain.PublicationPeriod;
import com.blockout.backend.announcements.infrastructure.AnnouncementEntity;
import com.blockout.backend.announcements.infrastructure.AnnouncementRepository;
import com.blockout.backend.announcements.infrastructure.OrderedImageEntity;
import com.blockout.backend.generated.mobile.model.AnnouncementStageEnum;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Use the shared editorial lock but change only the requested publication. */
@Service
@RequiredArgsConstructor
public class ManageAnnouncement {
  private final ManageDraft drafts;
  private final AnnouncementRepository announcements;
  private final PublishAnnouncement publications;
  private final PublishingMapper mapper;

  public EditableAnnouncementResponse change(
      UUID actor,
      UUID id,
      AnnouncementStageEnum expectedStage,
      Submission input,
      UUID expectedActiveId) {
    drafts.requireOperator(actor);
    if (!announcements.existsByIdAndEndsAtAfter(id, publications.acceptanceTime())) {
      throw new ReadPublishing.NotFound();
    }
    Message message = input.confirmedMessage();
    return drafts.edit(
        actor,
        input.images(),
        (_, batch) -> {
          AnnouncementEntity target = targetForWrite(id);
          List<OrderedImageEntity> ordered = batch.replacePublication(target);
          Instant now = publications.acceptanceTime();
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
        });
  }

  public void remove(UUID actor, UUID id, AnnouncementStageEnum expectedStage) {
    drafts.requireOperator(actor);
    drafts.edit(
        actor,
        List.of(),
        (_, batch) -> {
          AnnouncementEntity target = targetForWrite(id);
          Instant now = publications.acceptanceTime();
          requireStage(target, expectedStage, now);
          if (expectedStage == AnnouncementStageEnum.SCHEDULED) {
            batch.replacePublication(target);
            announcements.delete(target);
          } else {
            target.endAt(now);
          }
          return null;
        });
  }

  private AnnouncementEntity targetForWrite(UUID id) {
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
