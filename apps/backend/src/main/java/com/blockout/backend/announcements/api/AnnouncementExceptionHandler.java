package com.blockout.backend.announcements.api;

import com.blockout.backend.announcements.application.AnnouncementRefused;
import com.blockout.backend.shared.http.HttpProblems;
import java.io.UncheckedIOException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Uses shared Problem Details without exposing publication or storage values. */
@RestControllerAdvice(
    assignableTypes = {AnnouncementsController.class, AnnouncementSettingsController.class})
@Order(0)
@Slf4j
public class AnnouncementExceptionHandler {
  @ExceptionHandler(AnnouncementRefused.class)
  ResponseEntity<Object> refused(AnnouncementRefused refusal) {
    return switch (refusal.getReason()) {
      case INVALID_INPUT ->
          HttpProblems.response(HttpStatus.BAD_REQUEST, "urn:blockout:problem:invalid-request");
      case CONTENT_TOO_LARGE ->
          HttpProblems.response(
              HttpStatus.CONTENT_TOO_LARGE, "urn:blockout:problem:payload-too-large");
      case UNSUPPORTED_IMAGE ->
          HttpProblems.response(
              HttpStatus.UNSUPPORTED_MEDIA_TYPE, "urn:blockout:problem:unsupported-media-type");
      case INVALID_IMAGE ->
          HttpProblems.response(
              HttpStatus.UNPROCESSABLE_CONTENT, "urn:blockout:problem:unprocessable-content");
      case STALE_PUBLICATION -> stale();
    };
  }

  @ExceptionHandler(OptimisticLockingFailureException.class)
  ResponseEntity<Object> stale() {
    return HttpProblems.response(HttpStatus.CONFLICT, "urn:blockout:problem:stale-revision");
  }

  @ExceptionHandler({
    DataAccessException.class,
    TransactionException.class,
    UncheckedIOException.class
  })
  ResponseEntity<Object> unavailable() {
    log.atError()
        .addKeyValue("operation", "announcements")
        .log("Announcement operation unavailable");
    return HttpProblems.response(
        HttpStatus.SERVICE_UNAVAILABLE, "urn:blockout:problem:unavailable");
  }
}
