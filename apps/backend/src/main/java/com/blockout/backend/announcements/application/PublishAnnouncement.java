package com.blockout.backend.announcements.application;

import com.blockout.backend.announcements.application.ManageDraft.Submission;
import com.blockout.backend.announcements.domain.Message;
import com.blockout.backend.announcements.domain.PublicationPeriod;
import com.blockout.backend.announcements.infrastructure.AnnouncementEntity;
import com.blockout.backend.announcements.infrastructure.AnnouncementRepository;
import com.blockout.backend.announcements.infrastructure.OrderedImageEntity;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Confirm only the submitted wording, dates and ordered files, even after another draft save. */
@Service
@RequiredArgsConstructor
public class PublishAnnouncement {
  private final ManageDraft drafts;
  private final AnnouncementRepository announcements;
  private final PublishingMapper mapper;
  private final Clock clock;

  public EditableAnnouncementResponse publish(UUID actor, Submission input, UUID expectedActiveId) {
    drafts.requireOperator(actor);
    Message message = input.confirmedMessage();
    // Reject invalid dates before PUT. Only the locked evaluation can establish the actual start.
    input.starting(acceptanceTime());
    return drafts.edit(
        actor,
        input.images(),
        (draft, batch) -> {
          List<OrderedImageEntity> ordered = batch.replaceDraft(draft);
          Instant now = acceptanceTime();
          PublicationPeriod period = input.starting(now);
          reserve(period, now, expectedActiveId, null);

          AnnouncementEntity publication =
              announcements.save(new AnnouncementEntity(message, period));
          ordered.forEach(image -> image.publish(publication));
          draft.clear();
          return mapper.editable(publication, ordered, now);
        });
  }

  /** Uploads can cross midnight. Decide against the Paris day at acceptance, at SQL precision. */
  Instant acceptanceTime() {
    return observationTime(clock);
  }

  /** Use the publication precision on reads too, before JDBC can round into the next period. */
  static Instant observationTime(Clock clock) {
    return clock.instant().truncatedTo(ChronoUnit.MICROS);
  }

  /** Under the editorial lock, exclude only the edited row before checking replacement. */
  void reserve(PublicationPeriod period, Instant now, UUID expectedActiveId, UUID editedId) {
    List<AnnouncementEntity> overlaps =
        announcements.overlapping(period.startsAt(), period.endsAt()).stream()
            .filter(row -> !row.getId().equals(editedId))
            .toList();
    period.requireAvailable(now, expectedActiveId, overlaps);
    overlaps.forEach(previous -> previous.endAt(now));
  }
}
