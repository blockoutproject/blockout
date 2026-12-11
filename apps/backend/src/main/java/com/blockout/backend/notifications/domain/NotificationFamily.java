package com.blockout.backend.notifications.domain;

/** F07-owned immutable editorial families, independent of generated transport representations. */
public enum NotificationFamily {
  PLAIN_RESULT,
  ENRICHED_RESULT,
  LIVE_LINK,
  POST_RESULT_LINK;

  /** Returns whether the push includes an official score. */
  public boolean announcesResult() {
    return this == PLAIN_RESULT || this == ENRICHED_RESULT;
  }
}
