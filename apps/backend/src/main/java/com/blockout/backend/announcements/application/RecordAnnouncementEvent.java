package com.blockout.backend.announcements.application;

import com.blockout.backend.announcements.infrastructure.AnnouncementRepository;
import com.blockout.backend.generated.mobile.model.AnnouncementEventKindEnum;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** An open card keeps its original target even if the link changes or publication ends. */
@Service
@RequiredArgsConstructor
public class RecordAnnouncementEvent {
  private final AnnouncementRepository announcements;
  private final Clock clock;

  @Transactional
  public void record(UUID id, AnnouncementEventKindEnum kind) {
    Instant now = AnnouncementRepository.observationTime(clock);
    switch (kind) {
      case AUTOMATIC_DISPLAY -> announcements.countAutomaticDisplay(id, now);
      case VOLUNTARY_OPENING -> announcements.countVoluntaryOpening(id, now);
      case LINK_CLICK -> announcements.countLinkClick(id, now);
    }
  }
}
