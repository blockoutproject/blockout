package com.blockout.collector.ingestion;

import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendClient;
import com.blockout.collector.acquisition.infrastructure.backend.CollectionBackendMapperImpl;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationClient;
import com.blockout.collector.acquisition.infrastructure.backend.SportingObservationMapperImpl;
import com.blockout.collector.generated.ingestion.ApiClient;
import com.blockout.collector.generated.ingestion.api.CollectionApi;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.generated.ingestion.api.SportingApi;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;

/**
 * Actual configured generated transport for controlled HTTP tests; OAuth has its own real suite.
 */
public record IngestionTestClient(ApiClient api, HttpComponentsClientHttpRequestFactory factory)
    implements AutoCloseable {
  /**
   * Creates the production converters, timeout and no-retry transport against a local peer.
   *
   * @param baseUrl controlled listener
   * @return owned native client and connection pool
   */
  public static IngestionTestClient connect(String baseUrl) {
    return connect(baseUrl, (request, body, execution) -> execution.execute(request, body));
  }

  /**
   * Uses the production client configuration with a controlled native interceptor.
   *
   * @param baseUrl controlled listener
   * @param interceptor test authentication, exchange observation or fault injection
   * @return owned generated client and connection pool
   */
  public static IngestionTestClient connect(
      String baseUrl, ClientHttpRequestInterceptor interceptor) {
    return connect(baseUrl, ObservationRegistry.NOOP, interceptor);
  }

  /**
   * Enables the production observation path for suites that verify trace propagation.
   *
   * @param baseUrl controlled listener
   * @param observations suite-owned native observation registry
   * @param interceptor controlled request/response boundary
   * @return owned generated client and connection pool
   */
  public static IngestionTestClient connect(
      String baseUrl, ObservationRegistry observations, ClientHttpRequestInterceptor interceptor) {
    IngestionClientConfiguration configuration = new IngestionClientConfiguration();
    IngestionProperties properties =
        new IngestionProperties(baseUrl, "ingestion-test", Duration.ofSeconds(2));
    HttpComponentsClientHttpRequestFactory factory =
        configuration.ingestionRequestFactory(properties);
    ApiClient client =
        configuration.ingestionApiClient(factory, observations, properties, interceptor);
    client.setBearerToken("harmless-test-token");
    return new IngestionTestClient(client, factory);
  }

  public CollectionBackendClient collectionBackend() {
    return new CollectionBackendClient(
        new CollectorOperationsApi(api), new CollectionApi(api), new CollectionBackendMapperImpl());
  }

  public SportingObservationClient sportingBackend() {
    return new SportingObservationClient(new SportingApi(api), new SportingObservationMapperImpl());
  }

  /** Releases the native pool after each scenario. */
  @Override
  public void close() throws Exception {
    factory.destroy();
  }
}
