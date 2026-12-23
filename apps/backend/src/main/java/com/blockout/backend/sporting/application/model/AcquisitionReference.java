package com.blockout.backend.sporting.application.model;

import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Qualified seasonal competition reference. FFVB distinguishes a pool without present fixtures from
 * one whose fixtures have no pending start in the admission window. LNV uses its phase or match
 * window end directly.
 */
public record AcquisitionReference(
    UUID scopeId,
    CollectionTargetKindEnum kind,
    PoolKey poolKey,
    String packReference,
    UUID poolId,
    UUID matchId,
    SportingClassification classification,
    String url,
    Instant fastWindowEndsAt,
    CollectionProviderEnum provider,
    String nativeMatchReference,
    Instant missingSetPointsSince,
    boolean hasFixtures,
    List<Instant> pendingStarts) {
  /** Detaches the pool's starts from the projection used by both read purposes. */
  public AcquisitionReference {
    pendingStarts = List.copyOf(pendingStarts);
  }
}
