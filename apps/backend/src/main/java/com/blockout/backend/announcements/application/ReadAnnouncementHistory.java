package com.blockout.backend.announcements.application;

import static com.blockout.backend.access.domain.Permission.MANAGE_ANNOUNCEMENTS;
import static com.blockout.backend.shared.mapping.TemporalMapping.toDate;

import com.blockout.backend.access.application.CurrentPermissions;
import com.blockout.backend.announcements.infrastructure.AnnouncementRepository;
import com.blockout.backend.announcements.infrastructure.AnnouncementRepository.HistoryEntry;
import com.blockout.backend.generated.mobile.model.AnnouncementHistoryResponse;
import com.blockout.backend.generated.mobile.model.AnnouncementImageResponse;
import com.blockout.backend.generated.mobile.model.EndedAnnouncementResponse;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ReadAnnouncementHistory {
  private final CurrentPermissions permissions;
  private final AnnouncementRepository announcements;
  private final Clock clock;

  @Transactional(readOnly = true)
  public AnnouncementHistoryResponse page(UUID actor, UUID cursor) {
    permissions.requireForRead(actor, MANAGE_ANNOUNCEMENTS);
    var page = announcements.history(clock.instant(), cursor, PageRequest.ofSize(20));
    var items = page.map(ReadAnnouncementHistory::summary).getContent();
    var response = new AnnouncementHistoryResponse(items);
    if (page.hasNext()) {
      response.nextCursor(items.getLast().getId().toString());
    }
    return response;
  }

  private static EndedAnnouncementResponse summary(HistoryEntry entry) {
    var row = entry.getPublication();
    var cover = entry.getCover();
    var summary =
        new EndedAnnouncementResponse(
            row.getId(),
            PublishingMapper.label(row, cover),
            toDate(row.getStartsAt()),
            toDate(row.getEndsAt()),
            PublishingMapper.totals(row));
    if (cover != null) {
      summary.cover(
          new AnnouncementImageResponse(
              cover.getId(), PublishingMapper.IMAGE_PATH.expand(cover.getId()).toString(),
              cover.getWidth(), cover.getHeight()));
    }
    return summary;
  }
}
