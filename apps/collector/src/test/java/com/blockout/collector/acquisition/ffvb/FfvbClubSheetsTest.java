package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation.Club;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Supplier;
import org.apache.hc.core5.http.message.BasicNameValuePair;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openapitools.jackson.nullable.JsonNullable;

@DisplayName("FFVB club sheets")
class FfvbClubSheetsTest {
  private static final URI LOOKUP =
      URI.create("https://www.ffvbbeach.org/ffvbapp/adressier/recherche.php");
  private static final URI ACTION = LOOKUP.resolve("lookup.php");
  private final ProviderHttpClient http = mock(ProviderHttpClient.class);
  private final FfvbClubSheets clubs = new FfvbClubSheets(http);

  @ParameterizedTest
  @ValueSource(
      strings = {
        "<form action='lookup.php' method=get><input name=id_club></form>",
        "<form action='lookup.php' method=post><input name=id_club disabled></form>",
        "<form action='lookup.php' method=post><input name=id_club><input name=id_club></form>",
        "<form action='https://example.invalid/' method=post><input name=id_club></form>"
      })
  @DisplayName("An ambiguous lookup cannot trigger a directory search or an external request")
  void refusesUnqualifiedForm(String form) {
    // Given
    when(http.page(LOOKUP))
        .thenReturn(new ProviderResponse(form.getBytes(FfvbPage.CHARSET), LOOKUP));

    // When / Then
    assertThatThrownBy(() -> clubs.lookup("0001")).isInstanceOf(FfvbAcquisitionException.class);
    verify(http, never()).postPage(any(), any(), any());
  }

  @Test
  @DisplayName(
      "The published action receives the exact club and only club cards supply contact fields")
  void readsClubCards() {
    // Given
    sheet(
        """
        <table><tr><td colspan=2><img src='clubs_pt.png'>0001 Club exemple</td></tr></table>
        <table><tr><td>Comité</td></tr><tr><td>Portable</td><td>Unrelated</td></tr></table>
        <table><tr><td>Coordonnées</td></tr>
          <tr><td><img src='ico_mail_rg.png'></td><td></td></tr></table>
        <table><tr><td>Siège social</td></tr>
          <tr><td><img src='ico_dossier_rg.png'></td><td>First</td></tr>
          <tr><td></td><td>Second</td></tr>
          <tr><td></td><td>00123 Example Town</td></tr></table>
        """);

    // When
    Supplier<Club> lookup = clubs.lookup("0001");

    // Then
    verify(http).page(LOOKUP);
    verify(http, never()).postPage(any(), any(), any());
    Club club = lookup.get();
    assertThat(club.sourceName()).isEqualTo("Club exemple");
    assertThat(club.address().get()).isEqualTo("First Second");
    assertThat(club.postalCode().get()).isEqualTo("00123");
    assertThat(club.city().get()).isEqualTo("Example Town");
    assertThat(club.email()).isEqualTo(JsonNullable.of(null));
    assertThat(club.phone().isPresent()).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"0001", "1"})
  @DisplayName("A labeled sheet preserves an explicit empty field only for the exact identity")
  void checksIdentity(String reference) {
    // Given
    sheet(
        "<table><tr><td>Code club :</td><td>"
            + reference
            + "</td></tr><tr><td>Nom du club:</td><td>Club exemple</td></tr><tr><td>Ville</td><td></td></tr></table>"
            + "<table><tr><td>Comité</td></tr><tr><td>Email</td><td>Unrelated</td></tr></table>");

    // When
    Supplier<Club> post = clubs.lookup("0001");

    // Then
    if ("0001".equals(reference)) {
      Club club = post.get();
      assertThat(club.city()).isEqualTo(JsonNullable.of(null));
      assertThat(club.address().isPresent()).isFalse();
      assertThat(club.email().isPresent()).isFalse();
    } else {
      assertThatThrownBy(post::get).isInstanceOf(FfvbAcquisitionException.class);
    }
  }

  private void sheet(String html) {
    String form =
        "<form action='lookup.php' method=post><input name=id_club><input name=view value=current></form>";
    when(http.page(LOOKUP))
        .thenReturn(new ProviderResponse(form.getBytes(FfvbPage.CHARSET), LOOKUP));
    when(http.postPage(
            ACTION,
            List.of(
                new BasicNameValuePair("id_club", "0001"),
                new BasicNameValuePair("view", "current")),
            StandardCharsets.UTF_8))
        .thenReturn(new ProviderResponse(html.getBytes(FfvbPage.CHARSET), ACTION));
  }
}
