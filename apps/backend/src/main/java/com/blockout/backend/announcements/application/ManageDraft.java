package com.blockout.backend.announcements.application;

import com.blockout.backend.access.application.ActionAuthorization;
import com.blockout.backend.access.application.CurrentPermissions;
import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.announcements.application.AnnouncementImages.Batch;
import com.blockout.backend.announcements.application.AnnouncementImages.Selection;
import com.blockout.backend.announcements.domain.Message;
import com.blockout.backend.announcements.domain.PublicationPeriod;
import com.blockout.backend.announcements.infrastructure.OrderedImageEntity;
import com.blockout.backend.announcements.infrastructure.OrderedImageRepository;
import com.blockout.backend.announcements.infrastructure.SharedDraftEntity;
import com.blockout.backend.announcements.infrastructure.SharedDraftRepository;
import com.blockout.backend.generated.mobile.model.AnnouncementDraftResponse;
import com.blockout.backend.generated.mobile.model.SharedDraftResponse;
import com.blockout.backend.shared.image.ImageObjects;
import com.blockout.backend.shared.image.ImageObjects.Change;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** One shared slot. Each successful save replaces all fields and image associations. */
@Service
@Transactional(propagation = Propagation.NEVER)
@RequiredArgsConstructor
public class ManageDraft {
  private final SharedDraftRepository drafts;
  private final OrderedImageRepository storedImages;
  private final AnnouncementImages images;
  private final PublishingMapper mapper;
  private final CurrentPermissions permissions;
  private final ActionAuthorization authorization;
  private final ImageObjects objects;
  private final TransactionTemplate transactions;

  /** The exact editor input, with new files already decoded outside the write transaction. */
  public record Submission(
      Message message, List<Selection> images, LocalDate startDate, LocalDate endDate) {
    Message confirmedMessage() {
      return message.confirmed(images.stream().map(Selection::title).toList());
    }

    PublicationPeriod starting(Instant now) {
      return PublicationPeriod.starting(startDate, endDate, now);
    }
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public SharedDraftResponse read(UUID actor) {
    requireOperator(actor);
    SharedDraftEntity draft = drafts.current();
    SharedDraftResponse result = new SharedDraftResponse();
    if (draft.getMessage() != null) {
      result.draft(snapshot(draft, storedImages.findByDraftOrderByPosition(draft)));
    }
    return result;
  }

  public AnnouncementDraftResponse save(UUID actor, Submission input) {
    requireOperator(actor);
    return edit(
        actor,
        input.images(),
        (draft, batch) -> {
          List<OrderedImageEntity> ordered = batch.replaceDraft(draft);
          draft.replace(input.message(), input.startDate(), input.endDate());
          return snapshot(draft, ordered);
        });
  }

  public void discard(UUID actor) {
    requireOperator(actor);
    edit(
        actor,
        List.of(),
        (draft, batch) -> {
          batch.replaceDraft(draft);
          draft.clear();
          return null;
        });
  }

  /** Check before inspecting private targets, validating submitted content or uploading files. */
  void requireOperator(UUID actor) {
    permissions.requireForRead(actor, Permission.MANAGE_ANNOUNCEMENTS);
  }

  /**
   * All editorial changes upload before taking the shared slot, then lock and recheck the original
   * operator through commit. Closing the change releases only obsolete objects.
   */
  <T> T edit(UUID actor, List<Selection> entries, BiFunction<SharedDraftEntity, Batch, T> accept) {
    try (Change change = objects.change()) {
      Batch batch = images.upload(change, entries);
      return transactions.execute(
          status -> {
            SharedDraftEntity draft = drafts.currentForUpdate();
            authorization.require(actor, Permission.MANAGE_ANNOUNCEMENTS);
            T result = accept.apply(draft, batch);
            // Detect rejected SQL writes while unpublished uploads can still be discarded.
            status.flush();
            return result;
          });
    }
  }

  private AnnouncementDraftResponse snapshot(
      SharedDraftEntity draft, List<OrderedImageEntity> ordered) {
    return new AnnouncementDraftResponse(mapper.message(draft.getMessage(), ordered))
        .startDate(draft.getStartDate())
        .endDate(draft.getEndDate());
  }
}
