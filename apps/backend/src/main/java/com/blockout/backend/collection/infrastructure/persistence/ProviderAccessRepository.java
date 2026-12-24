package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.collection.application.port.ProviderAccessStore.State;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

interface ProviderAccessRepository
    extends JpaRepository<ProviderAccessEntity, CollectionProviderEnum> {
  /** A snapshot cannot seed the persistence context with a stale entity before a later lock. */
  Optional<State> findByProvider(CollectionProviderEnum provider);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<ProviderAccessEntity> findForUpdateByProvider(CollectionProviderEnum provider);
}
