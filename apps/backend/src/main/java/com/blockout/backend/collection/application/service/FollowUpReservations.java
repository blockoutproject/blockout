package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.LnvReservation;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.CollectionState.UnfinishedPublicationTarget;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Source bindings and supplier resources still owned by the primary periodic passage. */
record FollowUpReservations(Set<UUID> discoveringBindings, Predicate<Target> free) {
  static FollowUpReservations forPrimary(
      CollectionStore store, CollectionProviderEnum provider, Cycle primary) {
    List<UnfinishedPublicationTarget> unfinished = store.unfinishedPublicationTargets(primary);
    Set<UUID> discoveringBindings =
        unfinished.stream()
            .filter(target -> target.kind() == CollectionTargetKindEnum.DISCOVERY)
            .map(UnfinishedPublicationTarget::scopeId)
            .collect(Collectors.toUnmodifiableSet());
    Predicate<Target> free =
        switch (provider) {
          case FFVB -> freeFfvb(unfinished);
          case LNV -> freeLnv(store.lnvReservations(primary.id()));
        };
    return new FollowUpReservations(discoveringBindings, free);
  }

  /** FFVB releases a publication once every role that used it has finished. */
  private static Predicate<Target> freeFfvb(List<UnfinishedPublicationTarget> unfinished) {
    Set<Role> roles = new HashSet<>();
    Set<URI> publications = new HashSet<>();
    for (UnfinishedPublicationTarget target : unfinished) {
      if (target.kind() != CollectionTargetKindEnum.DISCOVERY) {
        roles.add(new Role(target.scopeId(), target.kind()));
        publications.add(SourceReference.ffvbPublication(target.url()));
      }
    }
    return target ->
        !roles.contains(new Role(target.scopeId(), target.kind()))
            && !publications.contains(SourceReference.ffvbPublication(target.url()));
  }

  /** LNV retains all of its selected pools and URLs through primary completion. */
  private static Predicate<Target> freeLnv(List<LnvReservation> reservations) {
    Set<UUID> pools = new HashSet<>();
    Set<URI> publications = new HashSet<>();
    for (LnvReservation reservation : reservations) {
      pools.add(reservation.poolId());
      if (reservation.url() != null) {
        publications.add(URI.create(reservation.url()));
      }
    }
    return target ->
        !pools.contains(target.poolId()) && !publications.contains(URI.create(target.url()));
  }

  /** An LNV calendar follow-up also needs the pool's qualified standings capability. */
  List<Target> freeLnvPools(List<Target> targets) {
    Set<UUID> blocked =
        targets.stream().filter(free.negate()).map(Target::poolId).collect(Collectors.toSet());
    return targets.stream().filter(target -> !blocked.contains(target.poolId())).toList();
  }

  private record Role(UUID scopeId, CollectionTargetKindEnum kind) {}
}
