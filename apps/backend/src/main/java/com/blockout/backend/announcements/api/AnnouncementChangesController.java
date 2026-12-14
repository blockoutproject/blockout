package com.blockout.backend.announcements.api;

import com.blockout.backend.accounts.api.CurrentAccount;
import com.blockout.backend.announcements.application.ManageAnnouncement;
import com.blockout.backend.generated.mobile.api.AnnouncementChangesApi;
import com.blockout.backend.generated.mobile.model.AnnouncementStageEnum;
import com.blockout.backend.generated.mobile.model.ChangeAnnouncementRequest;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequiredArgsConstructor
public class AnnouncementChangesController implements AnnouncementChangesApi {
  private final CurrentAccount account;
  private final AnnouncementSubmissions submissions;
  private final ManageAnnouncement announcements;

  @Override
  public ResponseEntity<EditableAnnouncementResponse> changeAnnouncement(
      UUID id, ChangeAnnouncementRequest metadata, Boolean bypass, List<MultipartFile> images) {
    UUID actor = account.id();
    var input =
        submissions.prepare(
            actor, metadata.getMessage(), metadata.getStartDate(), metadata.getEndDate(), images);
    return AnnouncementResponses.ok(
        announcements.change(
            actor, id, metadata.getExpectedStage(), input, metadata.getExpectedActiveId()));
  }

  @Override
  public ResponseEntity<Void> removeAnnouncement(
      UUID id, AnnouncementStageEnum stage, Boolean bypass) {
    announcements.remove(account.id(), id, stage);
    return AnnouncementResponses.noContent();
  }
}
