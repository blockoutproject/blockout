package com.blockout.backend.announcements.domain;

import com.blockout.backend.shared.validation.TextTrimming;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;

/**
 * Common editorial fields of a saved draft or a publication. Images own their individual wording.
 */
@Embeddable
public record Message(
    @Enumerated(EnumType.STRING) WordingMode wordingMode,
    String title,
    String text,
    String sponsorName,
    String url,
    String actionLabel) {

  public Message {
    // The client chooses the default button label from the current link, including after edits.
    if (blank(actionLabel)) {
      actionLabel = null;
    }
  }

  public enum WordingMode {
    SHARED,
    PER_IMAGE
  }

  /** Only confirmation requires complete titles and validates the optional link. */
  public Message confirmed(List<String> imageTitles) {
    boolean incomplete =
        switch (wordingMode) {
          case SHARED -> blank(title);
          case PER_IMAGE -> imageTitles.isEmpty() || imageTitles.stream().anyMatch(Message::blank);
        };
    if (incomplete) {
      throw new InvalidAnnouncement();
    }

    String link = blank(url) ? null : url;
    if (link != null) {
      validateLink(link);
    }
    return new Message(
        wordingMode, title, text, blank(sponsorName) ? null : sponsorName, link, actionLabel);
  }

  public String label(String firstImageTitle) {
    return TextTrimming.trim(wordingMode == WordingMode.SHARED ? title : firstImageTitle);
  }

  private static boolean blank(String value) {
    return value == null || TextTrimming.trim(value).isEmpty();
  }

  private static void validateLink(String url) {
    try {
      URI uri = new URI(url);
      if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
          || uri.getHost() == null
          || uri.getRawUserInfo() != null
          || uri.getPort() > 65535) {
        throw new InvalidAnnouncement();
      }
    } catch (URISyntaxException invalid) {
      throw new InvalidAnnouncement();
    }
  }
}
