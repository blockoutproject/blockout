package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionExchange.Key;
import com.blockout.backend.collection.application.model.CollectionState.FfvbPublication;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.sporting.application.port.SportingStore.FfvbPool;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Project only currently qualified aliases and proven points support for periodic selection. */
final class FfvbSharing {
  private record Pool(UUID binding, UUID pool) {}

  private record Page(String organizer, String url) {}

  private final Map<Pool, FfvbPublication> proofs = new HashMap<>();
  private final Set<UUID> sharedWithPoints = new HashSet<>();

  /** Reservation already has every selected calendar. It needs no group-wide points query. */
  static void qualifySelected(List<FfvbPublication> publications, Map<Key, Target> targets) {
    for (FfvbPublication proof : publications) {
      Key calendar = new Key(proof.poolId(), CollectionTargetKindEnum.CALENDAR);
      Target target = targets.get(calendar);
      if (target != null
          && proof.sourceBindingId().equals(target.sourceBindingId())
          && proof.individualUrl().equals(target.url())) {
        targets.put(calendar, withAlias(target, proof));
        targets.computeIfPresent(
            new Key(proof.poolId(), CollectionTargetKindEnum.STANDINGS),
            (_, table) -> withAlias(table, proof));
      }
    }
  }

  FfvbSharing(List<FfvbPublication> publications, Map<UUID, FfvbPool> current) {
    Map<Page, List<FfvbPool>> members = new HashMap<>();
    for (FfvbPublication proof : publications) {
      FfvbPool pool = current.get(proof.poolId());
      if (pool == null || !proof.individualUrl().equals(pool.calendarUrl())) {
        continue;
      }
      proofs.put(new Pool(proof.sourceBindingId(), proof.poolId()), proof);
      if (!proof.calendarVerified()) {
        continue;
      }
      Page page = new Page(pool.key().organizerReference(), proof.sharedUrl());
      members.computeIfAbsent(page, ignored -> new ArrayList<>()).add(pool);
    }
    // A group listed directly on the common page needs no alternative link.
    for (FfvbPool pool : current.values()) {
      List<FfvbPool> siblings =
          members.get(new Page(pool.key().organizerReference(), pool.calendarUrl()));
      if (siblings != null) {
        siblings.add(pool);
      }
    }
    for (List<FfvbPool> pools : members.values()) {
      if (pools.stream().anyMatch(FfvbPool::hasSetPoints)) {
        pools.forEach(pool -> sharedWithPoints.add(pool.poolId()));
      }
    }
  }

  Set<UUID> sharedWithPoints() {
    return sharedWithPoints;
  }

  /** Match the exact current role URL before considering a wider scope. */
  Target withAlias(Target target) {
    return withAlias(target, proofs.get(new Pool(target.sourceBindingId(), target.poolId())));
  }

  private static Target withAlias(Target target, FfvbPublication proof) {
    if (proof == null || !proof.individualUrl().equals(target.url())) {
      return target;
    }
    boolean verified =
        switch (target.kind()) {
          case CALENDAR -> proof.calendarVerified();
          case STANDINGS -> proof.standingsVerified();
          default -> false;
        };
    return verified ? target.toBuilder().aliasUrl(proof.sharedUrl()).build() : target;
  }
}
