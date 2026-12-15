package com.blockout.collector.acquisition.infrastructure.backend;

import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Shared classification for generated backend exchanges; this boundary never retries a mutation.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BackendExchange {
  /**
   * Classifies one native credential, HTTP or decoding failure without disclosing its payload.
   * Credential acquisition fails before the business exchange, so that write is known unsent.
   *
   * @param operation single generated exchange
   * @param <T> mapped application result
   * @return accepted result, or classified uncertainty for the application owner
   */
  static <T> T once(Supplier<T> operation) {
    return once(null, null, operation);
  }

  /** Attributes a classified failure before the scheduler loses the original exchange context. */
  static <T> T once(CollectionBackendFailure.Stage stage, UUID cycleId, Supplier<T> operation) {
    try {
      return operation.get();
    } catch (OAuth2AuthorizationException failure) {
      throw new CollectionBackendFailure(
          CollectionBackendFailure.Kind.REJECTED, failure, stage, cycleId);
    } catch (RestClientResponseException failure) {
      CollectionBackendFailure.Kind kind =
          switch (failure.getStatusCode().value()) {
            case 409 -> CollectionBackendFailure.Kind.CONFLICT;
            default ->
                failure.getStatusCode().is5xxServerError()
                    ? CollectionBackendFailure.Kind.UNCONFIRMED
                    : CollectionBackendFailure.Kind.REJECTED;
          };
      throw new CollectionBackendFailure(kind, failure, stage, cycleId);
    } catch (RestClientException failure) {
      throw new CollectionBackendFailure(
          CollectionBackendFailure.Kind.UNCONFIRMED, failure, stage, cycleId);
    }
  }
}
