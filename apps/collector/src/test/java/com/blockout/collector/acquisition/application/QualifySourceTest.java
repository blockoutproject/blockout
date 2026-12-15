package com.blockout.collector.acquisition.application;

import static com.blockout.collector.acquisition.application.CollectionCycleFixture.runningCandidate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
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
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Candidate interpretation uses controlled complete HTTP responses; no backend mutation is implied.
 */
@DisplayName("Exact admitted source qualification")
class QualifySourceTest {
  @ParameterizedTest(name = "FFVB candidate for {0} is {1}")
  @CsvSource({"2026/2027, QUALIFIED, 2026/2027", "2025/2026, INVALID,"})
  @DisplayName("FFVB qualification follows its complete published seasonal selector")
  void qualifiesFfvbSelector(
      String season, SourceValidationStateEnum expectedState, String expectedEvidence) {
    // Given
    URI root = URI.create("https://www.ffvbbeach.org/ffvbapp/resu/pbscript.htm");
    ProviderPages ffvbHttp = mock(ProviderPages.class);
    ProviderPages lnvHttp = mock(ProviderPages.class);
    when(ffvbHttp.page(root))
        .thenReturn(
            new ProviderResponse(
                """
                <form><span>Elite</span><select><option value="vbspo_calendrier.php?saison=2026/2027&codent=ABCCS&poule=EA">Elite A</option></select></form>
                """
                    .getBytes(StandardCharsets.UTF_8),
                root));
    Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
    CollectionBackend backend = mock(CollectionBackend.class);
    CollectorLifecycle lifecycle = mock(CollectorLifecycle.class);
    DiscoverSeasonSources discovery =
        new DiscoverSeasonSources(
            ffvbHttp, lnvHttp, new FfvbDiscovery(), new LnvDiscovery(), backend, lifecycle, clock);

    // When
    DiscoverSeasonSources.Qualification result =
        discovery.qualify(
            new CollectionBackend.Candidate(root, season, CollectionProviderEnum.FFVB, "ABCCS"));

    // Then
    assertThat(result.state()).isEqualTo(expectedState);
    assertThat(result.seasonEvidence()).isEqualTo(expectedEvidence);
    verify(ffvbHttp).page(root);
    if (expectedState == SourceValidationStateEnum.INVALID) {
      assertThat(result.reasonType()).isEqualTo(URI.create("urn:blockout:acquisition:structure"));
    }
    verifyNoMoreInteractions(ffvbHttp);
    verifyNoInteractions(lnvHttp);
  }

  @ParameterizedTest(name = "Collector replaced during the read - {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("Only the active collector submits validation of the admitted FFVB archive")
  void qualifiesAdmittedFfvbArchive(boolean replaced) {
    // Given
    CollectionBackend backend = mock(CollectionBackend.class);
    CollectorLifecycle lifecycle = new CollectorLifecycle(backend);
    when(backend.current()).thenReturn(new CollectionBackend.Runtime(0, null));
    when(backend.register(0, lifecycle.getIncarnationId()))
        .thenReturn(new CollectionBackend.Runtime(1, lifecycle.getIncarnationId()));
    lifecycle.start();
    UUID source = UUID.fromString("00000000-0000-4000-8000-000000000151");
    URI url = URI.create("https://www.ffvbbeach.org/ffvbapp/resu/seniors/2023-2024/index.htm");
    CollectionBackend.Candidate candidate =
        new CollectionBackend.Candidate(url, "2023/2024", CollectionProviderEnum.FFVB, "ABCCS");
    when(backend.admit(any())).thenAnswer(call -> runningCandidate(call.getArgument(0), candidate));
    CollectorLifecycle.AdmittedCycle context = lifecycle.admit(null, source, 7, null);
    clearInvocations(backend);
    ProviderPages ffvbHttp = mock(ProviderPages.class);
    ProviderPages lnvHttp = mock(ProviderPages.class);
    byte[] page =
        """
        <form><span>Elite</span><select>
          <option value="/ffvbapp/resu/vbspo_calendrier.php?saison=2023/2024&amp;codent=ABCCS&amp;poule=EA">Elite A</option>
        </select></form>
        """
            .getBytes(StandardCharsets.UTF_8);
    when(ffvbHttp.page(url))
        .thenAnswer(
            call -> {
              if (replaced) {
                lifecycle.stop();
              }
              return new ProviderResponse(page, url);
            });
    Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
    DiscoverSeasonSources discovery =
        new DiscoverSeasonSources(
            ffvbHttp, lnvHttp, new FfvbDiscovery(), new LnvDiscovery(), backend, lifecycle, clock);
    QualifySource service = new QualifySource(discovery, lifecycle, clock);

    // When / Then
    if (replaced) {
      assertThatThrownBy(() -> service.execute(context)).isInstanceOf(IllegalStateException.class);
      verify(ffvbHttp).page(url);
      verifyNoInteractions(backend);
      return;
    }
    service.execute(context);

    verify(ffvbHttp).page(url);
    verifyNoMoreInteractions(ffvbHttp);
    verifyNoInteractions(lnvHttp);
    verify(backend)
        .validate(
            source,
            new CollectionBackend.Validation(
                context.getCycle().id(),
                SourceValidationStateEnum.QUALIFIED,
                Instant.EPOCH,
                "2023/2024",
                null,
                null));
    verifyNoMoreInteractions(backend);
  }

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
    return new DiscoverSeasonSources(
        mock(ProviderPages.class),
        http,
        new FfvbDiscovery(),
        new LnvDiscovery(),
        mock(CollectionBackend.class),
        mock(CollectorLifecycle.class),
        Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
  }
}
