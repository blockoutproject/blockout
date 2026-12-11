package com.blockout.backend.announcements.api;

import com.blockout.backend.announcements.application.PublishedAnnouncements;
import com.blockout.backend.generated.mobile.api.AnnouncementsApi;
import com.blockout.backend.generated.mobile.model.AnnouncementsResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Guest-capable metadata and media reads behind ordinary F12 admission. */
@RestController
@RequiredArgsConstructor
public class AnnouncementsController implements AnnouncementsApi {
  private final PublishedAnnouncements announcements;
  private final AnnouncementApiMapper mapper;

  /** {@inheritDoc} */
  @Override
  public ResponseEntity<AnnouncementsResponse> getAnnouncements(Boolean bypass) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapper.toSnapshot(announcements.read()));
  }

  /** {@inheritDoc} */
  @Override
  public ResponseEntity<Resource> getAnnouncementImage(
      UUID publicationId, Integer position, Boolean bypass) {
    var image =
        announcements
            .readImage(publicationId, position)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .contentType(MediaType.parseMediaType(image.mediaType()))
        .body(new ByteArrayResource(image.bytes()));
  }
}
