package com.blockout.backend.announcements.api;

import static com.blockout.backend.access.domain.Permission.MANAGE_ANNOUNCEMENTS;

import com.blockout.backend.access.application.CurrentPermissions;
import com.blockout.backend.accounts.api.CurrentAccount;
import com.blockout.backend.announcements.application.AnnouncementImages;
import com.blockout.backend.announcements.application.ManageDraft;
import com.blockout.backend.announcements.application.ManageDraft.Submission;
import com.blockout.backend.announcements.application.PublishAnnouncement;
import com.blockout.backend.announcements.application.PublishingMapper;
import com.blockout.backend.announcements.application.ReadPublishing;
import com.blockout.backend.announcements.domain.InvalidAnnouncement;
import com.blockout.backend.announcements.domain.PublicationPeriod;
import com.blockout.backend.generated.mobile.api.AnnouncementPublishingApi;
import com.blockout.backend.generated.mobile.model.AnnouncementDraftResponse;
import com.blockout.backend.generated.mobile.model.AnnouncementMessageRequest;
import com.blockout.backend.generated.mobile.model.AnnouncementOverviewResponse;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import com.blockout.backend.generated.mobile.model.PublishAnnouncementRequest;
import com.blockout.backend.generated.mobile.model.SaveAnnouncementDraftRequest;
import com.blockout.backend.generated.mobile.model.SharedDraftResponse;
import com.blockout.backend.shared.http.HttpProblems;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriTemplate;

/** Generated private operations. Ordinary admission and explicit bypass run in the mobile chain. */
@RestController
@RequiredArgsConstructor
public class PublishingController implements AnnouncementPublishingApi {
  private final CurrentAccount account;
  private final CurrentPermissions permissions;
  private final ManageDraft drafts;
  private final PublishAnnouncement publications;
  private final ReadPublishing reads;
  private final PublishingMapper mapper;
  private final HttpServletRequest request;

  @Override
  public ResponseEntity<AnnouncementOverviewResponse> getAnnouncementOverview(Boolean bypass) {
    return ok(reads.overview(account.id()));
  }

  @Override
  public ResponseEntity<SharedDraftResponse> getAnnouncementDraft(Boolean bypass) {
    return ok(drafts.read(account.id()));
  }

  @Override
  public ResponseEntity<AnnouncementDraftResponse> saveAnnouncementDraft(
      SaveAnnouncementDraftRequest metadata, Boolean bypass, List<MultipartFile> images) {
    UUID actor = account.id();
    var input =
        prepare(
            actor, metadata.getMessage(), metadata.getStartDate(), metadata.getEndDate(), images);
    return ok(drafts.save(actor, input));
  }

  @Override
  public ResponseEntity<Void> discardAnnouncementDraft(Boolean bypass) {
    drafts.discard(account.id());
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @Override
  public ResponseEntity<EditableAnnouncementResponse> publishAnnouncement(
      PublishAnnouncementRequest metadata, Boolean bypass, List<MultipartFile> images) {
    UUID actor = account.id();
    var input =
        prepare(
            actor, metadata.getMessage(), metadata.getStartDate(), metadata.getEndDate(), images);
    var created = publications.publish(actor, input, metadata.getExpectedActiveId());
    return ResponseEntity.created(
            new UriTemplate(PATH_GET_EDITABLE_ANNOUNCEMENT).expand(created.getId()))
        .cacheControl(CacheControl.noStore())
        .body(created);
  }

  @Override
  public ResponseEntity<EditableAnnouncementResponse> getEditableAnnouncement(
      UUID id, Boolean bypass) {
    return ok(reads.editable(account.id(), id));
  }

  @Override
  public ResponseEntity<Resource> getOperatorAnnouncementImage(UUID imageId, Boolean bypass) {
    var image = reads.image(account.id(), imageId);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .contentType(MediaType.parseMediaType(image.mediaType()))
        .contentLength(image.bytes().length)
        .body(new ByteArrayResource(image.bytes()));
  }

  private Submission prepare(
      UUID actor,
      AnnouncementMessageRequest message,
      LocalDate start,
      LocalDate end,
      List<MultipartFile> files) {
    permissions.requireForRead(actor, MANAGE_ANNOUNCEMENTS);
    List<byte[]> originals = new ArrayList<>();
    try {
      // Spring binds the first metadata part and otherwise ignores undeclared parts.
      boolean hasMetadata = false;
      for (Part part : request.getParts()) {
        if ("metadata".equals(part.getName()) && !hasMetadata) {
          hasMetadata = true;
        } else if (!"images".equals(part.getName()) || part.getSubmittedFileName() == null) {
          throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
      }
      if (files != null) {
        for (var file : files) {
          originals.add(file.getBytes());
        }
      }
    } catch (IOException | ServletException failure) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
    return new Submission(
        mapper.message(message),
        AnnouncementImages.prepare(message.getImages(), originals),
        start,
        end);
  }

  private static <T> ResponseEntity<T> ok(T body) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
  }

  @ExceptionHandler(InvalidAnnouncement.class)
  ResponseEntity<Object> invalid() {
    return HttpProblems.response(
        HttpStatus.UNPROCESSABLE_CONTENT, "urn:blockout:problem:unprocessable-content");
  }

  @ExceptionHandler(AnnouncementImages.TooLarge.class)
  ResponseEntity<Object> tooLarge() {
    return HttpProblems.response(
        HttpStatus.CONTENT_TOO_LARGE, "urn:blockout:problem:payload-too-large");
  }

  @ExceptionHandler(AnnouncementImages.UnsupportedFormat.class)
  ResponseEntity<Object> unsupported() {
    return HttpProblems.response(
        HttpStatus.UNSUPPORTED_MEDIA_TYPE, "urn:blockout:problem:unsupported-media-type");
  }

  @ExceptionHandler(ReadPublishing.NotFound.class)
  ResponseEntity<Object> notFound() {
    return HttpProblems.response(HttpStatus.NOT_FOUND, "urn:blockout:problem:not-found");
  }

  @ExceptionHandler(PublicationPeriod.ScheduleConflict.class)
  ResponseEntity<Object> conflict() {
    return HttpProblems.response(
        HttpStatus.CONFLICT, "urn:blockout:problem:announcement-schedule-conflict");
  }

  @ExceptionHandler(PublicationPeriod.ReplacementConflict.class)
  ResponseEntity<Object> stale() {
    return HttpProblems.response(HttpStatus.CONFLICT, "urn:blockout:problem:conflict");
  }
}
