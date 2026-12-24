package com.blockout.backend.collection.application.port;

import com.blockout.backend.collection.application.model.CollectionExchange.ScopeFailure;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.Builder;

/** One durable restriction and at most one exchange across all families using a provider. */
public interface ProviderAccessStore {
  enum Hold {
    TEMPORARY,
    REVIEW
  }

  @Builder(toBuilder = true)
  record State(
      CollectionProviderEnum provider,
      UUID reservationId,
      UUID incarnationId,
      Instant reservedAt,
      UUID validationCycleId,
      Instant nextStart,
      long starts,
      int consecutiveFailures,
      Hold hold,
      Instant retryAfter,
      boolean probe) {}

  State read(CollectionProviderEnum provider);

  List<ScopeFailure> scopeFailures(CollectionProviderEnum provider);

  void recordFailure(CollectionProviderEnum provider, UUID scopeKey, Instant failedAt);

  void clearFailure(CollectionProviderEnum provider, UUID scopeKey);

  /**
   * Lock after the collector runtime and before any control or cycle. Missing state denies access.
   */
  State lock(CollectionProviderEnum provider);

  void update(State state);
}
