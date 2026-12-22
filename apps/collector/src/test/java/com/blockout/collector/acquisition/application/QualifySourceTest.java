package com.blockout.collector.acquisition.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Candidate interpretation uses controlled complete HTTP responses; no backend mutation is implied.
 */
@DisplayName("Exact admitted source qualification")
class QualifySourceTest {
  @Test
  @DisplayName(
      "A supported LNV championship without season evidence requires explicit confirmation")
  void requiresSeasonEvidence() {
    // Given
    ProviderPages http = mock(ProviderPages.class);
    URI url = URI.create("https://lnv-web.dataproject.com/CompetitionHome.aspx?ID=901");
    byte[] page =
        "<title>Alterna VOLSTAR</title><a href='CompetitionMatches.aspx?ID=901&PID=902'>Regular</a>"
            .getBytes(StandardCharsets.UTF_8);
    doReturn(new ProviderResponse(page, url)).when(http).page(url);
    DiscoverSeasonSources discovery = lnvDiscovery(http);

    // When
    DiscoverSeasonSources.Qualification result =
        discovery.qualify(
            new CollectionBackend.Candidate(url, "2026/2027", CollectionProviderEnum.LNV, "901"));

    // Then
    assertThat(result.state()).isEqualTo(SourceValidationStateEnum.CONFIRMATION_REQUIRED);
    assertThat(result.seasonEvidence()).isNull();
  }

  @Test
  @DisplayName("A supported-origin redirect into another championship cannot be confirmed away")
  void refusesWrongChampionship() {
    // Given
    ProviderPages http = mock(ProviderPages.class);
    URI url = URI.create("https://lnv-web.dataproject.com/CompetitionHome.aspx?ID=901");
    byte[] page =
        "<title>Alterna VOLSTAR</title><a href='CompetitionMatches.aspx?ID=999&PID=902'>Regular</a>"
            .getBytes(StandardCharsets.UTF_8);
    doReturn(
            new ProviderResponse(
                page, URI.create("https://lnv-web.dataproject.com/CompetitionHome.aspx?ID=999")))
        .when(http)
        .page(url);
    DiscoverSeasonSources discovery = lnvDiscovery(http);

    // When
    DiscoverSeasonSources.Qualification result =
        discovery.qualify(
            new CollectionBackend.Candidate(url, "2026/2027", CollectionProviderEnum.LNV, "901"));

    // Then
    assertThat(result.state()).isEqualTo(SourceValidationStateEnum.INVALID);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("Qualification preserves technical unavailability separately from content refusal")
  void preservesFailureCategory(boolean unavailable) {
    // Given
    ProviderPages http = mock(ProviderPages.class);
    URI url = URI.create("https://lnv-web.dataproject.com/CompetitionHome.aspx?ID=901");
    if (unavailable) {
      doThrow(new java.io.UncheckedIOException(new IOException("Synthetic transport failure")))
          .when(http)
          .page(url);
    } else {
      doReturn(
              new ProviderResponse(
                  "<html>Unsupported synthetic content</html>".getBytes(StandardCharsets.UTF_8),
                  url))
          .when(http)
          .page(url);
    }
    DiscoverSeasonSources discovery = lnvDiscovery(http);

    // When
    DiscoverSeasonSources.Qualification evidence =
        discovery.qualify(
            new CollectionBackend.Candidate(url, "2023/2024", CollectionProviderEnum.LNV, "901"));

    // Then
    assertThat(evidence.state()).isEqualTo(SourceValidationStateEnum.INVALID);
    assertThat(evidence.reason())
        .isEqualTo(
            unavailable
                ? "Unavailable or unsupported source context"
                : "Missing or contradictory LNV championship heading");
    assertThat(evidence.reasonType())
        .isEqualTo(
            URI.create(
                unavailable
                    ? "urn:blockout:acquisition:technical"
                    : "urn:blockout:acquisition:structure"));
  }

  private DiscoverSeasonSources lnvDiscovery(ProviderPages http) {
    return CompetitionSourceFixture.discovery(
        http,
        mock(CollectionBackend.class),
        mock(CollectorLifecycle.class),
        Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
  }
}
