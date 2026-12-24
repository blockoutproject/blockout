package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.port.ProviderAccessStore;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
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
}
