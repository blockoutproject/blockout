package com.blockout.collector.config;

import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.CompetitionSource;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.acquisition.ffvb.FfvbRequestBudget;
import com.blockout.collector.acquisition.ffvb.FfvbSourceDiscovery;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderConnection;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.acquisition.lnv.LnvSourceDiscovery;
import com.blockout.collector.config.AcquisitionProperties.PermitSettings;
import com.blockout.collector.generated.ingestion.ApiClient;
import com.blockout.collector.generated.ingestion.api.CollectionApi;
import com.blockout.collector.generated.ingestion.api.CollectionExchangesApi;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.generated.ingestion.api.SportingApi;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.ChainElement;
import org.apache.hc.client5.http.impl.DefaultHttpRequestRetryStrategy;
import org.apache.hc.client5.http.impl.DefaultRedirectStrategy;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.HttpStatus;
import org.apache.hc.core5.http.Method;
import org.apache.hc.core5.http.impl.io.HttpRequestExecutor;
import org.apache.hc.core5.http.io.HttpClientConnection;
import org.apache.hc.core5.http.io.HttpResponseInformationCallback;
import org.apache.hc.core5.http.message.BasicHeader;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.StringUtils;

/** Native, independent provider budgets shared across seasons and acquisition families. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({
  AcquisitionProperties.class,
  SportsUserAgentProperties.class,
  FfvbLimits.class
})
@RequiredArgsConstructor
public class AcquisitionConfiguration {
  private static final String PROVIDER_CONNECTION = "provider-connection";
  // Only 429 uses this fallback. All other retries retain the native one-second interval.
  private static final DefaultHttpRequestRetryStrategy FFVB_RETRY_AFTER =
      new DefaultHttpRequestRetryStrategy(2, TimeValue.ofMinutes(1));

  private static final List<Header> UTC_PAGE_HEADERS =
      List.of(new BasicHeader("Cookie", "timezoneoffset=0"));

  private final MeterRegistry meters;
  private final SportsUserAgentProperties userAgents;

  /** One explicit routing table in contract order for discovery, admission evidence and reads. */
  @Bean
  public static Map<CollectionProviderEnum, CompetitionSource> competitionSources(
      @Nullable FfvbSourceDiscovery ffvb, @Nullable LnvSourceDiscovery lnv) {
    Map<CollectionProviderEnum, CompetitionSource> providers =
        new EnumMap<>(CollectionProviderEnum.class);
    if (ffvb != null) {
      providers.put(CollectionProviderEnum.FFVB, ffvb);
    }
    if (lnv != null) {
      providers.put(CollectionProviderEnum.LNV, lnv);
    }
    return Collections.unmodifiableMap(providers);
  }

  /**
   * Schedules both sports providers' discovery, competition and current work independently with
   * native shutdown.
   *
   * @param clock application clock, also used by source observation
   * @return managed timer with one thread per callback so a slow provider holds only its own tick
   */
  @Bean
  ThreadPoolTaskScheduler acquisitionTimer(Clock clock) {
    ThreadPoolTaskScheduler timer = new ThreadPoolTaskScheduler();
    timer.setPoolSize(4);
    timer.setClock(clock);
    timer.setThreadNamePrefix("acquisition-tick-");
    return timer;
  }

  /**
   * Bounds synchronous passage callers independently from native connections, without a catch-up
   * queue.
   *
   * @param properties existing conservative per-provider concurrency budget
   * @return managed executor; saturation refuses work before backend admission
   */
  @Bean
  ThreadPoolTaskExecutor acquisitionExecutor(AcquisitionProperties properties) {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    int capacity = properties.ordinaryConcurrency() * 2;
    executor.setCorePoolSize(capacity);
    executor.setMaxPoolSize(capacity);
    executor.setQueueCapacity(0);
    executor.setThreadNamePrefix("acquisition-passage-");
    return executor;
  }

  /**
   * Shares the native authenticated transport for qualified source proposals.
   *
   * @param client existing generated transport
   * @return generated source discovery operations
   */
  @Bean
  CollectionApi collectionApi(ApiClient client) {
    return new CollectionApi(client);
  }

  @Bean
  CollectionExchangesApi collectionExchangesApi(ApiClient client) {
    return new CollectionExchangesApi(client);
  }

  /**
   * Shares the authenticated native transport with sporting observations.
   *
   * @param client native authenticated ingestion transport
   * @return generated sporting client
   */
  @Bean
  SportingApi sportingApi(ApiClient client) {
    return new SportingApi(client);
  }

  /**
   * Supplies observation timestamps independently from logical read order.
   *
   * @return host clock used only for actual observation/completion timestamps
   */
  @Bean
  Clock acquisitionClock() {
    return Clock.systemUTC();
  }

  /**
   * Uses the existing authenticated ingestion transport for collector operations.
   *
   * @param client existing generated and authenticated ingestion transport
   * @return generated collector operations, with no additional HTTP stack
   */
  @Bean
  CollectorOperationsApi collectorOperationsApi(ApiClient client) {
    return new CollectorOperationsApi(client);
  }

  /** Share the same physical start budget between passage dispatch and the transport. */
  @Bean
  @ConditionalOnBooleanProperty("blockout.acquisition.ffvb-enabled")
  FfvbRequestBudget ffvbRequestBudget(
      AcquisitionProperties properties, FfvbLimits limits, Clock clock) {
    return new FfvbRequestBudget(properties, limits, clock, meters);
  }

  /** One transport for FFVB discovery, club sheets and competition reads across all seasons. */
  @Bean
  @ConditionalOnBooleanProperty("blockout.acquisition.ffvb-enabled")
  public ProviderHttpClient ffvbProviderClient(
      AcquisitionProperties properties, CollectorLifecycle lifecycle, FfvbRequestBudget budget) {
    return client(
        "ffvb",
        lifecycle,
        properties,
        properties.ffvbOrigins(),
        null,
        budget,
        properties.ffvbProxy(),
        userAgents.ffvb(),
        List.of());
  }

  /**
   * Shares LNV transport across its sporting pages and document indexes.
   *
   * @param properties validated acquisition limits
   * @return context-owned LNV client
   */
  @Bean
  @ConditionalOnBooleanProperty("blockout.acquisition.lnv-enabled")
  public ProviderHttpClient lnvProviderClient(
      AcquisitionProperties properties, CollectorLifecycle lifecycle) {
    return client(
        "lnv",
        lifecycle,
        properties,
        properties.lnvOrigins(),
        properties.lnvBudget(),
        null,
        properties.lnvProxy(),
        userAgents.lnv(),
        UTC_PAGE_HEADERS);
  }

  /** Isolates municipal requests from sporting-provider capacity. */
  @Bean
  @ConditionalOnBooleanProperty("blockout.acquisition.ign-enabled")
  public ProviderHttpClient ignProviderClient(
      AcquisitionProperties properties, CollectorLifecycle lifecycle) {
    return client(
        "ign",
        lifecycle,
        properties,
        properties.ignOrigins(),
        properties.ignBudget(),
        null,
        properties.ignProxy(),
        null,
        List.of());
  }

  private HttpClientBuilder providerClientBuilder(
      String provider,
      @Nullable String proxy,
      @Nullable String userAgent,
      @Nullable FfvbRequestBudget ffvb) {
    HttpClientBuilder builder =
        HttpClients.custom()
            .setRetryStrategy(
                new DefaultHttpRequestRetryStrategy(2, TimeValue.ofSeconds(1)) {
                  @Override
                  public boolean retryRequest(
                      HttpResponse response, int count, HttpContext context) {
                    return super.retryRequest(response, count, context)
                        && (ffvb == null
                            || response.getCode() != HttpStatus.SC_TOO_MANY_REQUESTS
                            || ffvb.canRetry());
                  }
                })
            .addExecInterceptorBefore(
                ChainElement.CONNECT.name(),
                PROVIDER_CONNECTION,
                new ProviderConnection(provider, meters));
    if (StringUtils.hasLength(userAgent)) {
      builder.setUserAgent(userAgent);
    }
    if (StringUtils.hasLength(proxy)) {
      builder
          .setProxy(HttpHost.create(URI.create(proxy)))
          .setRequestExecutor(new ProxyRequestExecutor());
    }
    return builder;
  }

  /**
   * Stops Apache from draining a refused tunnel's body before ProviderConnection sees its status.
   */
  private static final class ProxyRequestExecutor extends HttpRequestExecutor {
    @Override
    public ClassicHttpResponse execute(
        ClassicHttpRequest request,
        HttpClientConnection connection,
        HttpResponseInformationCallback information,
        HttpContext context)
        throws IOException, HttpException {
      ClassicHttpResponse response = super.execute(request, connection, information, context);
      if (Method.CONNECT.isSame(request.getMethod())
          && response.getCode() != HttpStatus.SC_OK
          && response.getEntity() != null) {
        connection.close(CloseMode.IMMEDIATE);
        response.setEntity(null);
      }
      return response;
    }
  }

  /** Each client owns a pool and a budget even when two providers share a proxy. */
  private ProviderHttpClient client(
      String name,
      CollectorLifecycle lifecycle,
      AcquisitionProperties properties,
      List<String> allowedOrigins,
      @Nullable PermitSettings override,
      @Nullable FfvbRequestBudget ffvb,
      @Nullable String proxy,
      @Nullable String userAgent,
      List<Header> pageHeaders) {
    HttpClientBuilder builder = providerClientBuilder(name, proxy, userAgent, ffvb);
    int connections = ffvb == null ? properties.ordinaryConcurrency() : ffvb.concurrency();
    Runnable permit;
    if (ffvb == null) {
      PermitSettings settings = properties.resolvePermitSettings(override);
      RateLimiter limiter =
          RateLimiter.of(
              name,
              RateLimiterConfig.custom()
                  .limitForPeriod(properties.permitsPerPeriod())
                  .limitRefreshPeriod(settings.refreshPeriod())
                  .timeoutDuration(settings.permitTimeout())
                  .build());
      permit = () -> awaitPermit(limiter, lifecycle);
    } else {
      builder.addExecInterceptorBefore(
          PROVIDER_CONNECTION,
          "ffvb-reservation",
          (request, scope, chain) -> {
            lifecycle.requireActive();
            ffvb.beforeConnect(
                request.getRequestUri(), ProviderHttpClient.operation(scope.clientContext));
            try {
              return chain.proceed(request, scope);
            } finally {
              ffvb.release();
            }
          });
      permit = () -> ffvb.beforeStart(lifecycle::requireActive);
    }
    Set<HttpHost> origins =
        allowedOrigins.stream()
            .map(URI::create)
            .map(HttpHost::create)
            .collect(Collectors.toUnmodifiableSet());
    CloseableHttpClient http =
        builder
            .disableCookieManagement()
            .setConnectionManager(
                PoolingHttpClientConnectionManagerBuilder.create()
                    .setMaxConnTotal(connections)
                    .setMaxConnPerRoute(connections)
                    .setDefaultConnectionConfig(
                        ConnectionConfig.custom()
                            .setConnectTimeout(Timeout.of(properties.timeout()))
                            .setSocketTimeout(Timeout.of(properties.timeout()))
                            .build())
                    .build())
            .setDefaultRequestConfig(
                RequestConfig.custom()
                    .setConnectionRequestTimeout(Timeout.of(properties.timeout()))
                    .setResponseTimeout(Timeout.of(properties.timeout()))
                    .setRedirectsEnabled(properties.maxRedirects() > 0)
                    .setMaxRedirects(properties.maxRedirects())
                    .build())
            .setRedirectStrategy(
                new DefaultRedirectStrategy() {
                  /** Checks the native resolved location before Apache follows it. */
                  @Override
                  public URI getLocationURI(
                      HttpRequest request, HttpResponse response, HttpContext context)
                      throws HttpException {
                    URI destination = super.getLocationURI(request, response, context);
                    ProviderHttpClient.requireOrigin(destination, origins);
                    return destination;
                  }
                })
            .addExecInterceptorBefore(
                ChainElement.MAIN_TRANSPORT.name(),
                "provider-exchange",
                (request, scope, chain) -> {
                  permit.run();
                  ProviderConnection.transportStarted(scope);
                  // This runs once per permitted transport exchange, including retries and
                  // redirects, before the logical response reaches the caller.
                  String status = "no_response";
                  try {
                    ClassicHttpResponse response = chain.proceed(request, scope);
                    status = ProviderConnection.status(response);
                    if (ffvb != null && response.getCode() == HttpStatus.SC_TOO_MANY_REQUESTS) {
                      // Pause at header receipt even on the last attempt or a later body failure.
                      ffvb.pause(
                          FFVB_RETRY_AFTER
                              .getRetryInterval(response, 1, scope.clientContext)
                              .toDuration());
                    }
                    return response;
                  } finally {
                    if (!ProviderConnection.proxyChallenge(scope, status)) {
                      meters
                          .counter(
                              "collection.provider.exchange",
                              "provider",
                              name,
                              "operation",
                              ProviderHttpClient.operation(scope.clientContext),
                              "method",
                              request.getMethod(),
                              "status",
                              status)
                          .increment();
                    }
                  }
                })
            .build();
    return new ProviderHttpClient(
        http, origins, properties.maxResponseBytes(), pageHeaders, name, meters);
  }

  /** Supersession or cancellation takes precedence over a local permit refusal. */
  private static void awaitPermit(RateLimiter limiter, CollectorLifecycle lifecycle) {
    try {
      RateLimiter.waitForPermission(limiter);
    } catch (RequestNotPermitted refused) {
      throw new PermitUnavailable(refused);
    } finally {
      lifecycle.requireActive();
    }
  }
}
