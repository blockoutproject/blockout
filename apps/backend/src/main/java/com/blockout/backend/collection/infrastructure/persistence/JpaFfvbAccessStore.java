package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.port.FfvbAccessStore;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaFfvbAccessStore implements FfvbAccessStore {
  private final EntityManager entities;
  private final CollectionPersistenceMapper mapper;

  @Override
  public State read() {
    return mapper.toView(current(LockModeType.NONE));
  }

  @Override
  public State lock() {
    return mapper.toView(current(LockModeType.PESSIMISTIC_WRITE));
  }

  @Override
  public void update(State state) {
    mapper.update(state, entities.getReference(FfvbAccessEntity.class, 1));
  }

  private FfvbAccessEntity current(LockModeType mode) {
    FfvbAccessEntity entity = entities.find(FfvbAccessEntity.class, 1, mode);
    if (entity == null) {
      throw CollectionConflictException.invalidContext();
    }
    return entity;
  }
}
