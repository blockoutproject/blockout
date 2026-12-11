package com.blockout.backend.notifications.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

@DisplayName("French sporting notification text")
class NotificationMessageTest {
  @ParameterizedTest
  @CsvSource({
    "PLAIN_RESULT, 3-1, Résultat du match, Nantes - Tours. Score final : 3-1.",
    "ENRICHED_RESULT, 3-1, Résultat et rediffusion, Nantes - Tours. Score final : 3-1. Rediffusion"
        + " disponible.",
    "LIVE_LINK, , Suivez le match en direct, Nantes - Tours.",
    "POST_RESULT_LINK, , Rediffusion disponible, Nantes - Tours. Revivez le match.",
    "PLAIN_RESULT, F/P, Résultat du match, Nantes - Tours. Score final : F/P.",
    "ENRICHED_RESULT, F/P, Résultat et rediffusion, Nantes - Tours. Score final : F/P. Rediffusion"
        + " disponible."
  })
  @DisplayName("Uses the fixed title and body for the allocated family")
  void rendersFixedPush(
      NotificationFamily family, String score, String expectedTitle, String expectedBody) {
    NotificationMessage rendered = NotificationMessage.render(family, "Nantes - Tours", score);

    assertThat(rendered.title()).isEqualTo(expectedTitle);
    assertThat(rendered.body()).isEqualTo(expectedBody);
  }

  @Test
  @DisplayName("Keeps full team names in the push body")
  void usesCompleteNames() {
    String match =
        "Volley des Deux Rives et de la Vallée - Association sportive métropolitaine de Tours";

    assertThat(NotificationMessage.render(NotificationFamily.PLAIN_RESULT, match, "3-1").body())
        .isEqualTo(match + ". Score final : 3-1.");
  }

  @ParameterizedTest
  @CsvSource({
    "PLAIN_RESULT, true, true, ''",
    "ENRICHED_RESULT, true, true, Rediffusion disponible.",
    "LIVE_LINK, false, true, Live disponible.",
    "LIVE_LINK, true, true, ''",
    "POST_RESULT_LINK, true, true, Rediffusion disponible.",
    "PLAIN_RESULT, false, false, ''",
    "ENRICHED_RESULT, false, true, Rediffusion disponible.",
    "ENRICHED_RESULT, true, false, ''",
    "LIVE_LINK, false, false, ''",
    "POST_RESULT_LINK, true, false, ''"
  })
  @DisplayName("Shows only video mentions supported by current inbox facts")
  void rendersCurrentVideoText(
      NotificationFamily family, boolean finalResult, boolean publicLink, String expected) {
    assertThat(NotificationMessage.inboxText(family, finalResult, publicLink, null))
        .isEqualTo(expected);
  }

  @Test
  @DisplayName("Shows the authoritative special label and puts any video mention on its own line")
  void rendersSpecialResult() {
    assertThat(NotificationMessage.inboxText(NotificationFamily.PLAIN_RESULT, true, true, "F/P"))
        .isEqualTo("F/P");
    assertThat(NotificationMessage.inboxText(NotificationFamily.ENRICHED_RESULT, true, true, "F/P"))
        .isEqualTo("F/P\nRediffusion disponible.");
    assertThat(
            NotificationMessage.inboxText(NotificationFamily.ENRICHED_RESULT, true, false, "F/P"))
        .isEqualTo("F/P");
    assertThat(NotificationMessage.inboxText(NotificationFamily.LIVE_LINK, true, true, "F/P"))
        .isEqualTo("F/P");
    assertThat(NotificationMessage.inboxText(NotificationFamily.PLAIN_RESULT, false, false, "F/P"))
        .isEmpty();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @DisplayName("Keeps the result line empty when the official special label is absent")
  void omitsAbsentSpecialResult(String label) {
    assertThat(NotificationMessage.inboxText(NotificationFamily.PLAIN_RESULT, true, false, label))
        .isEmpty();
  }
}
