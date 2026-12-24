package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.FfvbRole;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.service.FfvbCollectionPolicy.Role;
import com.blockout.backend.collection.infrastructure.persistence.FfvbRetryEntity;
import com.blockout.backend.collection.infrastructure.persistence.FfvbRetryRepository;
import com.blockout.backend.generated.ingestion.model.FfvbOutcomeEnum;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Transport failures defer the affected roles without moving their original due times. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class FfvbRetries {
  private static final List<Duration> DELAYS =
      List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(15));

  private final CollectionStore store;
  private final FfvbRetryRepository retries;

  Map<Role, Instant> deadlines(List<Target> targets) {
    Map<Role, FfvbRetryEntity> retained = retained(targets);
    if (retained.isEmpty()) {
      return Map.of();
    }
    Map<Role, Instant> deadlines = new HashMap<>();
    for (Target target : targets) {
      Role role = new Role(target);
      FfvbRetryEntity retry = retained.get(role);
      if (retry != null) {
        deadlines.put(role, retry.getRetryAt());
      }
    }
    return deadlines;
  }

  /** Only a definitive outcome for a required role can change that role's failure streak. */
  void record(UUID reservation, FfvbOutcomeEnum outcome, Instant now) {
    if (outcome != FfvbOutcomeEnum.TRANSPORT_FAILURE
        && outcome != FfvbOutcomeEnum.ROUTE_FAILURE
        && outcome != FfvbOutcomeEnum.VALID) {
      return;
    }
    List<Target> required =
        store.ffvbReservation(reservation).stream()
            .filter(role -> !role.optional())
            .map(FfvbRole::target)
            .toList();
    Map<Role, FfvbRetryEntity> retained = retained(required);
    for (Target target : required) {
      FfvbRetryEntity retry = retained.get(new Role(target));
      if (outcome == FfvbOutcomeEnum.VALID) {
        if (retry != null) {
          retries.delete(retry);
        }
        continue;
      }
      if (retry == null) {
        FfvbRetryEntity first = new FfvbRetryEntity(target.scopeId(), target.kind());
        first.defer(1, now.plus(DELAYS.getFirst()));
        retries.save(first);
      } else {
        int failures = Math.min(retry.getFailures() + 1, DELAYS.size());
        retry.defer(failures, now.plus(DELAYS.get(failures - 1)));
      }
    }
  }

  private Map<Role, FfvbRetryEntity> retained(List<Target> targets) {
    if (targets.isEmpty()) {
      return Map.of();
    }
    List<UUID> scopes = targets.stream().map(Target::scopeId).distinct().toList();
    Map<Role, FfvbRetryEntity> result = new HashMap<>();
    for (FfvbRetryEntity retry : retries.findByScopeIdIn(scopes)) {
      result.put(new Role(retry.getScopeId(), retry.getKind()), retry);
    }
    return result;
  }
}
