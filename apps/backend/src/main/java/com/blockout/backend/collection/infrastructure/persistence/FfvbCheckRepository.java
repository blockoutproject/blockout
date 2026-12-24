package com.blockout.backend.collection.infrastructure.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** The collection control lock serializes changes with admission for these pools. */
public interface FfvbCheckRepository extends JpaRepository<FfvbCheckEntity, UUID> {
  @EntityGraph(attributePaths = "finalChanges")
  List<FfvbCheckEntity> findByPoolIdIn(List<UUID> poolIds);
}
