package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.service.FreezeCollectionTargets.Candidate;
import com.blockout.backend.collection.application.service.FreezeCollectionTargets.Passage;
import com.blockout.backend.generated.ingestion.model.CollectionSourceScopeEnum;
import java.net.URI;

/** Preserve the exact binding and individual reference for each authorized role. */
final class FfvbCollectionPolicy extends CompetitionPolicy {
  static final FfvbCollectionPolicy INSTANCE = new FfvbCollectionPolicy();
  static final URI UNSUPPORTED_CALENDAR_FORMAT =
      URI.create("urn:blockout:acquisition:ffvb-unsupported-calendar-format");

  @Override
  CollectionSourceScopeEnum sourceScope(CollectionSourceScopeEnum proposed) {
    return proposed;
  }

  /** Manual and historical scopes are explicit. Periodic choices belong to the collector. */
  @Override
  void select(Passage passage) {
    passage.pools(
        references ->
            passage.retain(
                passage.candidates(references).stream().map(Candidate::target).toList()));
  }
}
