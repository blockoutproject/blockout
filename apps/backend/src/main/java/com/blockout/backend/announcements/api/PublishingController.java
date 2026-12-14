package com.blockout.backend.announcements.api;

import com.blockout.backend.accounts.api.CurrentAccount;
import com.blockout.backend.announcements.application.ManageDraft;
import com.blockout.backend.announcements.application.PublishAnnouncement;
import com.blockout.backend.announcements.application.ReadPublishing;
import com.blockout.backend.generated.mobile.api.AnnouncementPublishingApi;
import com.blockout.backend.generated.mobile.model.AnnouncementDraftResponse;
import com.blockout.backend.generated.mobile.model.AnnouncementOverviewResponse;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import com.blockout.backend.generated.mobile.model.PublishAnnouncementRequest;
import com.blockout.backend.generated.mobile.model.SaveAnnouncementDraftRequest;
import com.blockout.backend.generated.mobile.model.SharedDraftResponse;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.util.UriTemplate;

/** Generated private operations. Ordinary admission and explicit bypass run in the mobile chain. */
@RestController
@RequiredArgsConstructor
public class PublishingController implements AnnouncementPublishingApi {
  private final CurrentAccount account;
  private final AnnouncementSubmissions submissions;
  private final ManageDraft drafts;
  private final PublishAnnouncement publications;
  private final ReadPublishing reads;

  @Override
  public ResponseEntity<AnnouncementOverviewResponse> getAnnouncementOverview(Boolean bypass) {
    return AnnouncementResponses.ok(reads.overview(account.id()));
  }

  @Override
  public ResponseEntity<SharedDraftResponse> getAnnouncementDraft(Boolean bypass) {
    return AnnouncementResponses.ok(drafts.read(account.id()));
  }

  @Override
  public ResponseEntity<AnnouncementDraftResponse> saveAnnouncementDraft(
      SaveAnnouncementDraftRequest metadata, Boolean bypass, List<MultipartFile> images) {
    UUID actor = account.id();
    var input =
        submissions.prepare(
            actor, metadata.getMessage(), metadata.getStartDate(), metadata.getEndDate(), images);
    return AnnouncementResponses.ok(drafts.save(actor, input));
  }

  @Override
  public ResponseEntity<Void> discardAnnouncementDraft(Boolean bypass) {
    drafts.discard(account.id());
    return AnnouncementResponses.noContent();
  }

  @Override
  public ResponseEntity<EditableAnnouncementResponse> publishAnnouncement(
      PublishAnnouncementRequest metadata, Boolean bypass, List<MultipartFile> images) {
    UUID actor = account.id();
    var input =
        submissions.prepare(
            actor, metadata.getMessage(), metadata.getStartDate(), metadata.getEndDate(), images);
    var created = publications.publish(actor, input, metadata.getExpectedActiveId());
    return ResponseEntity.created(
            new UriTemplate(PATH_GET_EDITABLE_ANNOUNCEMENT).expand(created.getId()))
        .cacheControl(CacheControl.noStore())
        .body(created);
  }

  @Override
  public ResponseEntity<EditableAnnouncementResponse> getEditableAnnouncement(
      UUID id, Boolean bypass) {
    return AnnouncementResponses.ok(reads.editable(account.id(), id));
  }

  @Override
  public ResponseEntity<Resource> getOperatorAnnouncementImage(UUID imageId, Boolean bypass) {
    return AnnouncementResponses.image(reads.image(account.id(), imageId));
  }
}
