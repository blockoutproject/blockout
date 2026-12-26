package com.blockout.collector.acquisition.infrastructure.provider;

import com.blockout.collector.acquisition.application.CollectionMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.security.cert.CertPathBuilderException;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.time.Instant;
import javax.net.ssl.SSLException;
import org.apache.hc.client5.http.classic.ExecChain;
import org.apache.hc.client5.http.classic.ExecChainHandler;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ConnectionRequestTimeoutException;
import org.apache.hc.core5.http.HttpException;
import org.springframework.core.NestedExceptionUtils;

/** Separates connection failures and proxy replies from provider exchanges. */
public record ProviderConnection(String provider, MeterRegistry meters)
    implements ExecChainHandler {
  static final String EXCHANGE_STARTED = "blockout.provider-exchange-started";
  private static final String CONNECTING = "blockout.provider-connecting";

  /**
   * Apache can return a refused CONNECT directly, before entering the origin transport. Reset the
   * marker for each retry and redirect, even when reusing the execution context.
   */
  @Override
  public ClassicHttpResponse execute(
      ClassicHttpRequest request, ExecChain.Scope scope, ExecChain chain)
      throws IOException, HttpException {
    scope.clientContext.setAttribute(CONNECTING, true);
    ClassicHttpResponse response;
    try {
      response = chain.proceed(request, scope);
    } catch (IOException | HttpException failure) {
      if (scope.clientContext.getAttribute(CONNECTING) != null) {
        String reason =
            switch (failure) {
              case ConnectionRequestTimeoutException _ -> "pool_timeout";
              case UnknownHostException _ -> "dns";
              case SocketTimeoutException _ -> "timeout";
              case ConnectException _ -> "connect";
              case SSLException tls -> tlsReason(tls);
              case HttpException _ -> "protocol";
              default -> "io";
            };
        recordFailure(scope, reason, "no_response");
      }
      throw failure;
    }

    boolean tunnelRefused =
        scope.route.isTunnelled() && scope.clientContext.getAttribute(CONNECTING) != null;
    if (tunnelRefused || proxyChallenge(scope, status(response))) {
      scope.clientContext.removeAttribute(EXCHANGE_STARTED);
      try (response) {
        // A graceful close can drain a proxy's open HTTP 407 body before releasing the pool slot.
        scope.execRuntime.discardEndpoint();
        recordFailure(
            scope, tunnelRefused ? "tunnel_refused" : "proxy_auth_required", status(response));
        throw new HttpException("Forward proxy refused the request");
      }
    }
    return response;
  }

  private static String tlsReason(SSLException failure) {
    return switch (NestedExceptionUtils.getMostSpecificCause(failure)) {
      case CertPathBuilderException _, CertPathValidatorException _, CertificateException _ ->
          "tls_certificate";
      case EOFException _ -> "tls_eof";
      case SocketTimeoutException _ -> "tls_timeout";
      default -> "tls";
    };
  }

  public static void transportStarted(ExecChain.Scope scope) {
    scope.clientContext.removeAttribute(CONNECTING);
    scope.clientContext.setAttribute(EXCHANGE_STARTED, Instant.now());
  }

  /** Only a forward proxy's authentication challenge is unambiguous over plain HTTP. */
  public static boolean proxyChallenge(ExecChain.Scope scope, String status) {
    return "407".equals(status) && scope.route.getProxyHost() != null && !scope.route.isTunnelled();
  }

  public static String status(ClassicHttpResponse response) {
    int code = response.getCode();
    return code >= 100 && code < 600 ? Integer.toString(code) : "invalid_status";
  }

  private void recordFailure(ExecChain.Scope scope, String reason, String status) {
    CollectionMetrics.record(
        () ->
            meters
                .counter(
                    "collection.provider.connection.failures",
                    "provider",
                    provider,
                    "route",
                    scope.route.getProxyHost() == null ? "direct" : "proxy",
                    "reason",
                    reason,
                    "status",
                    status)
                .increment());
  }
}
