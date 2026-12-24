package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.ffvb.FfvbRead.Priority;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Choose again after every physical response, including redirects and required exports. */
final class FfvbSelection {
  private record Retry(int failures, Instant after) {}

  private final Map<String, Retry> retries = new HashMap<>();

  @Nullable FfvbRead next(List<FfvbRead> choices, Instant now, long starts) {
    boolean fifth = starts % 5 == 4;
    // A catalogue may lead back to a division already waiting for its export.
    Set<URI> awaiting = new HashSet<>();
    for (FfvbRead visit : choices) {
      if (visit.supplement != null
          && visit.group.needs().stream()
              .anyMatch(need -> need.target().kind() == CollectionTargetKindEnum.CALENDAR)) {
        awaiting.add(FfvbPage.complete(URI.create(visit.group.reference())));
      }
    }
    FfvbRead best = null;
    Priority priority = null;
    for (FfvbRead visit : choices) {
      if (visit.traversal != null && awaiting.contains(visit.traversal.url())) {
        continue;
      }
      Retry retry = retries.get(visit.key());
      if (retry != null && now.isBefore(retry.after())) {
        continue;
      }
      Priority candidate = visit.priority(now, fifth);
      if (priority == null || candidate.precedes(priority, fifth)) {
        best = visit;
        priority = candidate;
      }
    }
    return best;
  }

  /** A known retry can become ready before the next idle poll. */
  Instant wake(List<FfvbRead> choices, Instant now, Instant poll) {
    for (FfvbRead visit : choices) {
      Retry retry = retries.get(visit.key());
      if (retry != null && retry.after().isAfter(now) && retry.after().isBefore(poll)) {
        poll = retry.after();
      }
    }
    return poll;
  }

  void failed(String key, Instant now) {
    Retry previous = retries.get(key);
    int failures = previous == null ? 1 : Math.min(3, previous.failures() + 1);
    long minutes =
        switch (failures) {
          case 1 -> 1;
          case 2 -> 5;
          default -> 15;
        };
    retries.put(key, new Retry(failures, now.plus(Duration.ofMinutes(minutes))));
  }

  void accepted(String key) {
    retries.remove(key);
  }
}
