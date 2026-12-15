package com.blockout.backend.announcements.application;

import com.blockout.backend.announcements.application.AnnouncementImages.Selection;
import com.blockout.backend.announcements.application.ManageDraft.Submission;
import com.blockout.backend.announcements.domain.PublicationPeriod;
import com.blockout.backend.announcements.infrastructure.AnnouncementEntity;
import com.blockout.backend.announcements.infrastructure.AnnouncementRepository;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Confirm only the submitted wording, dates and ordered files, even after another draft save. */
@Service
@RequiredArgsConstructor
public class PublishAnnouncement {
  private final ManageDraft drafts;
  private final AnnouncementImages images;
  private final AnnouncementRepository announcements;
  private final PublishingMapper mapper;
  private final Clock clock;

  @Transactional
  public EditableAnnouncementResponse publish(UUID actor, Submission input, UUID expectedActiveId) {
    var draft = drafts.lockForWrite(actor);
    var message = input.message().confirmed(input.images().stream().map(Selection::title).toList());
    var ordered = images.replaceDraft(draft, input.images());

    // Uploads can cross midnight. Decide against the Paris day at acceptance, at SQL precision.
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    var period = PublicationPeriod.starting(input.startDate(), input.endDate(), now);
    var overlaps = announcements.overlapping(period.startsAt(), period.endsAt());
    period.requireAvailable(now, expectedActiveId, overlaps);
    overlaps.forEach(previous -> previous.endAt(now));

    var publication =
        announcements.save(new AnnouncementEntity(message, period.startsAt(), period.endsAt()));
    ordered.forEach(image -> image.publish(publication));
    draft.clear();
    return mapper.editable(publication, ordered, now);
  }
}
