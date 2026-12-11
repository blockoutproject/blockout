package com.blockout.backend.notifications.domain;

/**
 * Derived French text, never stored alongside a personal entry or used to infer an announcement.
 *
 * @param title family-specific French heading
 * @param body current reliable sporting facts with honest absence wording
 */
public record NotificationMessage(String title, String body) {
  private static final String RESULT_TITLE = "Résultat du match";
  private static final String LINK_UNAVAILABLE_TITLE = "Lien indisponible";
  private static final String LINK_SHARED = "Lien partagé sur la fiche du match.";
  private static final String LINK_UNAVAILABLE = "Le lien n’est plus disponible.";
  private static final String RESULT_UNCONFIRMED = "Résultat non confirmé";

  /**
   * Renders a push from the persisted family and choice and the current authorized facts.
   *
   * @param family immutable announcement family
   * @param variant immutable editorial choice
   * @param facts current facts, including withdrawals and unavailable links
   * @return safe title and body, with no current-stream, free-access or winner claim
   */
  public static NotificationMessage render(
      NotificationFamily family, NotificationVariant variant, Facts facts) {
    String details =
        switch (family) {
          case PLAIN_RESULT -> pushResultSentence(facts);
          case ENRICHED_RESULT -> pushResultSentence(facts) + " " + link(facts);
          case LIVE_LINK, POST_RESULT_LINK -> link(facts);
        };
    return new NotificationMessage(
        pushTitle(family, variant, facts), match(facts) + ". " + details);
  }

  /**
   * Supplies the event text for a card that already shows the teams and any final score.
   *
   * @param family immutable announcement family
   * @param facts current facts, including withdrawals and unavailable links
   * @return the relevant status and link wording, or an empty string when the score suffices
   */
  public static String inboxText(NotificationFamily family, Facts facts) {
    return switch (family) {
      case PLAIN_RESULT -> resultSentence(facts);
      case ENRICHED_RESULT -> {
        String result = resultSentence(facts);
        yield result.isEmpty() ? link(facts) : result + " " + link(facts);
      }
      case LIVE_LINK -> {
        if (!facts.publicLink()) {
          yield LINK_UNAVAILABLE;
        }
        yield facts.finalResult()
            ? "Lien partagé pour ce match."
            : "Lien partagé pour suivre le match.";
      }
      case POST_RESULT_LINK ->
          facts.publicLink() ? "Lien ajouté après le résultat." : LINK_UNAVAILABLE;
    };
  }

  private static String pushTitle(
      NotificationFamily family, NotificationVariant variant, Facts facts) {
    return switch (family) {
      case PLAIN_RESULT ->
          facts.finalResult()
              ? selectTitle(variant, RESULT_TITLE, "Résultat publié", "Résultat confirmé")
              : RESULT_UNCONFIRMED;
      case ENRICHED_RESULT -> {
        if (!facts.finalResult()) {
          yield RESULT_UNCONFIRMED;
        }
        yield facts.publicLink()
            ? selectTitle(
                variant,
                "Résultat et lien du match",
                "Résultat avec lien",
                "Résultat publié avec un lien")
            : RESULT_TITLE;
      }
      case LIVE_LINK ->
          facts.publicLink()
              ? selectTitle(
                  variant,
                  "Lien pour suivre le match",
                  "Lien partagé pour le match",
                  "Un lien pour suivre le match")
              : LINK_UNAVAILABLE_TITLE;
      case POST_RESULT_LINK ->
          facts.publicLink()
              ? selectTitle(
                  variant,
                  "Lien partagé après le résultat",
                  "Lien ajouté après le résultat",
                  "Un lien après le résultat")
              : LINK_UNAVAILABLE_TITLE;
    };
  }

  private static String selectTitle(
      NotificationVariant variant, String first, String second, String third) {
    return switch (variant) {
      case FIRST -> first;
      case SECOND -> second;
      case THIRD -> third;
    };
  }

  /**
   * Names only currently available participants, without inventing the missing opponent.
   *
   * @param facts current reliable names
   * @return a usable match reference even when neither name is known
   */
  private static String match(Facts facts) {
    String home = facts.homeName() == null ? "" : facts.homeName().strip();
    String away = facts.awayName() == null ? "" : facts.awayName().strip();
    if (!home.isEmpty() && !away.isEmpty()) {
      return home + " - " + away;
    }
    if (!home.isEmpty() || !away.isEmpty()) {
      return "Match de " + (home.isEmpty() ? away : home);
    }
    return "Ce match";
  }

  private static String pushResultSentence(Facts facts) {
    String status = resultSentence(facts);
    return status.isEmpty()
        ? "Le score final est de " + facts.homeSets() + "-" + facts.awaySets() + "."
        : status;
  }

  private static String resultSentence(Facts facts) {
    String status = resultStatus(facts);
    return status.isEmpty() ? status : status + ".";
  }

  private static String resultStatus(Facts facts) {
    if (!facts.finalResult()) {
      return RESULT_UNCONFIRMED;
    }
    if (facts.specialResult() != null && !facts.specialResult().isBlank()) {
      return "Résultat particulier : " + facts.specialResult().strip();
    }
    return facts.homeSets() == null || facts.awaySets() == null ? "Score indisponible" : "";
  }

  private static String link(Facts facts) {
    return facts.publicLink() ? LINK_SHARED : LINK_UNAVAILABLE;
  }

  /**
   * Transient editorial inputs from current reliable projections, never persistence or authority.
   *
   * @param homeName current home name, or absent
   * @param awayName current away name, or absent
   * @param finalResult whether the current owner still recognizes a final result
   * @param homeSets current reliable home total, or absent
   * @param awaySets current reliable away total, or absent
   * @param specialResult recognized special notation, or absent
   * @param publicLink whether F08 currently permits a public link
   */
  public record Facts(
      String homeName,
      String awayName,
      boolean finalResult,
      Integer homeSets,
      Integer awaySets,
      String specialResult,
      boolean publicLink) {}
}
