package com.blockout.backend.announcements.domain;

import com.blockout.backend.shared.validation.TextTrimming;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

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

  private static final Pattern WORD_SEPARATOR = Pattern.compile("(?U)\\s+");

  public enum WordingMode {
    SHARED,
    PER_IMAGE
  }

  /** Only confirmation requires complete wording and an actionable destination. */
  public Message confirmed(List<String> imageTexts) {
    boolean incomplete =
        switch (wordingMode) {
          case SHARED -> blank(text);
          case PER_IMAGE -> imageTexts.isEmpty() || imageTexts.stream().anyMatch(Message::blank);
        };
    if (incomplete) {
      throw new InvalidAnnouncement();
    }

    String link = blank(url) ? null : url;
    String label = null;
    if (link != null) {
      validateLink(link);
      label = blank(actionLabel) ? "En savoir plus" : actionLabel;
    }
    return new Message(
        wordingMode, title, text, blank(sponsorName) ? null : sponsorName, link, label);
  }

  /** Summarizes the first visible wording, ignoring fields from the other mode. */
  public String label(String firstImageTitle, String firstImageText) {
    String heading = TextTrimming.trim(wordingMode == WordingMode.SHARED ? title : firstImageTitle);
    if (heading != null && !heading.isEmpty()) {
      return heading;
    }
    String opening = wordingMode == WordingMode.SHARED ? text : firstImageText;
    return WORD_SEPARATOR
        .splitAsStream(TextTrimming.trim(opening))
        .limit(8)
        .collect(Collectors.joining(" "));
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
