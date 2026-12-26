package com.blockout.collector.acquisition.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.EOFException;
import java.net.SocketTimeoutException;
import java.security.cert.CertPathBuilderException;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.util.stream.Stream;
import javax.net.ssl.SSLHandshakeException;
import org.apache.hc.client5.http.HttpRoute;
import org.apache.hc.client5.http.classic.ExecChain;
import org.apache.hc.client5.http.classic.ExecRuntime;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.message.BasicClassicHttpRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("Provider connections")
class ProviderConnectionTest {

  @ParameterizedTest
  @MethodSource("handshakeFailures")
  @DisplayName("Record one safe reason for a failed TLS handshake before transport")
  void reportsHandshakeFailure(Exception cause, String reason) {
    // Given
    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    ProviderConnection connection = new ProviderConnection("ffvb", meters);
    BasicClassicHttpRequest request = new BasicClassicHttpRequest("GET", "/");
    HttpRoute route = new HttpRoute(new HttpHost("https", "example.invalid", 443));
    ExecChain.Scope scope =
        new ExecChain.Scope(
            "test", route, request, mock(ExecRuntime.class), HttpClientContext.create());
    SSLHandshakeException failure = new SSLHandshakeException("Handshake failed");
    failure.initCause(cause);

    ExecChain handshake =
        (_, _) -> {
          throw failure;
        };

    // When / Then
    assertThatThrownBy(() -> connection.execute(request, scope, handshake)).isSameAs(failure);
    assertThat(meters.getMeters()).hasSize(1);
    assertThat(
            meters
                .get("collection.provider.connection.failures")
                .tags("reason", reason, "status", "no_response")
                .counter()
                .count())
        .isEqualTo(1);
  }

  private static Stream<Arguments> handshakeFailures() {
    return Stream.of(
        Arguments.of(new CertificateException(), "tls_certificate"),
        Arguments.of(new CertificateException(new CertPathBuilderException()), "tls_certificate"),
        Arguments.of(new CertPathValidatorException(), "tls_certificate"),
        Arguments.of(new EOFException(), "tls_eof"),
        Arguments.of(new SocketTimeoutException(), "tls_timeout"),
        Arguments.of(new Exception("certificate timeout"), "tls"));
  }
}
