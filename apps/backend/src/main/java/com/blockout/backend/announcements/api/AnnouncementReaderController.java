package com.blockout.backend.announcements.api;

import com.blockout.backend.announcements.application.ReadCurrentAnnouncement;
import com.blockout.backend.announcements.application.RecordAnnouncementEvent;
import com.blockout.backend.generated.mobile.api.AnnouncementsApi;
import com.blockout.backend.generated.mobile.model.AnnouncementEventRequest;
import com.blockout.backend.generated.mobile.model.CurrentAnnouncementResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class AnnouncementReaderController implements AnnouncementsApi {
  private final ReadCurrentAnnouncement reads;
  private final RecordAnnouncementEvent events;

  @Override
  public ResponseEntity<CurrentAnnouncementResponse> getCurrentAnnouncement(Boolean bypass) {
    return AnnouncementResponses.ok(reads.current());
  }

  @Override
  public ResponseEntity<Resource> getAnnouncementImage(UUID id, UUID imageId, Boolean bypass) {
    return AnnouncementResponses.image(reads.image(id, imageId));
  }

  @Override
  public ResponseEntity<Void> recordAnnouncementEvent(
      UUID id, AnnouncementEventRequest event, Boolean bypass) {
    events.record(id, event.getKind());
    return AnnouncementResponses.noContent();
  }
}
