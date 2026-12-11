package com.blockout.backend.notifications.domain;

/**
 * Transient French push text for one sporting announcement.
 *
 * @param title title of the original announcement family
 * @param body match and applicable sporting information
 */
public record NotificationMessage(String title, String body) {
  private static final String REPLAY_AVAILABLE = "Rediffusion disponible.";

  /**
   * Renders the one push template for the original family from the required facts.
   *
   * @param family immutable announcement family
   * @param match both team names in home-away order
   * @param score official numeric score or special notation for result families
   * @return the title and body to hand to the provider
   */
  public static NotificationMessage render(NotificationFamily family, String match, String score) {
    return switch (family) {
      case PLAIN_RESULT ->
          new NotificationMessage("Résultat du match", match + ". Score final : " + score + ".");
      case ENRICHED_RESULT ->
          new NotificationMessage(
              "Résultat et rediffusion",
              match + ". Score final : " + score + ". " + REPLAY_AVAILABLE);
      case LIVE_LINK -> new NotificationMessage("Suivez le match en direct", match + ".");
      case POST_RESULT_LINK ->
          new NotificationMessage("Rediffusion disponible", match + ". Revivez le match.");
    };
  }

  /**
   * Supplies only special score notation and currently applicable video information to the card.
   *
   * @param family immutable announcement family
   * @param finalResult whether the result is currently final
   * @param publicLink whether F08 currently offers a public link
   * @param specialLabel current official special score, if present
   * @return the extra card text, which may be empty
   */
  public static String inboxText(
      NotificationFamily family, boolean finalResult, boolean publicLink, String specialLabel) {
    String score = finalResult && specialLabel != null ? specialLabel.strip() : "";
    String video =
        switch (family) {
          case PLAIN_RESULT -> "";
          case ENRICHED_RESULT, POST_RESULT_LINK -> publicLink ? REPLAY_AVAILABLE : "";
          case LIVE_LINK -> publicLink && !finalResult ? "Live disponible." : "";
        };
    if (score.isEmpty()) {
      return video;
    }
    return video.isEmpty() ? score : score + "\n" + video;
  }
}
