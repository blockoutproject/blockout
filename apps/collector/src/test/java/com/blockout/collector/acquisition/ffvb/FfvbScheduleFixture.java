package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Fact;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.util.List;
import java.util.UUID;

/** A single synthetic binding. Both roles of one pool share its individual link. */
final class FfvbScheduleFixture {
  private FfvbScheduleFixture() {}

  static Fact.FactBuilder candidate(long scope, CollectionTargetKindEnum kind) {
    Target target =
        Target.builder()
            .scopeId(new UUID(0, scope))
            .sourceBindingId(new UUID(0, 100))
            .kind(kind)
            .url(URI.create("https://example.test/" + scope))
            .build();
    return Fact.builder()
        .target(target)
        .level(CollectionSourceScopeEnum.REGIONAL)
        .hasFixtures(true)
        .pendingStarts(List.of())
        .finalChanges(List.of());
  }
}
