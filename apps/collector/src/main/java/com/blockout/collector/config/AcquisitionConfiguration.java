package com.blockout.collector.config;

import com.blockout.collector.acquisition.application.FfvbPassageActivity;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.generated.ingestion.ApiClient;
import com.blockout.collector.generated.ingestion.api.CollectionApi;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.generated.ingestion.api.SportingApi;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.ChainElement;
import org.apache.hc.client5.http.impl.DefaultHttpRequestRetryStrategy;
import org.apache.hc.client5.http.impl.DefaultRedirectStrategy;
import org.apache.hc.client5.http.impl.cache.CacheConfig;
import org.apache.hc.client5.http.impl.cache.CachingHttpClients;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.message.BasicHeader;
import org.apache.hc.core5.http.message.StatusLine.StatusClass;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Native, independent FFVB/LNV/IGN budgets shared across seasons and acquisition families. */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class AcquisitionConfiguration {
  private final MeterRegistry meters;

  /**
   * Schedules discovery, competition and current-work ticks independently with native shutdown.
   *
   * @param clock application clock, also used by source observation
   * @return managed three-thread timer; each lenient trigger skips its own overruns
   */
  @Bean
  ThreadPoolTaskScheduler acquisitionTimer(Clock clock) {
    ThreadPoolTaskScheduler timer = new ThreadPoolTaskScheduler();
    timer.setPoolSize(3);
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
    int capacity = properties.ordinaryConcurrency() * 3;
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

  /**
   * Shares the authenticated native transport with the seven sporting operations.
   *
   * @param client native authenticated ingestion transport
   * @return generated seven-operation sporting client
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

  /**
   * Shares FFVB transport across competition and club reads.
   *
   * @param properties validated acquisition limits
   * @param activity fast periodic passages across seasons
   * @return context-owned FFVB client
   */
  @Bean
  public ProviderHttpClient ffvbProviderClient(
      AcquisitionProperties properties, FfvbPassageActivity activity) {
    Gauge.builder("collection.ffvb.peak.active", activity, value -> value.isFast() ? 1 : 0)
        .description("Whether the shared FFVB peak budget is active")
        .register(meters);
    RateLimiter quiet = limiter("ffvb-quiet", properties, properties.ordinaryRefreshPeriod());
    HttpClientBuilder builder =
        HttpClients.custom()
            .addExecInterceptorBefore(
                ChainElement.CONNECT.name(),
                "ffvb-quiet-budget",
                (request, scope, chain) -> {
                  // Wait before leasing a connection so quiet work leaves room for fast passages.
                  if (!activity.isFast()) {
                    RateLimiter.waitForPermission(quiet);
                  }
                  return chain.proceed(request, scope);
                });
    return client(
        "ffvb",
        properties.ffvbOrigins(),
        properties,
        properties.ffvbPeakRefreshPeriod(),
        properties.ffvbConnectionLimit(),
        builder,
        List.of(new BasicHeader("Cookie", "timezoneoffset=0")));
  }

  /**
   * Shares LNV transport across its official page and image origins.
   *
   * @param properties validated acquisition limits
   * @return context-owned LNV client
   */
  @Bean
  public ProviderHttpClient lnvProviderClient(AcquisitionProperties properties) {
    HttpClientBuilder builder =
        CachingHttpClients.custom()
            .setCacheConfig(
                CacheConfig.custom()
                    .setMaxCacheEntries(128)
                    .setMaxObjectSize(Math.min(properties.maxResponseBytes(), 5L * 1024 * 1024))
                    .setHeuristicCachingEnabled(false)
                    .setAsynchronousWorkers(0)
                    .setStaleIfErrorEnabled(false)
                    .build())
            .addResponseInterceptorLast(
                (response, entity, context) ->
                    context.setAttribute(
                        ProviderHttpClient.SUPPLIER_BODY,
                        StatusClass.from(response.getCode()) == StatusClass.SUCCESSFUL));
    return client(
        "lnv",
        properties.lnvOrigins(),
        properties,
        properties.ordinaryRefreshPeriod(),
        properties.ordinaryConcurrency(),
        builder,
        List.of(new BasicHeader("Cookie", "timezoneoffset=0")));
  }

  /**
   * Isolates municipal requests from sporting-provider capacity.
   *
   * @param properties validated acquisition limits
   * @return context-owned IGN client
   */
  @Bean
  public ProviderHttpClient ignProviderClient(AcquisitionProperties properties) {
    return client(
        "ign",
        properties.ignOrigins(),
        properties,
        properties.ordinaryRefreshPeriod(),
        properties.ordinaryConcurrency(),
        HttpClients.custom(),
        List.of());
  }

  /**
   * Wires native bounded connections, finite lease/permit waits and retries; no scheduling or
   * provider call starts here.
   *
   * @param name finite provider budget name
   * @param allowedOrigins configured exact origins including allowed redirect destinations
   * @param properties validated budgets
   * @param refreshPeriod permit refresh period for this provider
   * @param connections shared connection limit for this provider
   * @param builder native client with source-specific cache policy
   * @param pageHeaders source conventions for text pages and their form submissions
   * @return client owning its pooled connections
   */
  private ProviderHttpClient client(
      String name,
      List<String> allowedOrigins,
      AcquisitionProperties properties,
      Duration refreshPeriod,
      int connections,
      HttpClientBuilder builder,
      List<Header> pageHeaders) {
    Set<HttpHost> origins =
        allowedOrigins.stream()
            .map(URI::create)
            .map(HttpHost::create)
            .collect(Collectors.toUnmodifiableSet());
    RateLimiter limiter = limiter(name, properties, refreshPeriod);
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
            .setRetryStrategy(new DefaultHttpRequestRetryStrategy(2, TimeValue.ofSeconds(1)))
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
                  RateLimiter.waitForPermission(limiter);
                  // This runs once per permitted transport exchange, including retries and
                  // redirects, before the logical response reaches the caller.
                  String operation =
                      Boolean.TRUE.equals(
                              scope.clientContext.getAttribute(ProviderHttpClient.CURRENT_ENTRY))
                          ? "current_entry"
                          : "ordinary";
                  String status = "no_response";
                  try {
                    ClassicHttpResponse response = chain.proceed(request, scope);
                    int code = response.getCode();
                    status = code >= 100 && code < 600 ? Integer.toString(code) : "invalid_status";
                    return response;
                  } finally {
                    meters
                        .counter(
                            "collection.provider.exchange",
                            "provider",
                            name,
                            "operation",
                            operation,
                            "method",
                            request.getMethod(),
                            "status",
                            status)
                        .increment();
                  }
                })
            .build();
    return new ProviderHttpClient(
        http, origins, properties.maxResponseBytes(), pageHeaders, name, meters);
  }

  private RateLimiter limiter(String name, AcquisitionProperties properties, Duration period) {
    return RateLimiter.of(
        name,
        RateLimiterConfig.custom()
            .limitForPeriod(properties.permitsPerPeriod())
            .limitRefreshPeriod(period)
            .timeoutDuration(properties.permitTimeout())
            .build());
  }
}
