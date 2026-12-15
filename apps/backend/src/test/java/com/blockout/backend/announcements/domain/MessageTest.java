package com.blockout.backend.announcements.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.backend.announcements.domain.Message.WordingMode;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Announcement wording and common action")
class MessageTest {
  @ParameterizedTest(name = "[{index}] label = {0}")
  @NullSource
  @ValueSource(strings = {"", " \u00a0"})
  @DisplayName("A title alone is enough and a missing button label stays unset with a link")
  void keepsTheDefaultLabelImplicit(String label) {
    // Given
    String url = "https://unreachable.example.invalid/camp?week=1#dates";
    Message draft = new Message(WordingMode.SHARED, "  Camp de volley  ", null, null, url, label);

    // When
    Message published = draft.confirmed(List.of());

    // Then
    assertThat(published.url()).isEqualTo(url);
    assertThat(draft.actionLabel()).isNull();
    assertThat(published.actionLabel()).isNull();
    assertThat(published.label(null)).isEqualTo("Camp de volley");
  }

  @Test
  @DisplayName("Shared wording needs no image titles and preserves the custom dismissal label")
  void sharesWording() {
    // Given
    Message draft =
        new Message(WordingMode.SHARED, "Horaires", "Ouverture à 9 h", " ", null, "Compris");

    // When
    Message published = draft.confirmed(Arrays.asList(null, null));

    // Then
    assertThat(published.sponsorName()).isNull();
    assertThat(published.actionLabel()).isEqualTo("Compris");
    assertThat(published.label("Photo")).isEqualTo("Horaires");
  }

  @Test
  @DisplayName("Individual titles use the first image for the summary and share one button")
  void usesImageWording() {
    // Given
    Message draft =
        new Message(
            WordingMode.PER_IMAGE,
            "Commun",
            null,
            "Club",
            "http://example.invalid",
            "En savoir plus");

    // When
    Message published = draft.confirmed(List.of("  Match  ", "Deuxième match"));

    // Then
    assertThat(published).isEqualTo(draft);
    assertThat(published.actionLabel()).isEqualTo("En savoir plus");
    assertThat(published.label("  Match  ")).isEqualTo("Match");
  }

  @ParameterizedTest(name = "[{index}] shared title = {0}")
  @NullSource
  @ValueSource(strings = {"", "\n\u00a0"})
  @DisplayName("An image title cannot replace a missing shared title")
  void requiresSharedTitle(String missing) {
    // Given
    Message shared = new Message(WordingMode.SHARED, missing, "Texte", null, null, null);

    // When / Then
    assertThatThrownBy(() -> shared.confirmed(List.of("Photo")))
        .isInstanceOf(InvalidAnnouncement.class);
  }

  @ParameterizedTest(name = "[{index}] second title = {0}")
  @NullSource
  @ValueSource(strings = {"", "\n\u00a0"})
  @DisplayName("A shared title cannot replace a missing title on any image")
  void requiresEachImageTitle(String missing) {
    // Given
    Message separate = new Message(WordingMode.PER_IMAGE, "Titre", "Texte", null, null, null);

    // When / Then
    assertThatThrownBy(() -> separate.confirmed(Arrays.asList("Photo", missing)))
        .isInstanceOf(InvalidAnnouncement.class);
  }

  @Test
  @DisplayName("Individual wording requires at least one image")
  void requiresAnImageForIndividualWording() {
    // Given
    Message separate = new Message(WordingMode.PER_IMAGE, "Titre", "Texte", null, null, null);

    // When / Then
    assertThatThrownBy(() -> separate.confirmed(List.of())).isInstanceOf(InvalidAnnouncement.class);
  }

  @ParameterizedTest(name = "{0}")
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
    // Given
    Message draft = new Message(WordingMode.SHARED, "Camp", null, null, url, null);
    assertThat(draft.url()).isEqualTo(url);

    // When / Then
    assertThatThrownBy(() -> draft.confirmed(List.of())).isInstanceOf(InvalidAnnouncement.class);
  }
}
