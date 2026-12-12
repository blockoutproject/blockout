package com.blockout.backend.announcements.api;

import com.blockout.backend.accounts.api.CurrentAccount;
import com.blockout.backend.announcements.application.AnnouncementSettings;
import com.blockout.backend.announcements.domain.Announcement.Format;
import com.blockout.backend.generated.mobile.api.AnnouncementAdministrationApi;
import com.blockout.backend.generated.mobile.model.AnnouncementFormatEnum;
import com.blockout.backend.generated.mobile.model.AnnouncementPublicationSummary;
import com.blockout.backend.generated.mobile.model.AnnouncementSettingsResponse;
import com.blockout.backend.generated.mobile.model.PublishAnnouncementRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** Generated operations interface with current authorization delegated to the use cases. */
@RestController
@RequiredArgsConstructor
public class AnnouncementSettingsController implements AnnouncementAdministrationApi {
  private final AnnouncementSettings settings;
  private final CurrentAccount account;
  private final AnnouncementApiMapper mapper;

  /** {@inheritDoc} */
  @Override
  public ResponseEntity<AnnouncementSettingsResponse> getAnnouncementSettings() {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapper.toSettings(settings.read(account.id())));
  }

  /** {@inheritDoc} */
  @Override
  public ResponseEntity<AnnouncementPublicationSummary> publishAnnouncement(
      AnnouncementFormatEnum format,
      PublishAnnouncementRequest metadata,
      List<MultipartFile> images) {
    UUID accountId = account.id();
    var draft = mapper.toDraft(metadata);
    var saved =
        settings.publish(accountId, Format.valueOf(format.name()), draft, originals(images));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(mapper.toSummary(saved));
  }

  /** {@inheritDoc} */
  @Override
  public ResponseEntity<Void> withdrawAnnouncement(
      AnnouncementFormatEnum format, UUID publicationId) {
    settings.withdraw(account.id(), Format.valueOf(format.name()), publicationId);
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  private static List<byte[]> originals(List<MultipartFile> images) {
    if (images == null) {
      return List.of();
    }
    List<byte[]> bytes = new ArrayList<>(images.size());
    try {
      for (MultipartFile image : images) {
        bytes.add(image.getBytes());
      }
    } catch (IOException failure) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, null, failure);
    }
    return bytes;
  }
}
