package com.blockout.backend.notifications.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.backend.notifications.domain.NotificationMessage.Facts;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** French wording for system pushes and the in-app card. */
@DisplayName("Sporting notification wording")
class NotificationMessageTest {
  private static final Facts FINAL_WITH_LINK = new Facts("Nantes", "Tours", true, 3, 1, null, true);
  private static final Facts BEFORE_RESULT =
      new Facts("Nantes", "Tours", false, null, null, null, true);

  @ParameterizedTest
  @CsvSource({
    "PLAIN_RESULT, Résultat du match, Résultat publié, Résultat confirmé, Nantes - Tours. Le score final est de 3-1.",
    "ENRICHED_RESULT, Résultat et lien du match, Résultat avec lien, Résultat publié avec un lien, Nantes - Tours. Le score final est de 3-1. Lien partagé sur la fiche du match.",
    "LIVE_LINK, Lien pour suivre le match, Lien partagé pour le match, Un lien pour suivre le match, Nantes - Tours. Lien partagé sur la fiche du match.",
    "POST_RESULT_LINK, Lien partagé après le résultat, Lien ajouté après le résultat, Un lien après le résultat, Nantes - Tours. Lien partagé sur la fiche du match."
  })
  @DisplayName("Uses three event-first titles with one factual body per family")
  void providesFrenchVariants(
      NotificationFamily family, String first, String second, String third, String body) {
    Facts facts = family == NotificationFamily.LIVE_LINK ? BEFORE_RESULT : FINAL_WITH_LINK;

    assertThat(
            Arrays.stream(NotificationVariant.values())
                .map(variant -> NotificationMessage.render(family, variant, facts)))
        .containsExactly(
            new NotificationMessage(first, body),
            new NotificationMessage(second, body),
            new NotificationMessage(third, body));
  }

  @Test
  @DisplayName("Keeps only information additional to the teams and numeric score on the card")
  void addsContextToTheCard() {
    assertThat(NotificationMessage.inboxText(NotificationFamily.PLAIN_RESULT, FINAL_WITH_LINK))
        .isEmpty();
    assertThat(NotificationMessage.inboxText(NotificationFamily.ENRICHED_RESULT, FINAL_WITH_LINK))
        .isEqualTo("Lien partagé sur la fiche du match.");
    assertThat(NotificationMessage.inboxText(NotificationFamily.LIVE_LINK, BEFORE_RESULT))
        .isEqualTo("Lien partagé pour suivre le match.");
    assertThat(NotificationMessage.inboxText(NotificationFamily.LIVE_LINK, FINAL_WITH_LINK))
        .isEqualTo("Lien partagé pour ce match.");
    assertThat(NotificationMessage.inboxText(NotificationFamily.POST_RESULT_LINK, FINAL_WITH_LINK))
        .isEqualTo("Lien ajouté après le résultat.");
  }

  @ParameterizedTest
  @EnumSource(NotificationVariant.class)
  @DisplayName("Uses a known team and the official special result without adding a numeric score")
  void preservesSpecialResult(NotificationVariant variant) {
    Facts special = new Facts(" Nantes ", null, true, null, null, "F/P", true);

    NotificationMessage message =
        NotificationMessage.render(NotificationFamily.ENRICHED_RESULT, variant, special);

    assertThat(message.body())
        .isEqualTo(
            "Match de Nantes. Résultat particulier : F/P. Lien partagé sur la fiche du match.");
    assertThat(NotificationMessage.inboxText(NotificationFamily.ENRICHED_RESULT, special))
        .contains("F/P", "Lien partagé sur la fiche du match.")
        .doesNotContain("Nantes");
  }

  @ParameterizedTest
  @EnumSource(NotificationVariant.class)
  @DisplayName("Acknowledges missing names and an unavailable score")
  void preservesUnknownScore(NotificationVariant variant) {
    Facts unknown = new Facts(null, " ", true, 3, null, null, false);

    NotificationMessage message =
        NotificationMessage.render(NotificationFamily.PLAIN_RESULT, variant, unknown);

    assertThat(message.body()).isEqualTo("Ce match. Score indisponible.");
    assertThat(NotificationMessage.inboxText(NotificationFamily.PLAIN_RESULT, unknown))
        .isEqualTo("Score indisponible.");
  }

  @ParameterizedTest
  @EnumSource(NotificationVariant.class)
  @DisplayName("Reflects a withdrawn result and link without retaining stale claims")
  void reflectsWithdrawals(NotificationVariant variant) {
    Facts withdrawn = new Facts("Nantes", "Tours", false, 3, 1, null, false);

    NotificationMessage result =
        NotificationMessage.render(NotificationFamily.ENRICHED_RESULT, variant, withdrawn);
    NotificationMessage postMatchLink =
        NotificationMessage.render(NotificationFamily.POST_RESULT_LINK, variant, withdrawn);

    assertThat(result.title()).isEqualTo("Résultat non confirmé");
    assertThat(result.body())
        .isEqualTo("Nantes - Tours. Résultat non confirmé. Le lien n’est plus disponible.");
    assertThat(postMatchLink.title()).isEqualTo("Lien indisponible");
    assertThat(postMatchLink.body()).isEqualTo("Nantes - Tours. Le lien n’est plus disponible.");
    assertThat(NotificationMessage.inboxText(NotificationFamily.ENRICHED_RESULT, withdrawn))
        .isEqualTo("Résultat non confirmé. Le lien n’est plus disponible.");
    assertThat(NotificationMessage.inboxText(NotificationFamily.LIVE_LINK, withdrawn))
        .isEqualTo("Le lien n’est plus disponible.");
  }

  @ParameterizedTest
  @EnumSource(NotificationVariant.class)
  @DisplayName("A numeric score correction preserves the selected title")
  void replacesCorrectedScore(NotificationVariant variant) {
    Facts corrected = new Facts("Nantes", "Tours", true, 2, 3, null, true);

    NotificationMessage before =
        NotificationMessage.render(NotificationFamily.ENRICHED_RESULT, variant, FINAL_WITH_LINK);
    NotificationMessage after =
        NotificationMessage.render(NotificationFamily.ENRICHED_RESULT, variant, corrected);

    assertThat(after.title()).isEqualTo(before.title());
    assertThat(after.body()).contains("2-3").doesNotContain("3-1");
  }

  @Test
  @DisplayName("Preserves both full team names in the push")
  void preservesLongTeamNames() {
    String home = "Volley des Deux Rives et de la Vallée Atlantique";
    String away = "Union Sportive des Hauts Plateaux et de la Côte";
    Facts facts = new Facts(home, away, true, 3, 1, null, false);

    NotificationMessage message =
        NotificationMessage.render(
            NotificationFamily.PLAIN_RESULT, NotificationVariant.FIRST, facts);

    assertThat(message)
        .isEqualTo(
            new NotificationMessage(
                "Résultat du match", home + " - " + away + ". Le score final est de 3-1."));
  }
}
