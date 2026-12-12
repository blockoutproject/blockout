package com.blockout.collector.acquisition.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.ffvb.FfvbDiscovery;
import com.blockout.collector.acquisition.lnv.LnvDiscovery;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Real native entry interpreters and ECS encoding with controlled transport and backend owners. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
    classes = CurrentEntryOperationalEvidenceIntegrationTest.LoggingConfiguration.class,
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = {
      "spring.main.banner-mode=off",
      "spring.main.log-startup-info=false",
      "spring.main.keep-alive=false"
    })
@DisplayName("Current official entry evidence")
class CurrentEntryOperationalEvidenceIntegrationTest {
  private static final URI ENTRY = URI.create("https://www.lnv.fr/competitions/alterna-volstar");
  private static final URI SOURCE =
      URI.create("https://lnv-web.dataproject.com/CompetitionMatches.aspx?ID=901&PID=902");
  private final ProviderPages http = mock(ProviderPages.class);
  private final CollectionBackend backend = mock(CollectionBackend.class);
  private DiscoverSeasonSources discovery;

  @Test
  @DisplayName("A usable reread recovers only the same official entry")
  void recoversSameEntry(CapturedOutput output) {
    // Given
    doThrow(new java.io.UncheckedIOException(new IOException("private-provider-body")))
        .doReturn(response(ENTRY, "<iframe src='" + SOURCE + "'></iframe>"))
        .when(http)
        .page(ENTRY);
    doReturn(
            response(
                SOURCE,
                "<title>Alterna VOLSTAR 2026/2027</title><a href='" + SOURCE + "'>Regular</a>"))
        .when(http)
        .page(SOURCE);

    // When
    discovery.currentLnvEntries();
    discovery.currentLnvEntries();

    // Then
    assertThat(entry(output, "lnv-men-first"))
        .extracting(log -> log.path("collection_entry_usable").asInt(-1))
        .containsExactly(0, 1);
    assertThat(entry(output, "lnv-women-first"))
        .extracting(log -> log.path("collection_entry_usable").asInt(-1))
        .containsExactly(0, 0);
    verify(backend).observeSource(any());
    assertThat(output.getAll())
        .doesNotContain("private-provider-body", "www.lnv.fr", "lnv-web.dataproject.com");
  }

  @Test
  @DisplayName("An unrecognized entry cannot manufacture recovery")
  void refusesUnrecognizedEntry(CapturedOutput output) {
    // Given
    doReturn(response(ENTRY, "<html>unrecognized page</html>")).when(http).page(ENTRY);

    // When
    discovery.currentLnvEntries();

    // Then
    assertThat(entry(output, "lnv-men-first"))
        .singleElement()
        .satisfies(
            log -> {
              assertThat(log.path("collection_entry_usable").asInt(-1)).isZero();
              assertThat(log.path("outcome").asText()).isEqualTo("failed");
            });
    verify(backend, never()).observeSource(any());
  }

  @Test
  @DisplayName("A successful HTTP response with unreadable FFVB data leaves the entry incomplete")
  void retainsPartialEntryFailure(CapturedOutput output) {
    // Given
    URI entry = URI.create("https://www.ffvb.org/120-37-1-Championnats-Regionaux");
    URI broken = URI.create("https://www.ffvbbeach.org/ffvbapp/resu/broken.htm");
    URI valid = URI.create("https://www.ffvbbeach.org/ffvbapp/resu/valid.htm");
    doReturn(response(broken, "<html>unrecognized page</html>"))
        .when(http)
        .currentEntryPage(broken);
    doReturn(
            response(entry, "<a href='" + broken + "'>First</a><a href='" + valid + "'>Second</a>"))
        .when(http)
        .currentEntryPage(entry);
    doReturn(
            response(
                valid,
                "<span>Regional</span><select><option value='vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=AA'>Pool</option></select>"))
        .when(http)
        .currentEntryPage(valid);

    // When
    discovery.currentFfvbEntries();

    // Then
    verify(backend).observeSource(any());
    assertThat(entry(output, "ffvb-regional"))
        .singleElement()
        .satisfies(log -> assertThat(log.path("collection_entry_usable").asInt(-1)).isZero());
  }

  @Test
  @DisplayName(
      "An official navigation page can lead to a complete FFVB menu with a blank root season")
  void followsNavigationToMenu(CapturedOutput output) {
    // Given
    URI entry = URI.create("https://www.ffvb.org/120-37-1-Championnats-Regionaux");
    URI index = URI.create("https://www.ffvbbeach.org/ffvbapp/resu/index.htm");
    URI root = index.resolve("vbspo_home.php?codent=LIRA&saison=");
    doReturn(response(entry, "<a href='" + index + "'>Regional</a>"))
        .when(http)
        .currentEntryPage(entry);
    doReturn(response(index, "<iframe src='" + root + "'></iframe>"))
        .when(http)
        .currentEntryPage(index);
    doReturn(
            response(
                root,
                """
        <select name=saison><option selected value='2026/2027'>Season</option></select>
        <span>Regional</span><select>
          <option value='vbspo_calendrier.php?saison=2026/2027&codent=LIRA&poule=AA'>Pool A</option>
        </select>
        """))
        .when(http)
        .currentEntryPage(root);

    // When
    discovery.currentFfvbEntries();

    // Then
    verify(backend).observeSource(any());
    assertThat(entry(output, "ffvb-regional"))
        .extracting(log -> log.path("collection_entry_usable").asInt(-1))
        .containsExactly(1);
  }

  @ParameterizedTest
  @CsvSource({
    "LIRA, 2026/2027, poule=AA, 2026/2027, 1",
    "LIRA, 2026/2027, poule=AA, '', 1",
    "LIRA, 2026/2027, poule=AA, %20, 1",
    "LIRA, 2026/2027, poule=AA, 2025/2026, 0",
    "LIRA, 2026/2027, division=OTHER, 2026/2027, 0",
    "OTHER, 2026/2027, poule=AA, 2026/2027, 0",
    "LIRA, 2025/2026, poule=AA, 2025/2026, 0"
  })
  @DisplayName("A partial FFVB menu needs a qualified pool to establish its current source")
  void discoversPartialMenu(
      String organizer,
      String season,
      String reference,
      String siblingSeason,
      int proposals,
      CapturedOutput output) {
    // Given
    URI entry = URI.create("https://www.ffvb.org/120-37-1-Championnats-Regionaux");
    URI root = URI.create("https://www.ffvbbeach.org/ffvbapp/resu/vbspo_home.php?codent=LIRA");
    doReturn(response(entry, "<a href='" + root + "'>Ligue</a>"))
        .when(http)
        .currentEntryPage(entry);
    String menu =
        """
        <select name=saison><option selected value='2026/2027'>Season</option></select>
        <ul id=menu><li><a>Comp&eacute;titions</a><ul><li><a>Regional</a><ul>
          <li><a href='vbspo_calendrier.php?saison=%4$s&codent=LIRA&division=SERIES'>Series</a></li>
          <li><a href='vbspo_calendrier.php?saison=%1$s&codent=%2$s&%3$s'>Pool</a></li>
        </ul></li></ul></li></ul>
        """
            .formatted(season, organizer, reference, siblingSeason);
    ProviderResponse page = response(root, menu);
    doReturn(page).when(http).currentEntryPage(root);
    doReturn(page).when(http).page(root);

    // When
    discovery.currentFfvbEntries();
    DiscoverSeasonSources.Qualification historical =
        discovery.qualify(
            new CollectionBackend.Candidate(
                root, "2026/2027", CollectionProviderEnum.FFVB, "LIRA"));

    // Then
    verify(backend, times(proposals)).observeSource(any());
    assertThat(historical.state()).isEqualTo(SourceValidationStateEnum.INVALID);
    assertThat(entry(output, "ffvb-regional"))
        .extracting(log -> log.path("collection_entry_usable").asInt(-1))
        .containsExactly(0);
  }

  @Test
  @DisplayName("A readable LNV entry without seasonal evidence remains unresolved")
  void reportsUnknownSeason(CapturedOutput output) {
    // Given
    doReturn(response(ENTRY, "<iframe src='" + SOURCE + "'></iframe>")).when(http).page(ENTRY);
    doReturn(
            response(
                SOURCE,
                """
                <title>Alterna VOLSTAR</title>
                <a href="CompetitionMatches.aspx?ID=901&PID=902">Calendrier</a>
                <div class="rmpView" id="Content_Main_903">
                  <span id="group_lbl_title">Groupe A</span>
                  <div id="row_MatchRow"><span id="row_LB_DataOra">17/10/2026 - 20:00</span></div>
                </div>
                """))
        .when(http)
        .page(SOURCE);

    // When
    discovery.currentLnvEntries();

    // Then
    assertThat(entry(output, "lnv-men-first"))
        .singleElement()
        .satisfies(
            log -> {
              assertThat(log.path("collection_entry_usable").asInt(-1)).isZero();
              assertThat(log.path("outcome").asText()).isEqualTo("failed");
            });
    verify(backend, never()).observeSource(any());
  }

  /** Starts each scenario with unavailable entries, real parsers and an active native lifecycle. */
  @BeforeEach
  void startsWithUnavailableEntries() {
    doThrow(new java.io.UncheckedIOException(new IOException("private-provider-body")))
        .when(http)
        .page(any());
    doThrow(new java.io.UncheckedIOException(new IOException("private-provider-body")))
        .when(http)
        .currentEntryPage(any());
    CollectorLifecycle lifecycle = new CollectorLifecycle(backend);
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    lifecycle.start();
    discovery =
        new DiscoverSeasonSources(
            http,
            http,
            new FfvbDiscovery(),
            new LnvDiscovery(),
            backend,
            lifecycle,
            Clock.fixed(Instant.parse("2026-10-25T00:00:00Z"), ZoneOffset.UTC));
  }

  /**
   * Supplies bounded synthetic native markup without a live provider or a copied transport model.
   *
   * @param url response URL required for native context qualification
   * @param html synthetic interpretable provider markup
   * @return completed controlled response
   */
  private ProviderResponse response(URI url, String html) {
    return new ProviderResponse(html.getBytes(StandardCharsets.UTF_8), url);
  }

  /**
   * Selects one stable official entry from the actual native ECS stream.
   *
   * @param output this scenario's captured console output
   * @param scope fixed public entry identity, never a raw URL
   * @return scoped observations in their emitted order
   */
  private List<JsonNode> entry(CapturedOutput output, String scope) {
    JsonMapper json = JsonMapper.builder().build();
    return output
        .getOut()
        .lines()
        .filter(line -> line.startsWith("{"))
        .map(json::readTree)
        .filter(
            log ->
                log.path("operation").asText().equals("source_discovery")
                    && log.path("scope").asText().equals(scope))
        .toList();
  }

  /** Starts only Boot's native console encoder; the discovery owner is constructed by each test. */
  @Configuration(proxyBeanMethods = false)
  static class LoggingConfiguration {}
}
