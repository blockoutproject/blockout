package com.blockout.backend.announcements.domain;

import static com.blockout.backend.announcements.domain.Message.WordingMode.PER_IMAGE;
import static com.blockout.backend.announcements.domain.Message.WordingMode.SHARED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Announcement wording and common action")
class MessageTest {
  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", " \u00a0"})
  @DisplayName("A title alone is enough and a missing button label stays unset with a link")
  void keepsTheDefaultLabelImplicit(String label) {
    String url = "https://unreachable.example.invalid/camp?week=1#dates";
    Message draft = new Message(SHARED, "  Camp de volley  ", null, null, url, label);

    Message published = draft.confirmed(List.of());

    assertThat(published.url()).isEqualTo(url);
    assertThat(draft.actionLabel()).isNull();
    assertThat(published.actionLabel()).isNull();
    assertThat(published.label(null)).isEqualTo("Camp de volley");
  }

  @Test
  @DisplayName("Shared wording needs no image titles and preserves the custom dismissal label")
  void sharesWording() {
    Message draft = new Message(SHARED, "Horaires", "Ouverture à 9 h", " ", null, "Compris");

    Message published = draft.confirmed(Arrays.asList(null, null));

    assertThat(published.sponsorName()).isNull();
    assertThat(published.actionLabel()).isEqualTo("Compris");
    assertThat(published.label("Photo")).isEqualTo("Horaires");
  }

  @Test
  @DisplayName("Individual titles use the first image for the summary and share one button")
  void usesImageWording() {
    Message draft =
        new Message(PER_IMAGE, "Commun", null, "Club", "http://example.invalid", "En savoir plus");

    Message published = draft.confirmed(List.of("  Match  ", "Deuxième match"));

    assertThat(published).isEqualTo(draft);
    assertThat(published.actionLabel()).isEqualTo("En savoir plus");
    assertThat(published.label("  Match  ")).isEqualTo("Match");
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "\n\u00a0"})
  @DisplayName("Text or a title from the other mode cannot replace a missing title")
  void requiresApplicableTitles(String missing) {
    Message shared = new Message(SHARED, missing, "Texte", null, null, null);
    Message separate = new Message(PER_IMAGE, "Titre", "Texte", null, null, null);

    assertThatThrownBy(() -> shared.confirmed(List.of("Photo")))
        .isInstanceOf(InvalidAnnouncement.class);
    assertThatThrownBy(() -> separate.confirmed(Arrays.asList("Photo", missing)))
        .isInstanceOf(InvalidAnnouncement.class);
    assertThatThrownBy(() -> separate.confirmed(List.of())).isInstanceOf(InvalidAnnouncement.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "example.invalid",
        "https://",
        "https:/camp",
        "ftp://example.invalid",
        "https://operator@example.invalid/camp",
        "http://example.invalid:99999"
      })
  @DisplayName("Unfinished or unsupported links remain editable but cannot be confirmed")
  void rejectsInvalidLink(String url) {
    Message draft = new Message(SHARED, "Camp", null, null, url, null);

    assertThat(draft.url()).isEqualTo(url);
    assertThatThrownBy(() -> draft.confirmed(List.of())).isInstanceOf(InvalidAnnouncement.class);
  }
}
