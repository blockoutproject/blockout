package com.blockout.backend.sporting.application.model;

import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import java.util.UUID;

/**
 * Accepted source content change inside the sporting write transaction. Refreshing attribution or
 * associating an existing row with a local team does not constitute a source change.
 *
 * @param provider owner of the source
 * @param poolId canonical scope of the change
 * @param context cycle and read supplying the changed facts
 * @param kind source content that changed
 */
public record SportingPublicationChange(
    CollectionProviderEnum provider, UUID poolId, MatchObservation.Context context, Kind kind) {
  public enum Kind {
    FINAL_RESULT,
    OFFICIAL_STANDINGS,
    POOL_WITHDRAWN
  }
}
