package com.blockout.backend.announcements.application;

import com.blockout.backend.announcements.domain.Announcement.Format;
import com.blockout.backend.announcements.domain.Announcement.Page;
import com.blockout.backend.announcements.domain.Announcement.Publication;
import com.blockout.backend.announcements.domain.Announcement.Slot;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Owns the two current slots and the ordered page references for the current card. */
public interface AnnouncementStore {
  /** Reads the active metadata from a consistent view of the current slots. */
  List<Publication> readActive(Instant now);

  /** Reads both slot summaries, including empty and expired slots. */
  List<Slot> readSettings();

  /** Loads the current value for an optimistic write in the caller's transaction. */
  Optional<Publication> current(Format format);

  /** Resolves media only while the matching current publication is active. */
  Optional<Page> readImage(UUID publicationId, int position, Instant now);

  /** Replaces a single slot in the caller's transaction. */
  void replace(Format format, Publication publication);

  /** Clears a single slot in the caller's transaction. */
  void clear(Format format);
}
