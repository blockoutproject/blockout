package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.service.FfvbCollectionPolicy.Role;
import com.blockout.backend.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** One demand sample per evaluated level and role across all seasons and pages. */
@RequiredArgsConstructor
@Slf4j
final class FfvbAdmissionMetrics {
  private final MeterRegistry meters;
  private final Instant now;
  private final Set<CollectionSourceScopeEnum> levels = new HashSet<>();
  private final Set<Role> evaluated = new HashSet<>();
  private Map<String, Source> bindings;
  private final Map<Bucket, Demand> demand = new HashMap<>();
  private final Map<CollectionSourceScopeEnum, Integer> unresolved = new HashMap<>();
  private final Map<Tags, List<Instant>> ages = new HashMap<>();
  private final Map<Tags, Integer> missing = new HashMap<>();

  /** Organizer codes are scoped to one season. Aggregate their levels across the evaluation. */
  void sources(Map<String, Source> current) {
    bindings = current;
    current.values().forEach(source -> levels.add(source.scope()));
  }

  /** Sample every eligible role, including successful reads that are not due again yet. */
  void acquisition(Target target) {
    evaluated.add(new Role(target));
    Tags tags = roleTags(bindings.get(target.organizerReference()).scope(), target.kind());
    Instant success = target.lastSuccessAt();
    if (success == null || success.isAfter(now)) {
      missing.merge(tags, 1, Integer::sum);
      return;
    }
    ages.computeIfAbsent(tags, ignored -> new ArrayList<>()).add(success);
  }

  void unresolved(Target table) {
    unresolved.merge(bindings.get(table.organizerReference()).scope(), 1, Integer::sum);
  }

  /** Count only evaluated sporting roles after retry eligibility has been projected. */
  void due(FfvbCollectionPolicy.Demand need) {
    Target target = need.target();
    if (!evaluated.remove(new Role(target))) {
      return;
    }
    Instant deadline = need.earliest().at();
    if (deadline.isAfter(now)) {
      return;
    }
    CollectionSourceScopeEnum level = bindings.get(target.organizerReference()).scope();
    Availability outcome;
    if (need.committed()) {
      outcome = Availability.RESERVED;
    } else {
      outcome = need.available(now) ? Availability.AVAILABLE : Availability.DELAYED;
    }
    Bucket bucket = new Bucket(level, target.kind(), outcome);
    Demand roles = demand.computeIfAbsent(bucket, ignored -> new Demand());
    roles.count++;
    if (roles.oldest == null || deadline.isBefore(roles.oldest)) {
      roles.oldest = deadline;
    }
  }

  /** Report zero demand for evaluated levels only. A delay requires an actual due role. */
  void record() {
    try {
      for (Map.Entry<Tags, List<Instant>> bucket : ages.entrySet()) {
        Timer age = meters.timer("collection.ffvb.acquisition.age", bucket.getKey());
        bucket.getValue().forEach(time -> age.record(Duration.between(time, now)));
      }
      for (CollectionSourceScopeEnum level : levels) {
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
          for (Availability outcome : Availability.values()) {
            record(new Bucket(level, role, outcome));
          }
        }
      }
    } catch (RuntimeException failure) {
      log.atWarn()
          .addKeyValue("operation", "ffvb_admission_demand")
          .addKeyValue("outcome", "unavailable")
          .addKeyValue("error.type", failure.getClass().getName())
          .log("FFVB admission demand is unavailable");
    }
  }

  private static Tags roleTags(CollectionSourceScopeEnum level, CollectionTargetKindEnum role) {
    return Tags.of("level", level == null ? "unknown" : level.getValue(), "role", role.getValue());
  }

  private void record(Bucket bucket) {
    Tags tags =
        roleTags(bucket.level(), bucket.role())
            .and("outcome", bucket.availability().name().toLowerCase(Locale.ROOT));
    Demand roles = demand.get(bucket);
    meters.summary("collection.ffvb.admission.due", tags).record(roles == null ? 0 : roles.count);
    if (roles != null) {
      meters
          .timer("collection.ffvb.admission.oldest.delay", tags)
          .record(Duration.between(roles.oldest, now));
    }
  }

  private enum Availability {
    AVAILABLE,
    RESERVED,
    DELAYED
  }

  private record Bucket(
      CollectionSourceScopeEnum level, CollectionTargetKindEnum role, Availability availability) {}

  private static final class Demand {
    private int count;
    private Instant oldest;
  }
}
