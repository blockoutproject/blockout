package com.blockout.backend.announcements.application;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Safe publication refusal for the shared HTTP problem profiles. */
@Getter
@RequiredArgsConstructor
public final class AnnouncementRefused extends RuntimeException {
  private final Reason reason;

  /** Classifies failures without retaining operator content or filenames. */
  public enum Reason {
    INVALID_INPUT,
    CONTENT_TOO_LARGE,
    UNSUPPORTED_IMAGE,
    INVALID_IMAGE,
    STALE_PUBLICATION
  }
}
