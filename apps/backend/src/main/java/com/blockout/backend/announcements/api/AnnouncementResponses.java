package com.blockout.backend.announcements.api;

import com.blockout.backend.announcements.application.AnnouncementImages;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

/** The reader and editor always check availability again, including for image bytes. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class AnnouncementResponses {
  static <T> ResponseEntity<T> ok(T body) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
  }

  static ResponseEntity<Void> noContent() {
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  static ResponseEntity<Resource> image(Optional<AnnouncementImages.Image> result) {
    var image = result.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .contentType(MediaType.parseMediaType(image.mediaType()))
        .contentLength(image.bytes().length)
        .body(new ByteArrayResource(image.bytes()));
  }
}
