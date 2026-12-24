package com.blockout.collector.acquisition.infrastructure.provider;

import com.blockout.collector.acquisition.application.CollectionMetrics;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.acquisition.application.ProviderPages;
import com.blockout.collector.acquisition.application.ProviderResponse;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.Charset;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.apache.hc.client5.http.HttpResponseException;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.entity.UrlEncodedFormEntity;
import org.apache.hc.client5.http.impl.DefaultRedirectStrategy;
import org.apache.hc.client5.http.impl.DefaultSchemePortResolver;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.client5.http.protocol.RedirectLocations;
import org.apache.hc.client5.http.routing.RoutingSupport;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.NameValuePair;
import org.apache.hc.core5.http.io.HttpClientResponseHandler;
import org.apache.hc.core5.http.message.StatusLine.StatusClass;
import org.jspecify.annotations.Nullable;

/**
 * Synchronous provider reads through native pooled connections; parsing requires complete bounded
 * content.
 */
@RequiredArgsConstructor
public final class ProviderHttpClient implements ProviderPages, AutoCloseable {
  private enum Operation {
    ORDINARY,
    CURRENT_ENTRY,
    EXPORT;

    private final String tag = name().toLowerCase(Locale.ROOT);
  }

  /** Carries the logical operation through every physical redirect and retry. */
  public static String operation(HttpClientContext context) {
    return context.getAttribute(Operation.class.getName()) instanceof Operation operation
        ? operation.tag
        : Operation.ORDINARY.tag;
  }

  private final CloseableHttpClient http;
  private final Set<HttpHost> origins;
  private final int maxResponseBytes;
  private final List<Header> pageHeaders;
  private final String provider;
  private final MeterRegistry meters;
  private final Function<Attempt, ProviderResponse> dispatch;

  private enum FetchOutcome {
    SUCCESS,
    PERMIT_REFUSED,
    CANCELLED,
    HTTP_ERROR,
    IO_ERROR,
    FAILED;

    private final String tag = name().toLowerCase(Locale.ROOT);
  }

  /** {@inheritDoc} */
  @Override
  public ProviderResponse page(URI uri) {
    requireOrigin(uri, origins);
    return pageResponse(new HttpGet(uri), Operation.ORDINARY);
  }

  /**
   * Identifies discovery exchanges, including redirects and retries, on the same connection pool.
   */
  public ProviderResponse currentEntryPage(URI uri) {
    requireOrigin(uri, origins);
    return pageResponse(new HttpGet(uri), Operation.CURRENT_ENTRY);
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
   * @throws PermitUnavailable when the provider budget refuses a request
   */
  public StatusResponse readStatus(URI uri, List<Header> headers, Set<Integer> acceptedStatuses) {
    requireOrigin(uri, origins);
    HttpGet request = new HttpGet(uri);
    headers.forEach(request::setHeader);
    HttpClientContext context = HttpClientContext.create();
    return measure(
        context,
        () ->
            execute(
                request,
                context,
                response -> {
                  int status = response.getCode();
                  return new StatusResponse(
                      status,
                      boundedBody(request, response, acceptedStatuses.contains(status), false));
                }));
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
   * @throws PermitUnavailable when the provider budget refuses a request
   */
  public ProviderResponse postPage(URI uri, List<? extends NameValuePair> fields, Charset charset) {
    return pageResponse(form(uri, fields, charset), Operation.ORDINARY);
  }

  /** Bounded file export that may be served as octet-stream. Keep the final URL for attribution. */
  public ProviderResponse postExport(
      URI uri, List<? extends NameValuePair> fields, Charset charset) {
    return pageResponse(form(uri, fields, charset), Operation.EXPORT);
  }

  private HttpPost form(URI uri, List<? extends NameValuePair> fields, Charset charset) {
    requireOrigin(uri, origins);
    HttpPost request = new HttpPost(uri);
    request.setEntity(new UrlEncodedFormEntity(fields, charset));
    return request;
  }

  private ProviderResponse pageResponse(HttpUriRequestBase request, Operation operation) {
    Attempt first = new Attempt(request, operation);
    try {
      return dispatch.apply(first);
    } catch (PermitUnavailable refused) {
      // A dispatcher can decline a read before entering the physical transport.
      if (!first.attempted && refused.getCause() == null) {
        CollectionMetrics.record(
            () -> fetchTimer(FetchOutcome.PERMIT_REFUSED).record(Duration.ZERO));
      }
      throw refused;
    }
  }

  /** A request on this client's route. A permitted redirect produces another unsent request. */
  public final class Attempt {
    private final HttpUriRequestBase request;
    private final HttpClientContext context = HttpClientContext.create();
    private final Operation operation;
    private boolean attempted;

    private Attempt(HttpUriRequestBase request, Operation operation) {
      this.request = request;
      this.operation = operation;
      context.setAttribute(Operation.class.getName(), operation);
      request.setHeader("Cache-Control", "no-store");
      if (operation != Operation.EXPORT) {
        pageHeaders.forEach(request::setHeader);
      }
    }

    public String operation() {
      return operation.tag;
    }

    public URI url() {
      try {
        return request.getUri();
      } catch (URISyntaxException invalid) {
        throw new IllegalArgumentException("Invalid provider URL", invalid);
      }
    }

    /** Absent on a pre-send failure, including a refused proxy tunnel. */
    public @Nullable Instant startedAt() {
      return (Instant) context.getAttribute(ProviderConnection.EXCHANGE_STARTED);
    }

    /** Resolve and validate the native destination without following it or replaying a form. */
    public @Nullable Attempt redirect(HttpResponse response) {
      DefaultRedirectStrategy strategy = DefaultRedirectStrategy.INSTANCE;
      try {
        if (!strategy.isRedirected(request, response, context)) {
          return null;
        }
        URI destination = strategy.getLocationURI(request, response, context);
        requireOrigin(destination, origins);
        if (destination.equals(url())) {
          return null;
        }
        if (request instanceof HttpPost
            && (response.getCode() == 307 || response.getCode() == 308)) {
          return null;
        }
        return new Attempt(new HttpGet(destination), operation);
      } catch (HttpException | IllegalArgumentException invalid) {
        return null;
      }
    }

    /** Ordinary clients delegate retries and redirects to Apache. */
    public ProviderResponse read() {
      attempted = true;
      return measure(context, () -> receive(response -> false));
    }

    /**
     * Execute one exchange with an overall deadline including connection and decoded body. The
     * native call and its cancellation must both finish before the caller releases the turn. Return
     * no content if the reader identified a permissible redirect at the headers.
     */
    public @Nullable ProviderResponse send(Duration limit, Predicate<HttpResponse> redirect) {
      attempted = true;
      return measure(context, () -> boundedExchange(limit, redirect));
    }

    private @Nullable ProviderResponse boundedExchange(
        Duration limit, Predicate<HttpResponse> redirect) {
      try (ScheduledExecutorService timer =
          Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory())) {
        long timeout = limit.toNanos();
        long started = System.nanoTime();
        ScheduledFuture<Boolean> stop =
            timer.schedule(request::cancel, timeout, TimeUnit.NANOSECONDS);
        IOException aborted = null;
        try {
          ProviderResponse result = receive(redirect);
          if (System.nanoTime() - started < timeout) {
            return result;
          }
        } catch (UncheckedIOException failure) {
          if (System.nanoTime() - started < timeout) {
            throw failure;
          }
          // Apache reports either an aborted request or a closed socket depending on the phase.
          aborted = failure.getCause();
        } finally {
          stop.cancel(false);
        }
        SocketTimeoutException expired = new SocketTimeoutException("Provider exchange timed out");
        expired.initCause(aborted);
        throw new UncheckedIOException(expired);
      }
    }

    private @Nullable ProviderResponse receive(Predicate<HttpResponse> redirect) {
      return execute(
          request,
          context,
          response -> {
            if (redirect.test(response)) {
              request.cancel();
              return null;
            }
            byte[] body =
                boundedBody(
                    request, response, isSuccessful(response), operation != Operation.EXPORT);
            RedirectLocations redirects = context.getRedirectLocations();
            URI actual =
                redirects == null || redirects.size() == 0
                    ? url()
                    : redirects.get(redirects.size() - 1);
            return new ProviderResponse(body, actual);
          });
    }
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

  private <T> T execute(
      HttpUriRequestBase request, HttpClientContext context, HttpClientResponseHandler<T> read) {
    try {
      return http.execute(request, context, read);
    } catch (IOException failure) {
      throw new UncheckedIOException("Provider read failed", failure);
    }
  }

  /** Includes transport and body consumption, excluding the subsequent backend report. */
  private <T> T measure(HttpClientContext context, Supplier<T> read) {
    Timer.Sample sample = Timer.start(meters);
    FetchOutcome outcome = FetchOutcome.FAILED;
    try {
      T result = read.get();
      // A separately authorized redirect is an exchange, not a second completed read.
      outcome = result == null ? null : FetchOutcome.SUCCESS;
      return result;
    } catch (PermitUnavailable refused) {
      outcome = FetchOutcome.PERMIT_REFUSED;
      if (context.getAttribute(ProviderConnection.EXCHANGE_STARTED) != null) {
        throw new PermitUnavailable(refused, true);
      }
      throw refused;
    } catch (CancellationException stopped) {
      outcome = FetchOutcome.CANCELLED;
      throw stopped;
    } catch (UncheckedIOException failure) {
      outcome =
          failure.getCause() instanceof HttpResponseException
              ? FetchOutcome.HTTP_ERROR
              : FetchOutcome.IO_ERROR;
      throw failure;
    } finally {
      if (outcome != null) {
        FetchOutcome recorded = outcome;
        CollectionMetrics.record(() -> sample.stop(fetchTimer(recorded)));
      }
    }
  }

  private Timer fetchTimer(FetchOutcome outcome) {
    return Timer.builder("collection.provider.fetch.duration")
        .description("Provider transport duration excluding separately authorized redirects")
        .tags("provider", provider, "outcome", outcome.tag)
        .register(meters);
  }

  private boolean isSuccessful(ClassicHttpResponse response) {
    return StatusClass.from(response.getCode()) == StatusClass.SUCCESSFUL;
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
    if (type != null) {
      String normalized = type.toLowerCase(Locale.ROOT);
      if (normalized.startsWith("application/pdf")
          || (page && normalized.startsWith("application/octet-stream"))) {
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
