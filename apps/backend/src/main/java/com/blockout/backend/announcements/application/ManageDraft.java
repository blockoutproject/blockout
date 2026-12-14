package com.blockout.backend.announcements.application;

import static com.blockout.backend.access.domain.Permission.MANAGE_ANNOUNCEMENTS;

import com.blockout.backend.access.application.ActionAuthorization;
import com.blockout.backend.access.application.CurrentPermissions;
import com.blockout.backend.announcements.application.AnnouncementImages.Selection;
import com.blockout.backend.announcements.domain.Message;
import com.blockout.backend.announcements.infrastructure.OrderedImageEntity;
import com.blockout.backend.announcements.infrastructure.OrderedImageRepository;
import com.blockout.backend.announcements.infrastructure.SharedDraftEntity;
import com.blockout.backend.announcements.infrastructure.SharedDraftRepository;
import com.blockout.backend.generated.mobile.model.AnnouncementDraftResponse;
import com.blockout.backend.generated.mobile.model.SharedDraftResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** One shared slot. Each successful save replaces all fields and image associations. */
@Service
@RequiredArgsConstructor
public class ManageDraft {
  private final SharedDraftRepository drafts;
  private final OrderedImageRepository storedImages;
  private final AnnouncementImages images;
  private final PublishingMapper mapper;
  private final CurrentPermissions permissions;
  private final ActionAuthorization authorization;

  /** The exact editor input, with new files already decoded outside the write transaction. */
  public record Submission(
      Message message, List<Selection> images, LocalDate startDate, LocalDate endDate) {
    Message confirmedMessage() {
      return message.confirmed(images.stream().map(Selection::title).toList());
    }
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public SharedDraftResponse read(UUID actor) {
    permissions.requireForRead(actor, MANAGE_ANNOUNCEMENTS);
    var draft = drafts.current();
    var result = new SharedDraftResponse();
    if (draft.getMessage() != null) {
      result.draft(snapshot(draft, storedImages.findByDraftOrderByPosition(draft)));
    }
    return result;
  }

  @Transactional
  public AnnouncementDraftResponse save(UUID actor, Submission input) {
    var draft = lockForWrite(actor);
    var ordered = images.replaceDraft(draft, input.images());
    draft.replace(input.message(), input.startDate(), input.endDate());
    return snapshot(draft, ordered);
  }

  @Transactional
  public void discard(UUID actor) {
    permissions.requireForRead(actor, MANAGE_ANNOUNCEMENTS);
    var draft = lockForWrite(actor);
    images.replaceDraft(draft, List.of());
    draft.clear();
  }

  /** All editorial writes take the slot first, then recheck the original account through commit. */
  @Transactional(propagation = Propagation.MANDATORY)
  SharedDraftEntity lockForWrite(UUID actor) {
    var draft = drafts.currentForUpdate();
    authorization.require(actor, MANAGE_ANNOUNCEMENTS);
    return draft;
  }

  private AnnouncementDraftResponse snapshot(
      SharedDraftEntity draft, List<OrderedImageEntity> ordered) {
    return new AnnouncementDraftResponse(mapper.message(draft.getMessage(), ordered))
        .startDate(draft.getStartDate())
        .endDate(draft.getEndDate());
  }
}
