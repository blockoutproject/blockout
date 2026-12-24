package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.ScopeFailure;
import com.blockout.collector.acquisition.ffvb.FfvbRead.Priority;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Choose again after every physical response, including redirects and required exports. */
final class FfvbSelection {
  private final Map<UUID, Instant> retries = new HashMap<>();

  FfvbSelection(List<ScopeFailure> failures) {
    for (ScopeFailure failure : failures) {
      long seconds =
          switch (failure.failures()) {
            case 1 -> 60;
            case 2 -> 300;
            default -> 900;
          };
      retries.put(failure.scopeKey(), failure.failedAt().plusSeconds(seconds));
    }
  }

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
      Instant retry = retries.isEmpty() ? null : retries.get(visit.scopeKey());
      if (retry != null && now.isBefore(retry)) {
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
      Instant retry = retries.isEmpty() ? null : retries.get(visit.scopeKey());
      if (retry != null && retry.isAfter(now) && retry.isBefore(poll)) {
        poll = retry;
      }
    }
    return poll;
  }
}
