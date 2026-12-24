package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.port.ProviderAccessStore;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaProviderAccessStore implements ProviderAccessStore {
  private final EntityManager entities;
  private final CollectionPersistenceMapper mapper;

  @Override
  public State read(CollectionProviderEnum provider) {
    return current(provider, LockModeType.NONE);
  }

  @Override
  public State lock(CollectionProviderEnum provider) {
    return current(provider, LockModeType.PESSIMISTIC_WRITE);
  }

  @Override
  public void update(State state) {
    mapper.update(state, entities.getReference(ProviderAccessEntity.class, state.provider()));
  }

  private State current(CollectionProviderEnum provider, LockModeType mode) {
    ProviderAccessEntity entity = entities.find(ProviderAccessEntity.class, provider, mode);
    if (entity == null) {
      throw CollectionConflictException.invalidContext();
    }
    return mapper.toView(entity);
  }
}
