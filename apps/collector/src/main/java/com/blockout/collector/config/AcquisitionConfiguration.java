package com.blockout.collector.config;

import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.CompetitionSource;
import com.blockout.collector.acquisition.ffvb.FfvbPassageActivity;
import com.blockout.collector.acquisition.ffvb.FfvbSourceDiscovery;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.acquisition.infrastructure.provider.SportsConnection;
import com.blockout.collector.acquisition.lnv.LnvSourceDiscovery;
import com.blockout.collector.config.AcquisitionProperties.PermitSettings;
import com.blockout.collector.generated.ingestion.ApiClient;
import com.blockout.collector.generated.ingestion.api.CollectionApi;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.generated.ingestion.api.SportingApi;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import io.micrometer.core.instrument.Gauge;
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
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.StringUtils;

/** Native, independent FFVB/LNV/IGN budgets shared across seasons and acquisition families. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({AcquisitionProperties.class, SportsUserAgentProperties.class})
@RequiredArgsConstructor
public class AcquisitionConfiguration {
  private static final List<Header> UTC_PAGE_HEADERS =
      List.of(new BasicHeader("Cookie", "timezoneoffset=0"));

  private final MeterRegistry meters;
  private final SportsUserAgentProperties userAgents;

  /** One explicit routing table in contract order for discovery, admission evidence and reads. */
  @Bean
  public static Map<CollectionProviderEnum, CompetitionSource> competitionSources(
      FfvbSourceDiscovery ffvb, LnvSourceDiscovery lnv) {
    EnumMap<CollectionProviderEnum, CompetitionSource> sources =
        new EnumMap<>(CollectionProviderEnum.class);
    sources.put(CollectionProviderEnum.FFVB, ffvb);
    sources.put(CollectionProviderEnum.LNV, lnv);
    return Collections.unmodifiableMap(sources);
  }

  /**
   * Schedules both provider entries, competition and current work independently with native
   * shutdown.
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

  /**
   * Shares FFVB transport across competition and club reads.
   *
   * @param properties validated acquisition limits
   * @param activity fast periodic passages across seasons
   * @return context-owned FFVB client
   */
  @Bean
  public ProviderHttpClient ffvbProviderClient(
      AcquisitionProperties properties,
      FfvbPassageActivity activity,
      CollectorLifecycle lifecycle) {
    Gauge.builder("collection.ffvb.peak.active", activity, value -> value.isFast() ? 1 : 0)
        .description("Whether the shared FFVB peak budget is active")
        .register(meters);
    String provider = "ffvb";
    PermitSettings ordinary = properties.resolvePermitSettings(properties.ffvbBudget());
    RateLimiter quiet = limiter("ffvb-quiet", properties, ordinary);
    HttpClientBuilder builder =
        sportsClientBuilder(provider, properties.ffvbProxy(), userAgents.ffvb())
            .addExecInterceptorBefore(
                ChainElement.CONNECT.name(),
                "ffvb-quiet-budget",
                (request, scope, chain) -> {
                  // Wait before leasing a connection so quiet work leaves room for fast passages.
                  if (!activity.isFast()) {
                    awaitPermit(quiet, lifecycle);
                  }
                  return chain.proceed(request, scope);
                });
    return client(
        provider,
        lifecycle,
        properties.ffvbOrigins(),
        properties,
        new PermitSettings(properties.ffvbPeakRefreshPeriod(), ordinary.permitTimeout()),
        properties.ffvbConnectionLimit(),
        builder,
        UTC_PAGE_HEADERS);
  }

  /**
   * Shares LNV transport across its sporting pages and document indexes.
   *
   * @param properties validated acquisition limits
   * @return context-owned LNV client
   */
  @Bean
  public ProviderHttpClient lnvProviderClient(
      AcquisitionProperties properties, CollectorLifecycle lifecycle) {
    String provider = "lnv";
    return client(
        provider,
        lifecycle,
        properties.lnvOrigins(),
        properties,
        properties.resolvePermitSettings(properties.lnvBudget()),
        properties.ordinaryConcurrency(),
        sportsClientBuilder(provider, properties.lnvProxy(), userAgents.lnv()),
        UTC_PAGE_HEADERS);
  }

  private HttpClientBuilder sportsClientBuilder(String provider, String proxy, String userAgent) {
    HttpClientBuilder builder =
        HttpClients.custom()
            .addExecInterceptorBefore(
                ChainElement.CONNECT.name(),
                "sports-connection",
                new SportsConnection(provider, meters));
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

  /** Stops Apache from draining a refused tunnel's body before SportsConnection sees its status. */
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

  /**
   * Isolates municipal requests from sporting-provider capacity.
   *
   * @param properties validated acquisition limits
   * @return context-owned IGN client
   */
  @Bean
  public ProviderHttpClient ignProviderClient(
      AcquisitionProperties properties, CollectorLifecycle lifecycle) {
    return client(
        "ign",
        lifecycle,
        properties.ignOrigins(),
        properties,
        properties.resolvePermitSettings(properties.ignBudget()),
        properties.ordinaryConcurrency(),
        HttpClients.custom(),
        List.of());
  }

  /**
   * Wires native bounded connections, finite lease/permit waits and retries; no scheduling or
   * provider call starts here.
   *
   * @param name finite provider budget name
   * @param lifecycle local authority for each physical exchange after the permit wait
   * @param allowedOrigins configured exact origins including allowed redirect destinations
   * @param properties validated budgets
   * @param permits resolved permit settings for this provider
   * @param connections shared connection limit for this provider
   * @param builder native client with the provider's request policy
   * @param pageHeaders source conventions for text pages and their form submissions
   * @return client owning its pooled connections
   */
  private ProviderHttpClient client(
      String name,
      CollectorLifecycle lifecycle,
      List<String> allowedOrigins,
      AcquisitionProperties properties,
      PermitSettings permits,
      int connections,
      HttpClientBuilder builder,
      List<Header> pageHeaders) {
    Set<HttpHost> origins =
        allowedOrigins.stream()
            .map(URI::create)
            .map(HttpHost::create)
            .collect(Collectors.toUnmodifiableSet());
    RateLimiter limiter = limiter(name, properties, permits);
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
                  awaitPermit(limiter, lifecycle);
                  SportsConnection.transportStarted(scope);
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
                    status = SportsConnection.status(response);
                    return response;
                  } finally {
                    if (!SportsConnection.proxyChallenge(scope, status)) {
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
                  }
                })
            .build();
    return new ProviderHttpClient(
        http, origins, properties.maxResponseBytes(), pageHeaders, name, meters);
  }

  /** Check cancellation after either permit wait, before attributing a refusal or an exchange. */
  private static void awaitPermit(RateLimiter limiter, CollectorLifecycle lifecycle) {
    boolean permitted = limiter.acquirePermission();
    lifecycle.requireActive();
    if (!permitted) {
      throw RequestNotPermitted.createRequestNotPermitted(limiter);
    }
  }

  private RateLimiter limiter(
      String name, AcquisitionProperties properties, PermitSettings permits) {
    return RateLimiter.of(
        name,
        RateLimiterConfig.custom()
            .limitForPeriod(properties.permitsPerPeriod())
            .limitRefreshPeriod(permits.refreshPeriod())
            .timeoutDuration(permits.permitTimeout())
            .build());
  }
}
