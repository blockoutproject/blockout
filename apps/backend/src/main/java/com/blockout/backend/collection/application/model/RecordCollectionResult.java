package com.blockout.backend.collection.application.model;

import com.blockout.backend.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One attributable attempt; absent counts mean unmeasured, independently of its outcome. */
public record RecordCollectionResult(
    UUID scopeId,
    CollectionStageEnum stage,
    CollectionPhaseEnum phase,
    long readOrdinal,
    Instant observedAt,
    CollectionOutcomeEnum outcome,
    URI reasonType,
    String reason,
    Long obtainedCount,
    Long rejectedCount,
    Instant sportingDetailAttemptedAt,
    List<Publication> sharedPublications) {
  /** One catalogue pair and the outcome of an authorized comparison, if performed. */
  public record Publication(
      UUID poolId, URI individualUrl, URI sharedUrl, boolean compared, boolean contradicted) {}

  public RecordCollectionResult {
    sharedPublications = sharedPublications == null ? List.of() : List.copyOf(sharedPublications);
  }

  public RecordCollectionResult(
      UUID scopeId,
      CollectionStageEnum stage,
      CollectionPhaseEnum phase,
      long readOrdinal,
      Instant observedAt,
      CollectionOutcomeEnum outcome,
      URI reasonType,
      String reason,
      Long obtainedCount,
      Long rejectedCount,
      Instant sportingDetailAttemptedAt) {
    this(
        scopeId,
        stage,
        phase,
        readOrdinal,
        observedAt,
        outcome,
        reasonType,
        reason,
        obtainedCount,
        rejectedCount,
        sportingDetailAttemptedAt,
        List.of());
  }

  public RecordCollectionResult(
      UUID scopeId,
      CollectionStageEnum stage,
      CollectionPhaseEnum phase,
      long readOrdinal,
      Instant observedAt,
      CollectionOutcomeEnum outcome,
      URI reasonType,
      String reason,
      Long obtainedCount,
      Long rejectedCount) {
    this(
        scopeId,
        stage,
        phase,
        readOrdinal,
        observedAt,
        outcome,
        reasonType,
        reason,
        obtainedCount,
        rejectedCount,
        null);
  }
}
