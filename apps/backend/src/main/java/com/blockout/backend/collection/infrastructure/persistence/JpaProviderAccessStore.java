package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionExchange.ScopeFailure;
import com.blockout.backend.collection.application.port.ProviderAccessStore;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaProviderAccessStore implements ProviderAccessStore {
  private final ProviderAccessRepository entries;
  private final CollectionPersistenceMapper mapper;
  private final EntityManager entityManager;

  @Override
  public State read(CollectionProviderEnum provider) {
    return entries
        .findByProvider(provider)
        .orElseThrow(CollectionConflictException::invalidContext);
  }

  @Override
  public State lock(CollectionProviderEnum provider) {
    return mapper.toView(
        entries
            .findForUpdateByProvider(provider)
            .orElseThrow(CollectionConflictException::invalidContext));
  }

  @Override
  public void update(State state) {
    mapper.update(state, entries.getReferenceById(state.provider()));
  }

  @Override
  public List<ScopeFailure> scopeFailures(CollectionProviderEnum provider) {
    return entityManager
        .createQuery(
            """
            SELECT f.scopeKey, f.failures, f.failedAt
            FROM ProviderScopeFailureEntity f
            WHERE f.provider = :provider
            ORDER BY f.scopeKey
            """,
            ScopeFailure.class)
        .setParameter("provider", provider)
        .getResultList();
  }

  @Override
  public void recordFailure(CollectionProviderEnum provider, UUID scopeKey, Instant failedAt) {
    ProviderScopeFailureEntity.Key key = new ProviderScopeFailureEntity.Key(provider, scopeKey);
    ProviderScopeFailureEntity failure = entityManager.find(ProviderScopeFailureEntity.class, key);
    if (failure == null) {
      entityManager.persist(new ProviderScopeFailureEntity(key, failedAt));
    } else {
      failure.recordFailure(failedAt);
    }
  }

  @Override
  public void clearFailure(CollectionProviderEnum provider, UUID scopeKey) {
    ProviderScopeFailureEntity failure =
        entityManager.find(
            ProviderScopeFailureEntity.class,
            new ProviderScopeFailureEntity.Key(provider, scopeKey));
    if (failure != null) {
      entityManager.remove(failure);
    }
  }
}
