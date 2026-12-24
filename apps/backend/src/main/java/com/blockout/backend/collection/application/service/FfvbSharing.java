package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.FfvbPublication;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.service.FreezeCollectionTargets.Passage;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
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

  private record Page(String organizer, String url) {}

  private final Map<Pool, FfvbPublication> proofs = new HashMap<>();
  private final Map<Page, List<Target>> groups = new HashMap<>();
  private final Set<UUID> sharedWithPoints = new HashSet<>();

  FfvbSharing(List<FfvbPublication> publications, Map<UUID, FfvbPool> current) {
    Map<Page, List<FfvbPool>> members = new HashMap<>();
    for (FfvbPublication proof : publications) {
      FfvbPool pool = current.get(proof.poolId());
      if (pool == null || !proof.individualUrl().equals(pool.calendarUrl())) {
        continue;
      }
      proofs.put(new Pool(proof.sourceBindingId(), proof.poolId()), proof);
      Page page = new Page(pool.key().organizerReference(), proof.sharedUrl());
      List<FfvbPool> calendars = members.computeIfAbsent(page, ignored -> new ArrayList<>());
      if (proof.calendar()) {
        calendars.add(pool);
      }
    }
    // A group listed directly on the common page needs no alternative link.
    for (FfvbPool pool : current.values()) {
      List<FfvbPool> siblings =
          members.get(new Page(pool.key().organizerReference(), pool.calendarUrl()));
      if (siblings != null) {
        siblings.add(pool);
      }
    }
    members.forEach(
        (page, pools) -> {
          groups.put(page, new ArrayList<>());
          if (pools.stream().anyMatch(FfvbPool::hasSetPoints)) {
            pools.forEach(pool -> sharedWithPoints.add(pool.poolId()));
          }
        });
  }

  Set<UUID> sharedWithPoints() {
    return sharedWithPoints;
  }

  /** Match the exact current role URL before considering a wider scope. */
  Target withAlias(Target target) {
    FfvbPublication proof = proofs.get(new Pool(target.sourceBindingId(), target.poolId()));
    if (proof == null
        || !proof.individualUrl().equals(target.url())
        || !(target.kind() == CollectionTargetKindEnum.CALENDAR
            ? proof.calendar()
            : proof.standings())) {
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
      String url = target.aliasUrl() == null ? target.url() : target.aliasUrl();
      List<Target> group = groups.get(new Page(target.organizerReference(), url));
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
