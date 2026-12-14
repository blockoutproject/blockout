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
  @DisplayName("A text-only message defaults the action without contacting the destination")
  void defaultsLinkLabel(String label) {
    String url = "https://unreachable.example.invalid/camp?week=1#dates";
    Message draft = new Message(SHARED, null, "Camp de volley", null, url, label);

    Message published = draft.confirmed(List.of());

    assertThat(published.url()).isEqualTo(url);
    assertThat(published.actionLabel()).isEqualTo("En savoir plus");
    assertThat(published.label(null, null)).isEqualTo("Camp de volley");
  }

  @Test
  @DisplayName("Shared wording needs no captions and omits blank sponsorship and a linkless action")
  void sharesWording() {
    Message draft = new Message(SHARED, "Horaires", "Ouverture à 9 h", " ", null, "Détails");

    Message published = draft.confirmed(Arrays.asList(null, null));

    assertThat(published.sponsorName()).isNull();
    assertThat(published.actionLabel()).isNull();
    assertThat(published.label("Photo", "Légende")).isEqualTo("Horaires");
  }

  @Test
  @DisplayName("Per-image wording uses the first caption for the summary and one common action")
  void usesImageWording() {
    Message draft = new Message(PER_IMAGE, null, null, "Club", "http://example.invalid", "Voir");

    Message published = draft.confirmed(List.of("Premier match", "Deuxième match"));

    assertThat(published).isEqualTo(draft);
    assertThat(published.label("  Match  ", "Premier match")).isEqualTo("Match");
    assertThat(published.label(" ", "La nouvelle saison de volley commence le samedi 12 juin"))
        .isEqualTo("La nouvelle saison de volley commence le samedi");
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "\n\u00a0"})
  @DisplayName("Incomplete wording is allowed only in drafts")
  void requiresApplicableWording(String missing) {
    Message shared = new Message(SHARED, "Titre", missing, null, null, null);
    Message separate = new Message(PER_IMAGE, null, "Texte", null, null, null);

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
    Message draft = new Message(SHARED, null, "Camp", null, url, null);

    assertThat(draft.url()).isEqualTo(url);
    assertThatThrownBy(() -> draft.confirmed(List.of())).isInstanceOf(InvalidAnnouncement.class);
  }
}
