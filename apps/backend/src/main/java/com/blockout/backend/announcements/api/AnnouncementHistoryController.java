package com.blockout.backend.announcements.api;

import com.blockout.backend.accounts.api.CurrentAccount;
import com.blockout.backend.announcements.application.ReadAnnouncementHistory;
import com.blockout.backend.generated.mobile.api.AnnouncementHistoryApi;
import com.blockout.backend.generated.mobile.model.AnnouncementHistoryResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
public class AnnouncementHistoryController implements AnnouncementHistoryApi {
  private final CurrentAccount account;
  private final ReadAnnouncementHistory history;

  @Override
  public ResponseEntity<AnnouncementHistoryResponse> listAnnouncementHistory(
      Boolean bypass, String cursor) {
    return AnnouncementResponses.ok(history.page(account.id(), position(cursor)));
  }

  private static UUID position(String cursor) {
    if (cursor == null) {
      return null;
    }
    try {
      return UUID.fromString(cursor);
    } catch (IllegalArgumentException invalid) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
  }
}
