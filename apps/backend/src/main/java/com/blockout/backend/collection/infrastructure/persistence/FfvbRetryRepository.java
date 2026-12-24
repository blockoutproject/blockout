package com.blockout.backend.collection.infrastructure.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** The FFVB access lock serializes changes across all controls. */
public interface FfvbRetryRepository extends JpaRepository<FfvbRetryEntity, FfvbRetryEntity.Key> {
  List<FfvbRetryEntity> findByScopeIdIn(List<UUID> scopeIds);
}
