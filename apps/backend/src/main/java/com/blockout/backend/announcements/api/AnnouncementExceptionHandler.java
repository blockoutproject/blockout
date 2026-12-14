package com.blockout.backend.announcements.api;

import com.blockout.backend.announcements.application.AnnouncementImages;
import com.blockout.backend.announcements.application.ManageAnnouncement;
import com.blockout.backend.announcements.application.ReadPublishing;
import com.blockout.backend.announcements.domain.InvalidAnnouncement;
import com.blockout.backend.announcements.domain.PublicationPeriod;
import com.blockout.backend.shared.http.HttpProblems;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(
    assignableTypes = {PublishingController.class, AnnouncementChangesController.class})
@Order(0)
public class AnnouncementExceptionHandler {
  @ExceptionHandler(InvalidAnnouncement.class)
  ResponseEntity<Object> invalid() {
    return HttpProblems.response(
        HttpStatus.UNPROCESSABLE_CONTENT, "urn:blockout:problem:unprocessable-content");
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

  @ExceptionHandler({
    PublicationPeriod.ReplacementConflict.class,
    ManageAnnouncement.StageConflict.class
  })
  ResponseEntity<Object> stale() {
    return HttpProblems.response(HttpStatus.CONFLICT, "urn:blockout:problem:conflict");
  }
}
