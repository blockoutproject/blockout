package com.blockout.backend.announcements.application;

import com.blockout.backend.announcements.domain.Announcement.Publication;
import com.blockout.backend.shared.image.ImageObjects;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Reads the current ordinary snapshot and retrieves only eligible image references. */
@Service
@RequiredArgsConstructor
public class PublishedAnnouncements {
  private final AnnouncementStore store;
  private final ImageObjects images;
  private final Clock clock;

  /** Reads the active card and banner at one server-clock instant. */
  public List<Publication> read() {
    return store.readActive(clock.instant());
  }

  /** Reads an image only when the current active card owns its exact position. */
  public Optional<Image> readImage(UUID publicationId, int position) {
    return store
        .readImage(publicationId, position, clock.instant())
        .map(page -> new Image(page.mediaType(), images.read(page.objectKey())));
  }

  /** Accepted binary image and its detected type. */
  public record Image(String mediaType, byte[] bytes) {}
}
