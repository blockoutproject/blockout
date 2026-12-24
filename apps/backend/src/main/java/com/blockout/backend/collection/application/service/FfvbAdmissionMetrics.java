package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Bounded demand across all pages of one periodic admission, including reserved roles. */
@RequiredArgsConstructor
@Slf4j
final class FfvbAdmissionMetrics {
  private final MeterRegistry meters;
  private final Instant now;
  private final Map<String, Source> bindings;
  private final Map<Bucket, Demand> demand = new HashMap<>();
  private final Map<CollectionSourceScopeEnum, Integer> unresolved = new HashMap<>();
  private final Map<Tags, Timer> ages = new HashMap<>();
  private final Map<Tags, Integer> missing = new HashMap<>();
  private boolean unavailable;

  /** Sample every eligible role, including successful reads that are not due again yet. */
  void acquisition(Target target) {
    if (unavailable) {
      return;
    }
    Tags tags = roleTags(bindings.get(target.organizerReference()).scope(), target.kind());
    Instant success = target.lastSuccessAt();
    if (success == null || success.isAfter(now)) {
      missing.merge(tags, 1, Integer::sum);
      return;
    }
    try {
      ages.computeIfAbsent(tags, key -> meters.timer("collection.ffvb.acquisition.age", key))
          .record(Duration.between(success, now));
    } catch (RuntimeException failure) {
      unavailable(failure);
    }
  }

  void unresolved(Target table) {
    unresolved.merge(bindings.get(table.organizerReference()).scope(), 1, Integer::sum);
  }

  void due(Target target, boolean free, Instant deadline) {
    CollectionSourceScopeEnum level = bindings.get(target.organizerReference()).scope();
    Bucket bucket = new Bucket(level, target.kind(), free);
    Demand roles = demand.computeIfAbsent(bucket, ignored -> new Demand());
    roles.count++;
    if (roles.oldest == null || deadline.isBefore(roles.oldest)) {
      roles.oldest = deadline;
    }
  }

  /** Report zero demand for evaluated levels only. A delay requires an actual due role. */
  void record() {
    if (unavailable) {
      return;
    }
    try {
      for (CollectionSourceScopeEnum level :
          bindings.values().stream().map(Source::scope).distinct().toList()) {
        meters
            .summary(
                "collection.ffvb.standings.unresolved",
                "level",
                level == null ? "unknown" : level.getValue())
            .record(unresolved.getOrDefault(level, 0));
        for (CollectionTargetKindEnum role :
            List.of(CollectionTargetKindEnum.CALENDAR, CollectionTargetKindEnum.STANDINGS)) {
          Tags tags = roleTags(level, role);
          meters
              .summary("collection.ffvb.acquisition.missing", tags)
              .record(missing.getOrDefault(tags, 0));
          record(new Bucket(level, role, true));
          record(new Bucket(level, role, false));
        }
      }
    } catch (RuntimeException failure) {
      unavailable(failure);
    }
  }

  private void unavailable(RuntimeException failure) {
    unavailable = true;
    log.atWarn()
        .addKeyValue("operation", "ffvb_admission_demand")
        .addKeyValue("outcome", "unavailable")
        .addKeyValue("error.type", failure.getClass().getName())
        .log("FFVB admission demand is unavailable");
  }

  private static Tags roleTags(CollectionSourceScopeEnum level, CollectionTargetKindEnum role) {
    return Tags.of("level", level == null ? "unknown" : level.getValue(), "role", role.getValue());
  }

  private void record(Bucket bucket) {
    Tags tags =
        roleTags(bucket.level(), bucket.role())
            .and("outcome", bucket.free() ? "available" : "reserved");
    Demand roles = demand.get(bucket);
    meters.summary("collection.ffvb.admission.due", tags).record(roles == null ? 0 : roles.count);
    if (roles != null) {
      meters
          .timer("collection.ffvb.admission.oldest.delay", tags)
          .record(Duration.between(roles.oldest, now));
    }
  }

  private record Bucket(
      CollectionSourceScopeEnum level, CollectionTargetKindEnum role, boolean free) {}

  private static final class Demand {
    private int count;
    private Instant oldest;
  }
}
