package com.blockout.backend.notifications.domain;

/**
 * Derived French text, never stored alongside a personal entry or used to infer an announcement.
 *
 * @param title family-specific French heading
 * @param body current reliable sporting facts with honest absence wording
 */
public record NotificationMessage(String title, String body) {
  private static final String LINK_SHARED = "Lien partagé sur la fiche du match.";
  private static final String LINK_UNAVAILABLE = "Le lien n’est plus disponible.";
  private static final String RESULT_UNCONFIRMED = "Résultat non confirmé";
  private static final String SCORE_UNAVAILABLE = "Score indisponible";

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
    String match = match(facts);
    String body =
        switch (family) {
          case PLAIN_RESULT -> match + " · " + scoreOrStatus(facts);
          case ENRICHED_RESULT -> match + " · " + scoreOrStatus(facts) + ". " + link(facts);
          case LIVE_LINK, POST_RESULT_LINK -> match + ". " + link(facts);
        };
    return new NotificationMessage(pushTitle(family, variant, facts), body);
  }

  /**
   * Supplies the event text for a card that already shows the teams and any final score.
   *
   * @param family immutable announcement family
   * @param facts current facts, including withdrawals and unavailable links
   * @return the relevant status and link wording, or an empty string when the score suffices
   */
  public static String inboxBody(NotificationFamily family, Facts facts) {
    return switch (family) {
      case PLAIN_RESULT -> {
        String status = resultStatus(facts);
        yield status.isEmpty() ? status : status + ".";
      }
      case ENRICHED_RESULT -> {
        String status = resultStatus(facts);
        yield status.isEmpty() ? link(facts) : status + ". " + link(facts);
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
    if (!facts.finalResult()
        && (family == NotificationFamily.PLAIN_RESULT
            || family == NotificationFamily.ENRICHED_RESULT)) {
      return RESULT_UNCONFIRMED;
    }
    if (!facts.publicLink() && family == NotificationFamily.ENRICHED_RESULT) {
      return "Résultat du match";
    }
    if (!facts.publicLink()
        && (family == NotificationFamily.LIVE_LINK
            || family == NotificationFamily.POST_RESULT_LINK)) {
      return "Lien indisponible";
    }
    return switch (family) {
      case PLAIN_RESULT ->
          switch (variant) {
            case FIRST -> "Résultat du match";
            case SECOND -> "Résultat publié";
            case THIRD -> "Résultat confirmé";
          };
      case ENRICHED_RESULT ->
          switch (variant) {
            case FIRST -> "Résultat et lien du match";
            case SECOND -> "Résultat avec lien";
            case THIRD -> "Résultat publié avec un lien";
          };
      case LIVE_LINK ->
          switch (variant) {
            case FIRST -> "Lien pour suivre le match";
            case SECOND -> "Lien partagé pour le match";
            case THIRD -> "Un lien pour suivre le match";
          };
      case POST_RESULT_LINK ->
          switch (variant) {
            case FIRST -> "Lien partagé après le résultat";
            case SECOND -> "Lien ajouté après le résultat";
            case THIRD -> "Un lien après le résultat";
          };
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

  private static String scoreOrStatus(Facts facts) {
    String status = resultStatus(facts);
    return status.isEmpty() ? facts.homeSets() + "-" + facts.awaySets() : status;
  }

  private static String resultStatus(Facts facts) {
    if (!facts.finalResult()) {
      return RESULT_UNCONFIRMED;
    }
    if (facts.specialResult() != null && !facts.specialResult().isBlank()) {
      return "Résultat particulier : " + facts.specialResult().strip();
    }
    return facts.homeSets() == null || facts.awaySets() == null ? SCORE_UNAVAILABLE : "";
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
