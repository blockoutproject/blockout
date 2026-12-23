package com.blockout.collector.acquisition.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.util.Set;
import org.apache.hc.core5.http.HttpHost;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Qualifies allowed HTTP origins without constructing a transport or contacting a provider. */
@DisplayName("Provider origin qualification")
class ProviderOriginTest {
  @ParameterizedTest
  @CsvSource({
    "https://provider.example.invalid, https://provider.example.invalid:443/source",
    "https://provider.example.invalid:443, https://provider.example.invalid/source",
    "http://provider.example.invalid, http://provider.example.invalid:80/source",
    "http://provider.example.invalid:80, http://provider.example.invalid/source"
  })
  @DisplayName("Accepts the same origin with an omitted or explicit default port")
  void acceptsEquivalentOrigin(String allowed, String requested) {
    // Given
    Set<HttpHost> origins = Set.of(HttpHost.create(URI.create(allowed)));

    // When / Then
    assertThatCode(() -> ProviderHttpClient.requireOrigin(URI.create(requested), origins))
        .doesNotThrowAnyException();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://provider.example.invalid:444/source",
        "http://provider.example.invalid/source",
        "https://foreign.example/source"
      })
  @DisplayName("Keeps different ports, schemes and hosts outside the allowed origin")
  void refusesDifferentOrigin(String requested) {
    // Given
    Set<HttpHost> origins = Set.of(HttpHost.create(URI.create("https://provider.example.invalid")));

    // When / Then
    assertThatThrownBy(() -> ProviderHttpClient.requireOrigin(URI.create(requested), origins))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
