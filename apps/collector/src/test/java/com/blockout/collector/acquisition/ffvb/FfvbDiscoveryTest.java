package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.collector.acquisition.application.FfvbAcquisitionException;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.acquisition.ffvb.FfvbDiscovery.NavigationLink;
import java.io.InputStream;
import java.net.URI;
import java.util.List;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Synthetic native menu fixtures prove represented structures, not live or exhaustive coverage. */
@DisplayName("Published FFVB catalog contexts")
class FfvbDiscoveryTest {
  private static final URI ROOT =
      URI.create(
          "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_home.php?codent=LIRA&saison=2026/2027");

  private final FfvbDiscovery discovery = new FfvbDiscovery();

  @Test
  @DisplayName("Keeps published catalogue navigation while skipping submission and local anchors")
  void keepsCatalogueNavigation() {
    // Given
    String html =
        """
        <a href='#'>Compétitions</a>
        <a href='/ffvbapp/resu/'>Accéder aux résultats</a>
        <a href='saisie_resu.php'>Saisir les résultats</a>
        <select name=listeN1>
          <option value='vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=EA'>Elite A</option>
        </select>
        """;

    // When / Then
    assertThat(discovery.publishedNavigation(document(html, ROOT)))
        .extracting(NavigationLink::target)
        .containsExactly(
            ROOT.resolve("/ffvbapp/resu/"),
            ROOT.resolve("vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=EA"));
  }

  @Test
  @DisplayName(
      "A shared youth round discovers actual form-backed groups rather than one aggregate pool")
  void discoversNativeRoundGroups() throws Exception {
    // Given
    byte[] html;
    try (InputStream input = getClass().getResourceAsStream("/acquisition/ffvb/round.html")) {
      html = input.readAllBytes();
    }
    URI round =
        URI.create(
            "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?saison=2026/2027&codent=LIIDF&division=YOUTH&tour=01");

    // When
    FfvbDiscovery.Catalog catalog =
        discovery.parse(FfvbPage.document(html, round), "2026/2027", "LIIDF");

    // Then
    assertThat(catalog.pageComplete()).isTrue();
    assertThat(catalog.pools())
        .extracting(SportingObservation.Pool::groupReference)
        .containsExactly("GROUP-A", "GROUP-B");
    assertThat(catalog.pools())
        .extracting(SportingObservation.Pool::competitionReference)
        .containsOnly("YOUTH");
    assertThat(catalog.pools())
        .extracting(SportingObservation.Pool::tourReference)
        .containsOnly("01");
  }

  @Test
  @DisplayName("Published catalog links use the HTML document base")
  void resolvesCatalogDocumentBase() {
    // Given
    String html =
        """
        <base href="https://www.ffvbbeach.org/ffvbapp/resu/">
        <ul id=menu><li><a>Compétitions</a><ul><li><a>REGIONAL</a><ul>
        <li><a href="vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=AA">Pool A</a></li>
        </ul></li></ul></li></ul>
        """;

    // When
    FfvbDiscovery.Catalog catalog =
        discovery.parse(
            document(html, URI.create("https://www.ffvbbeach.org/navigation/menu.html")),
            "2026/2027",
            "LIRA");

    // Then
    assertThat(catalog.pools())
        .singleElement()
        .satisfies(
            pool ->
                assertThat(pool.calendarUrl())
                    .isEqualTo(
                        URI.create(
                            "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?saison=2026%2F2027&codent=LIRA&poule=AA&calend=COMPLET")));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "<frameset><frame src='vbspo_home.php?codent=LIRA&saison=2026/2027'></frameset>",
        "<iframe src='vbspo_home.php?codent=LIRA&saison=2026/2027'></iframe>",
        "<a href='vbspo_home.php?codent=LIRA&saison=2026/2027'>Menu</a>",
        "<select><option value='vbspo_home.php?codent=LIRA&saison=2026/2027'>Menu</option></select>"
      })
  @DisplayName("Native navigation attributes use the HTML document base")
  void resolvesNavigationDocumentBase(String navigation) {
    // Given
    String html = "<base href='https://www.ffvbbeach.org/ffvbapp/resu/'>" + navigation;

    // When
    List<NavigationLink> links =
        discovery.publishedNavigation(
            document(html, URI.create("https://www.ffvb.org/competitions")));

    // Then
    assertThat(links).extracting(NavigationLink::target).containsExactly(ROOT);
  }

  @Test
  @DisplayName("Malformed external navigation cannot hide a published FFVB entry")
  void ignoresMalformedExternalNavigation() {
    // Given
    String html =
        """
        <a href='https://regional.example/Comités et ligues'>Regional websites</a>
        <a href='vbspo_home.php?codent=LIRA&saison=2026/2027'>Auvergne Rhône Alpes</a>
        """;

    // When
    List<NavigationLink> links = discovery.publishedNavigation(document(html, ROOT));

    // Then
    assertThat(links).extracting(NavigationLink::target).containsExactly(ROOT);
  }

  @Test
  @DisplayName("Malformed FFVB results navigation still prevents complete discovery")
  void rejectsMalformedResultsNavigation() {
    // Given
    String html = "<a href='vbspo_home.php?codent=INVALID SCOPE'>Invalid organizer</a>";

    // When / Then
    assertThatThrownBy(() -> discovery.publishedNavigation(document(html, ROOT)))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("A foreign document base cannot add an allowed navigation target")
  void rejectsForeignDocumentBase() {
    // Given
    String html =
        "<base href='https://foreign.example/ffvbapp/resu/'><a href='vbspo_home.php'>Menu</a>";

    // When
    List<NavigationLink> links = discovery.publishedNavigation(document(html, ROOT));

    // Then
    assertThat(links).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({
    "foreign.example,poule=FOREIGN",
    "foreign.example,division=YOUTH&tour=01",
    "www.ffvbbeach.org:8443,poule=FOREIGN"
  })
  @DisplayName("Foreign pool or round references make the catalog partial")
  void refusesForeignCatalogReferences(String authority, String scope) {
    // Given
    Document page =
        document(
            """
            <base href="https://%s/ffvbapp/resu/">
            <ul id=menu><li><a>Compétitions</a><ul><li><a>REGIONAL</a><ul>
            <li><a href="vbspo_calendrier.php?saison=2026/2027&codent=LIRA&%s">Foreign</a></li>
            <li><a href="https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=AA">Pool A</a></li>
            </ul></li></ul></li></ul>
            """
                .formatted(authority, scope),
            ROOT);

    // When
    FfvbDiscovery.Catalog catalog = discovery.parse(page, "2026/2027", "LIRA");

    // Then
    assertThat(catalog.pageComplete()).isFalse();
    assertThat(catalog.pools())
        .extracting(SportingObservation.Pool::poolReference)
        .containsExactly("AA");
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("Only submitted controls can contradict a shared round's context")
  void readsSubmittedRoundContext(boolean disabled) {
    // Given
    URI round =
        URI.create(
            "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?saison=2026/2027&codent=LIRA&division=YOUTH&tour=01");
    String html =
        """
        <form action=vbspo_calendrier_export.php>
        <input name=cal_saison value=2026/2027>
        <input name=cal_codent value=OTHER %s>
        <input name=cal_codent value=LIRA>
        <input name=cal_codpoule value="">
        <select name=cal_coddiv><option value=YOUTH selected>Youth</option></select>
        <input name=cal_codtour value=01>
        </form>
        <table><tr><td><input name=poule value=GROUP-A></td></tr></table>
        """
            .formatted(disabled ? "disabled" : "");

    // When / Then
    if (!disabled) {
      assertThatThrownBy(() -> discovery.parse(document(html, round), "2026/2027", "LIRA"))
          .isInstanceOf(FfvbAcquisitionException.class);
      return;
    }
    FfvbDiscovery.Catalog catalog = discovery.parse(document(html, round), "2026/2027", "LIRA");

    assertThat(catalog.pageComplete()).isTrue();
    assertThat(catalog.pools())
        .singleElement()
        .satisfies(
            pool -> {
              assertThat(pool.competitionReference()).isEqualTo("YOUTH");
              assertThat(pool.groupReference()).isEqualTo("GROUP-A");
              assertThat(pool.tourReference()).isEqualTo("01");
            });
  }

  @Test
  @DisplayName("National selectors use published headings and exclude CDF options")
  void discoversNationalSelectors() {
    // Given
    String html =
        """
        <form><span>Elite</span><select name=listeN1>
        <option selected>Selection</option>
        <option value="vbspo_calendrier.php?saison=2026/2027&codent=ABCCS&poule=EA">Elite A</option>
        <option value="vbspo_calendrier.php?saison=2026/2027&codent=ABCCS&poule=CO">CDF Federal</option>
        </select></form>
        """;

    // When
    FfvbDiscovery.Catalog catalog =
        discovery.parse(
            document(html, URI.create("https://www.ffvbbeach.org/ffvbapp/resu/pbscript.htm")),
            "2026/2027",
            "ABCCS");

    // Then
    assertThat(catalog.pageComplete()).isTrue();
    assertThat(catalog.pools())
        .extracting(SportingObservation.Pool::poolReference)
        .containsExactly("EA");
    assertThat(catalog.pools().getFirst().packReference()).isEqualTo("Elite");
  }

  @Test
  @DisplayName("A retained season header without a competition catalog cannot prove absence")
  void refusesSeasonHeaderAlone() {
    // Given
    String html =
        "<select name=saison><option selected value='2026/2027'>2026/2027</option></select>";

    // When / Then
    assertThatThrownBy(() -> discovery.parse(document(html, ROOT), "2026/2027", "LIRA"))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("Body links cannot restore cup rounds excluded by the competition menu")
  void excludesCupRoundNavigation() {
    // Given
    String html =
        """
        <ul id=menu><li><a>Compétitions</a><ul>
          <li><a>Coupe de France</a><ul>
            <li><a href='vbspo_calendrier.php?saison=2026/2027&codent=LIRA&division=CUP&tour=01'>Tour 1</a></li>
          </ul></li>
          <li><a>M15 Régional</a><ul>
            <li><a href='vbspo_calendrier.php?saison=2026/2027&codent=LIRA&division=S2A&tour=01'>Tour 1</a></li>
          </ul></li>
        </ul></li></ul>
        <a href='vbspo_calendrier.php?saison=2026/2027&codent=LIRA&division=CUP&tour=01'>Tour 1</a>
        """;

    // When
    List<URI> rounds =
        discovery.read(document(html, ROOT), "2026/2027", "LIRA", new FfvbDiscovery.Catalog());

    // Then
    assertThat(rounds)
        .containsExactly(
            URI.create(
                "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?saison=2026%2F2027&codent=LIRA&division=S2A&tour=01&calend=COMPLET"));
  }

  @ParameterizedTest
  @ValueSource(ints = {250, 500, 750, 1000})
  @DisplayName("The published Série 2 beach tier excludes direct pools and shared rounds")
  void excludesBeachSeriesByTitle(int tier) {
    // Given
    String html =
        """
        <select name=saison><option selected value='2026/2027'>2026/2027</option></select>
        <ul id=menu><li><a>Compétitions</a><ul><li><a>VSGC S2 - %d MASCULIN</a><ul>
          <li><a href='vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=DIRECT'>Poule A</a></li>
          <li><a href='vbspo_calendrier.php?saison=2026/2027&codent=LIRA&division=SERIES&tour=01'>Tour 1</a></li>
        </ul></li></ul></li></ul>
        """
            .formatted(tier);

    // When
    FfvbDiscovery.Catalog catalog = new FfvbDiscovery.Catalog();
    List<URI> rounds = discovery.read(document(html, ROOT), "2026/2027", "LIRA", catalog);

    // Then
    assertThat(catalog.pageComplete()).isTrue();
    assertThat(catalog.pools()).isEmpty();
    assertThat(rounds).isEmpty();
  }

  @Test
  @DisplayName("A qualified native empty menu is distinct from a failed page")
  void acceptsQualifiedEmptyCatalog() {
    // Given
    String html =
        "<select name=saison><option selected value='2026/2027'>2026/2027</option></select><ul id=menu><li><a>Compétitions</a></li></ul>";

    // When
    FfvbDiscovery.Catalog catalog = discovery.parse(document(html, ROOT), "2026/2027", "LIRA");

    // Then
    assertThat(catalog.pageComplete()).isTrue();
    assertThat(catalog.pools()).isEmpty();
  }

  @Test
  @DisplayName(
      "Published youth rounds distinguish a reused group code without treating matchdays as pools")
  void retainsPublishedRoundContext() {
    // Given
    String html =
        """
        <ul id=menu><li><a>Compétitions</a><ul><li><a>M18</a><ul>
        <li><a href="vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=A&tour=1&jo=2">Group A round 1</a></li>
        <li><a href="vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=A&tour=2&jo=3">Group A round 2</a></li>
        </ul></li></ul></li></ul>
        """;

    // When
    FfvbDiscovery.Catalog catalog = discovery.parse(document(html, ROOT), "2026/2027", "LIRA");

    // Then
    assertThat(catalog.pools())
        .extracting(SportingObservation.Pool::tourReference)
        .containsExactly("1", "2");
    assertThat(catalog.pools())
        .extracting(SportingObservation.Pool::groupReference)
        .containsOnly("A");
  }

  @Test
  @DisplayName(
      "Native pack headings and pool URLs survive without code-prefix or matchday grouping")
  void discoversContextualPools() {
    // Given
    String html =
        """
        <ul id="menu"><li><a>Compétitions</a><ul><li><a>PRENATIONAL</a><ul>
        <li><a href="vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=PMA">PMA Pool A</a></li>
        <li><a href="vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=PMB">PMB Pool B</a></li>
        </ul></li></ul></li></ul>
        """;

    // When
    FfvbDiscovery.Catalog catalog = discovery.parse(document(html, ROOT), "2026/2027", "LIRA");

    // Then
    assertThat(catalog.pageComplete()).isTrue();
    assertThat(catalog.pools())
        .extracting(SportingObservation.Pool::poolReference)
        .containsExactly("PMA", "PMB");
    assertThat(catalog.pools())
        .extracting(SportingObservation.Pool::packReference)
        .containsOnly("PRENATIONAL");
    assertThat(catalog.pools()).allSatisfy(pool -> assertThat(pool.tourReference()).isNull());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"<h1>Unavailable</h1>", "<ul id=menu><li><a>Compétitions</a><ul></ul></li></ul>"})
  @DisplayName("Refuses a page without positive catalog evidence")
  void refusesFalseEmpty(String html) {
    // Given
    Document page = document(html, ROOT);

    // When / Then
    assertThatThrownBy(() -> discovery.parse(page, "2026/2027", "LIRA"))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"LIGU", "LIGY", "LIMART", "LIMY", "LIRE", "AALNV"})
  @DisplayName("Excluded organizers never produce FFVB sporting acquisition references")
  void excludesOrganizer(String organizer) {
    // Given
    String html = "<ul id=menu></ul>";

    // When / Then
    assertThatThrownBy(() -> discovery.parse(document(html, ROOT), "2026/2027", organizer))
        .isInstanceOf(FfvbAcquisitionException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "codent=LIRA",
        "codent=LIRA&division=SERIES",
        "codent=LIRA&division=SERIES&tour",
        "codent=LIRA&poule",
        "codent=LIRA&poule=INVALID POOL",
        "codent=LIRA&poule=AA&poule=BB",
        "codent&poule=BB"
      })
  @DisplayName("A malformed covered link makes discovery partial while preserving usable pools")
  void keepsPartialCatalog(String query) {
    // Given
    String html =
        """
        <ul id=menu><li><a>Compétitions</a><ul><li><a>REGIONAL</a><ul>
        <li><a href="vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=AA">Pool A</a></li>
        <li><a href="vbspo_calendrier.php?saison=2026/2027&%s">Broken pool</a></li>
        </ul></li><li><a>COUPE DE FRANCE</a><ul>
        <li><a href="vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=CUP">Cup</a></li>
        </ul></li></ul></li></ul>
        """
            .formatted(query);
    Document page = document(html, ROOT);

    // When
    FfvbDiscovery.Catalog catalog = new FfvbDiscovery.Catalog();
    List<URI> rounds = discovery.read(page, "2026/2027", "LIRA", catalog);

    // Then
    assertThat(catalog.pageComplete()).isFalse();
    assertThat(catalog.pageFailure()).isNotBlank();
    assertThat(rounds).isEmpty();
    assertThat(catalog.pools())
        .extracting(SportingObservation.Pool::poolReference)
        .containsExactly("AA");
  }

  @Test
  @DisplayName("Only unambiguous named pools qualify when a menu contradicts itself")
  void excludesDisputedAndUnnamedPools() {
    // Given
    String html =
        """
        <form><span>Regional</span><select>
          <option value='vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=AA'>First</option>
          <option value='vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=AA'>Other</option>
          <option value='vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=AA'>First</option>
          <option value='vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=BB'></option>
          <option value='vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=CC'>Pool C</option>
        </select></form>
        """;

    // When
    FfvbDiscovery.Catalog catalog = discovery.parse(document(html, ROOT), "2026/2027", "LIRA");

    // Then
    assertThat(catalog.pageComplete()).isFalse();
    assertThat(catalog.pools())
        .extracting(SportingObservation.Pool::poolReference)
        .containsExactly("CC");
  }

  private Document document(String html, URI url) {
    return FfvbPage.document(html.getBytes(FfvbPage.CHARSET), url);
  }
}
