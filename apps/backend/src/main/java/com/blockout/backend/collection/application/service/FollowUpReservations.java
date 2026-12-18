package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.CollectionState.UnfinishedPublicationTarget;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Source bindings and supplier resources still owned by the primary periodic passage. */
record FollowUpReservations(Set<UUID> discoveringBindings, Predicate<Target> free) {
  FollowUpReservations(List<UnfinishedPublicationTarget> unfinished, Predicate<Target> free) {
    this(
        unfinished.stream()
            .filter(target -> target.kind() == CollectionTargetKindEnum.DISCOVERY)
            .map(UnfinishedPublicationTarget::scopeId)
            .collect(Collectors.toUnmodifiableSet()),
        free);
  }
}
