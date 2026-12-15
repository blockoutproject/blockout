package com.blockout.backend.announcements.application;

import static com.blockout.backend.shared.mapping.TemporalMapping.toDate;

import com.blockout.backend.access.application.CurrentPermissions;
import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.announcements.infrastructure.AnnouncementEntity;
import com.blockout.backend.announcements.infrastructure.AnnouncementRepository;
import com.blockout.backend.announcements.infrastructure.AnnouncementRepository.HistoryEntry;
import com.blockout.backend.announcements.infrastructure.OrderedImageEntity;
import com.blockout.backend.generated.mobile.model.AnnouncementHistoryResponse;
import com.blockout.backend.generated.mobile.model.EndedAnnouncementResponse;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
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
    permissions.requireForRead(actor, Permission.MANAGE_ANNOUNCEMENTS);
    Slice<HistoryEntry> page =
        announcements.history(
            AnnouncementRepository.observationTime(clock), cursor, PageRequest.ofSize(20));
    List<EndedAnnouncementResponse> items = page.map(ReadAnnouncementHistory::summary).getContent();
    AnnouncementHistoryResponse response = new AnnouncementHistoryResponse(items);
    if (page.hasNext()) {
      response.nextCursor(items.getLast().getId().toString());
    }
    return response;
  }

  private static EndedAnnouncementResponse summary(HistoryEntry entry) {
    AnnouncementEntity row = entry.getPublication();
    OrderedImageEntity cover = entry.getCover();
    return new EndedAnnouncementResponse(
            row.getId(),
            PublishingMapper.label(row, cover),
            toDate(row.getStartsAt()),
            toDate(row.getEndsAt()),
            PublishingMapper.totals(row))
        .cover(PublishingMapper.cover(cover));
  }
}
