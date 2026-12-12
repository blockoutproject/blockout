package com.blockout.backend.notifications.application;

import com.blockout.backend.notifications.application.AllocateAnnouncements.Entry;
import com.blockout.backend.notifications.domain.NotificationFamily;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Persistence boundary for current connection associations; addresses never cross the public read
 * boundary.
 */
public interface PushSubscriptionStore {
  /** Private immutable trigger-time row incarnation, native revision and project-scoped address. */
  record Target(UUID id, long revision, String address) {}

  /**
   * Captures existing destinations for the selected audience in one statement snapshot inside the
   * producer transaction. Later registrations are never added to this event.
   *
   * @param accountIds nonempty list of already selected original owners
   * @return current targets grouped by original owner, omitting owners without destinations
   */
  Map<UUID, List<Target>> targets(List<UUID> accountIds);

  /** A personal entry and its exact original device binding. */
  record Destination(UUID entryId, UUID accountId, Target target) {
    Destination(Entry entry, Target target) {
      this(entry.id(), entry.accountId(), target);
    }
  }

  /**
   * Reads retained, visible entry and device pairs for one announcement. The caller checks each
   * complete tuple against the original selection before sending.
   *
   * @param destinations captured entries, owners and devices for this batch
   * @param matchId original match
   * @param family original announcement family
   * @param now shared retention instant
   * @return current bindings within the supplied IDs
   */
  Set<Destination> current(
      List<Destination> destinations, UUID matchId, NotificationFamily family, Instant now);

  /**
   * Complete authenticated association intent; installation metadata supplies no account authority.
   */
  record Registration(UUID id, UUID installationId, UUID accountId, String expoPushToken) {}

  /** Detached ownership metadata used for sorted locking and the address-free response. */
  record Association(UUID id, UUID installationId, UUID accountId) {}

  /** Accepted resource state and whether this exact connection identity was newly created. */
  record Replacement(Association association, boolean created) {}

  /**
   * Selects current bindings conflicting by ID, installation or address, in one statement snapshot.
   *
   * @param registration original complete intent
   * @return detached metadata for every currently affected owner
   */
  List<Association> affected(Registration registration);

  /**
   * Replaces the complete binding and removes its conflicts in the caller's locked transaction.
   * Advances the native revision even when the address is unchanged.
   *
   * @param registration original complete intent, with all selected accounts locked
   * @param lockedBindings exact bindings rechecked under those account locks; no later conflict may
   *     be removed
   * @return address-free accepted association
   */
  Replacement replace(Registration registration, List<Association> lockedBindings);

  /**
   * Removes only this exact original-owner connection, succeeding when already absent.
   *
   * @param accountId authenticated original lifecycle
   * @param id exact sign-in association
   */
  void remove(UUID accountId, UUID id);

  /**
   * Invalidates a captured provider target only while ID, native version and address still match.
   *
   * @param id captured native persistence identity, distinct from the public sign-in subscription
   *     ID
   * @param revision captured native JPA version
   * @param address captured private Expo address
   * @return whether that exact target was removed
   */
  boolean invalidate(UUID id, long revision, String address);
}
