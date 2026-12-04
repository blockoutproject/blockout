package com.blockout.collector.acquisition.infrastructure.provider;

import com.blockout.collector.acquisition.application.ProviderPages;
import com.blockout.collector.acquisition.application.ProviderResponse;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.Charset;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.apache.hc.client5.http.HttpResponseException;
import org.apache.hc.client5.http.cache.CacheResponseStatus;
import org.apache.hc.client5.http.cache.HttpCacheContext;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.entity.UrlEncodedFormEntity;
import org.apache.hc.client5.http.impl.DefaultSchemePortResolver;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.protocol.RedirectLocations;
import org.apache.hc.client5.http.routing.RoutingSupport;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.NameValuePair;
import org.apache.hc.core5.http.io.HttpClientResponseHandler;
import org.apache.hc.core5.http.message.StatusLine.StatusClass;

/**
 * Synchronous provider reads through native pooled connections; parsing requires complete bounded
 * content.
 */
@RequiredArgsConstructor
public final class ProviderHttpClient implements ProviderPages, AutoCloseable {
  /** Per-exchange native protocol evidence; distinguishes 200 revalidation from 304 reuse. */
  public static final String SUPPLIER_BODY = "blockout.supplier-body";

  /** Native execution context attribution follows each retry and redirect of the logical read. */
  public static final String CURRENT_ENTRY = "blockout.current-entry";

  private final CloseableHttpClient http;
  private final Set<HttpHost> origins;
  private final int maxResponseBytes;
  private final List<Header> pageHeaders;
  private final String provider;
  private final MeterRegistry meters;

  private enum FetchOutcome {
    SUCCESS,
    HTTP_ERROR,
    IO_ERROR,
    FAILED;

    private final String tag = name().toLowerCase(Locale.ROOT);
  }

  /** {@inheritDoc} */
  @Override
  public ProviderResponse page(URI uri) {
    return page(uri, HttpCacheContext.create());
  }

  /** {@inheritDoc} */
  @Override
  public ProviderResponse currentEntryPage(URI uri) {
    HttpCacheContext context = HttpCacheContext.create();
    context.setAttribute(CURRENT_ENTRY, true);
    return page(uri, context);
  }

  private ProviderResponse page(URI uri, HttpCacheContext context) {
    requireOrigin(uri, origins);
    return pageResponse(new HttpGet(uri), context);
  }

  /**
   * Reads a resource under its client's native HTTP cache policy.
   *
   * @param uri qualified published resource URL
   * @return bounded response without treating cache reuse as a new observation, or a direct
   *     acquisition failure
   * @throws IllegalArgumentException for an unsupported origin or embedded credentials
   * @throws UncheckedIOException for transport, status or complete-body failure
   * @throws RequestNotPermitted when the finite provider permit wait is exhausted or interrupted
   */
  public ProviderResponse get(URI uri) {
    requireOrigin(uri, origins);
    return response(new HttpGet(uri), HttpCacheContext.create(), false);
  }

  /** Status and bounded body for responses the source accepts for interpretation. */
  public record StatusResponse(int status, byte[] body) {}

  /**
   * Reads a native GET with explicitly accepted statuses after ordinary retries and redirects.
   *
   * @param uri original source URL, checked before Apache normalizes it
   * @param headers source representation headers
   * @param acceptedStatuses statuses the source can interpret
   * @return actual status and bounded body
   * @throws IllegalArgumentException for an unsupported origin or embedded credentials
   * @throws UncheckedIOException for transport, status or complete-body failure
   * @throws RequestNotPermitted when the finite provider permit wait is exhausted or interrupted
   */
  public StatusResponse readStatus(URI uri, List<Header> headers, Set<Integer> acceptedStatuses) {
    requireOrigin(uri, origins);
    HttpGet request = new HttpGet(uri);
    headers.forEach(request::setHeader);
    return execute(
        request,
        null,
        response -> {
          int status = response.getCode();
          return new StatusResponse(
              status, boundedBody(request, response, acceptedStatuses.contains(status), false));
        });
  }

  /**
   * Sends a repeatable ordinary form POST; Apache retains its native method/retry rules.
   *
   * @param uri official form action
   * @param fields qualified source form fields, never copied to diagnostics
   * @param charset native form encoding
   * @return complete decompressed response, or a direct acquisition failure
   * @throws IllegalArgumentException for an unsupported origin or embedded credentials
   * @throws UncheckedIOException for transport, status or complete-body failure
   * @throws RequestNotPermitted when the finite provider permit wait is exhausted or interrupted
   */
  public byte[] post(URI uri, List<? extends NameValuePair> fields, Charset charset) {
    HttpPost request = form(uri, fields, charset);
    return execute(
        request, null, response -> boundedBody(request, response, isSuccessful(response), false));
  }

  /**
   * Reads a native document form response, refusing declared PDF or octet-stream entities before
   * body consumption.
   *
   * @param uri qualified match form action
   * @param fields ephemeral published form state
   * @param charset native form encoding
   * @return final allowed response context, or a direct acquisition failure
   * @throws IllegalArgumentException for an unsupported origin or embedded credentials
   * @throws UncheckedIOException for transport, status or complete-body failure
   * @throws RequestNotPermitted when the finite provider permit wait is exhausted or interrupted
   */
  public ProviderResponse postPage(URI uri, List<? extends NameValuePair> fields, Charset charset) {
    return pageResponse(form(uri, fields, charset), HttpCacheContext.create());
  }

  private ProviderResponse pageResponse(HttpUriRequestBase request, HttpCacheContext context) {
    request.setHeader("Cache-Control", "no-store");
    pageHeaders.forEach(request::setHeader);
    return response(request, context, true);
  }

  private HttpPost form(URI uri, List<? extends NameValuePair> fields, Charset charset) {
    requireOrigin(uri, origins);
    HttpPost request = new HttpPost(uri);
    request.setEntity(new UrlEncodedFormEntity(fields, charset));
    return request;
  }

  /**
   * Rejects foreign origins and URL credentials before connection or redirect execution. Apache
   * normalizes omitted default ports on both sides of the comparison.
   *
   * @param uri absolute source URI
   * @param origins this provider's configured native HTTP origins
   * @throws IllegalArgumentException for credentials, a fragment, a non-HTTP URL or a foreign
   *     origin
   */
  public static void requireOrigin(URI uri, Set<HttpHost> origins) {
    if (uri.getUserInfo() != null
        || uri.getFragment() != null
        || uri.getHost() == null
        || !("http".equalsIgnoreCase(uri.getScheme())
            || "https".equalsIgnoreCase(uri.getScheme()))) {
      throw new IllegalArgumentException("Unsupported provider origin");
    }
    HttpHost destination =
        RoutingSupport.normalize(HttpHost.create(uri), DefaultSchemePortResolver.INSTANCE);
    if (origins.stream()
        .map(origin -> RoutingSupport.normalize(origin, DefaultSchemePortResolver.INSTANCE))
        .noneMatch(destination::equals)) {
      throw new IllegalArgumentException("Unsupported provider origin");
    }
  }

  /**
   * Preserves native redirect and cache provenance for readers that use it.
   *
   * @param request native request
   * @param context this read's native attribution, redirect and cache context
   * @param page whether binary document bodies are forbidden
   * @return complete allowed content and native response metadata
   * @throws UncheckedIOException for forbidden content, status, transport or size failures
   */
  private ProviderResponse response(
      HttpUriRequestBase request, HttpCacheContext context, boolean page) {
    return execute(
        request,
        context,
        response -> {
          byte[] body = boundedBody(request, response, isSuccessful(response), page);
          RedirectLocations redirects = context.getRedirectLocations();
          URI actual =
              redirects == null || redirects.size() == 0
                  ? requestUri(request)
                  : redirects.get(redirects.size() - 1);
          CacheResponseStatus status = context.getCacheResponseStatus();
          return new ProviderResponse(
              body,
              actual,
              status == null
                  || status == CacheResponseStatus.CACHE_MISS
                  || Boolean.TRUE.equals(context.getAttribute(SUPPLIER_BODY)));
        });
  }

  /** Measures a logical read through native waits, retries, cache handling and body consumption. */
  private <T> T execute(
      HttpUriRequestBase request, HttpCacheContext context, HttpClientResponseHandler<T> read) {
    Timer.Sample sample = Timer.start(meters);
    FetchOutcome outcome = FetchOutcome.FAILED;
    try {
      T result = http.execute(request, context, read);
      outcome = FetchOutcome.SUCCESS;
      return result;
    } catch (IOException failure) {
      outcome =
          failure instanceof HttpResponseException
              ? FetchOutcome.HTTP_ERROR
              : FetchOutcome.IO_ERROR;
      throw new UncheckedIOException("Provider read failed", failure);
    } finally {
      sample.stop(
          Timer.builder("collection.provider.fetch.duration")
              .description("Elapsed time of a complete logical provider read")
              .tags("provider", provider, "outcome", outcome.tag)
              .register(meters));
    }
  }

  private boolean isSuccessful(ClassicHttpResponse response) {
    return StatusClass.from(response.getCode()) == StatusClass.SUCCESSFUL;
  }

  private URI requestUri(HttpUriRequestBase request) throws IOException {
    try {
      return request.getUri();
    } catch (URISyntaxException failure) {
      throw new IOException("Invalid source URL", failure);
    }
  }

  /**
   * Cancels terminal refusals before consuming a body and rejects decoded overflow.
   *
   * @param request active native request, cancelled on overflow
   * @param response terminal native response after retries and redirects
   * @param acceptedStatus whether the caller can interpret this response status
   * @param page whether declared binary document bodies are forbidden
   * @return complete bytes, including an explicitly empty entity
   * @throws IOException for a refused status, forbidden content, stream failure or decoded overflow
   */
  private byte[] boundedBody(
      HttpUriRequestBase request,
      ClassicHttpResponse response,
      boolean acceptedStatus,
      boolean page)
      throws IOException {
    if (!acceptedStatus) {
      request.cancel();
      throw new HttpResponseException(response.getCode(), "Provider read failed");
    }
    HttpEntity entity = response.getEntity();
    if (entity == null) {
      return new byte[0];
    }
    String type = entity.getContentType();
    if (page && type != null) {
      String normalized = type.toLowerCase(Locale.ROOT);
      if (normalized.startsWith("application/pdf")
          || normalized.startsWith("application/octet-stream")) {
        request.cancel();
        throw new IOException("Binary document bodies are not collection pages");
      }
    }
    try (InputStream content = entity.getContent()) {
      byte[] bytes = content.readNBytes(maxResponseBytes);
      if (content.read() != -1) {
        request.cancel();
        throw new IOException("Provider response exceeds the configured byte limit");
      }
      return bytes;
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>Closes native pooled connections when the application closes. Callers own execution and
   * interruption; permit waiting retains its configured finite bound.
   *
   * @throws IOException when native HTTP resource shutdown fails
   */
  @Override
  public void close() throws IOException {
    http.close();
  }
}
