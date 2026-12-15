package com.blockout.backend.announcements.api;

import static com.blockout.backend.access.domain.Permission.MANAGE_ANNOUNCEMENTS;

import com.blockout.backend.access.application.CurrentPermissions;
import com.blockout.backend.announcements.application.AnnouncementImages;
import com.blockout.backend.announcements.application.ManageDraft.Submission;
import com.blockout.backend.announcements.application.PublishingMapper;
import com.blockout.backend.generated.mobile.model.AnnouncementMessageRequest;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** Check the operator before decoding the common multipart body for draft, publish and edit. */
@Component
@RequiredArgsConstructor
class AnnouncementSubmissions {
  private final CurrentPermissions permissions;
  private final PublishingMapper mapper;
  private final HttpServletRequest request;

  Submission prepare(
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
}
