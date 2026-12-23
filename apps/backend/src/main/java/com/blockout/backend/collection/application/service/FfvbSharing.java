package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.FfvbPublication;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.service.FreezeCollectionTargets.Passage;
import com.blockout.backend.sporting.application.port.SportingStore.FfvbPool;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The catalogue owns the individual link. Only this admission can choose its verified alternative.
 */
final class FfvbSharing {
  private record Pool(UUID binding, UUID pool) {}

  private final Map<Pool, FfvbPublication> proofs = new HashMap<>();
  private final Map<String, List<Target>> groups = new HashMap<>();
  private final Set<UUID> sharedWithPoints = new HashSet<>();

  FfvbSharing(List<FfvbPublication> publications, Map<UUID, FfvbPool> current) {
    Set<String> withPoints = new HashSet<>();
    for (FfvbPublication proof : publications) {
      FfvbPool pool = current.get(proof.poolId());
      if (pool == null || !proof.individualUrl().equals(pool.calendarUrl())) {
        continue;
      }
      if (pool.hasSetPoints()) {
        withPoints.add(proof.sharedUrl());
      }
      proofs.put(new Pool(proof.sourceBindingId(), proof.poolId()), proof);
      groups.computeIfAbsent(proof.sharedUrl(), ignored -> new ArrayList<>());
    }
    for (FfvbPublication proof : proofs.values()) {
      if (withPoints.contains(proof.sharedUrl())) {
        sharedWithPoints.add(proof.poolId());
      }
    }
  }

  Set<UUID> sharedWithPoints() {
    return sharedWithPoints;
  }

  /** Match the exact current role URL before considering a wider scope. */
  Target withAlias(Target target) {
    FfvbPublication proof = proofs.get(new Pool(target.sourceBindingId(), target.poolId()));
    if (proof == null || !proof.individualUrl().equals(target.url())) {
      return target;
    }
    return target.toBuilder().aliasUrl(proof.sharedUrl()).build();
  }

  /** Only roles with a possible alternative wait for the other admission pages. */
  void retain(Passage passage, List<Target> selected) {
    if (groups.isEmpty()) {
      passage.retain(selected);
      return;
    }
    List<Target> individual = new ArrayList<>();
    for (Target target : selected) {
      List<Target> group = groups.get(target.aliasUrl() == null ? target.url() : target.aliasUrl());
      if (group == null) {
        individual.add(target);
      } else {
        group.add(target);
      }
    }
    passage.retain(individual);
  }

  void finish(Passage passage) {
    for (List<Target> group : groups.values()) {
      if (group.isEmpty()) {
        continue;
      }
      boolean shared = group.stream().map(Target::poolId).distinct().limit(2).count() == 2;
      if (shared) {
        group.replaceAll(
            target ->
                target.aliasUrl() == null
                    ? target
                    : target.toBuilder().url(target.aliasUrl()).aliasUrl(target.url()).build());
      }
      passage.retain(group);
    }
  }
}
