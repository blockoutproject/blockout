package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.Target;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/** Source bindings and supplier resources still owned by the primary periodic passage. */
record FollowUpReservations(Set<UUID> discoveringBindings, Predicate<Target> free) {}
