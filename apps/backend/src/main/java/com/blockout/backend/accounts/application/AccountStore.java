package com.blockout.backend.accounts.application;

import com.blockout.backend.accounts.application.exception.AccountCreationConflictException;
import com.blockout.backend.accounts.application.exception.AccountUnavailableException;
import com.blockout.backend.accounts.application.exception.UsernameUnavailableException;
import com.blockout.backend.accounts.domain.Account;
import com.blockout.backend.generated.mobile.model.ProfilePhotoActionEnum;
import java.util.Optional;
import java.util.UUID;

/**
 * Account-owned persistence operations; mutations and locks participate in the caller's
 * transaction.
 */
public interface AccountStore {
  /**
   * Flushes the original account deletion within the caller's transaction. PostgreSQL applies its
   * referential actions before this method returns. The caller first removes follows and redacts
   * private report text.
   *
   * @param accountId original lifecycle protected by its account row lock
   * @return original S3 photo key for post-commit cleanup, or null when no photo was associated
   */
  String erase(UUID accountId);

  /**
   * Reads current attribution names without loading profile/photo data per version.
   *
   * @param ids original lifecycle identities needed by a bounded private page
   * @return existing names keyed by identity; erased accounts are omitted
   */
  java.util.Map<UUID, String> displayNames(java.util.Set<UUID> ids);

  /**
   * Resolves only the lifecycle identity without loading profile state before a later row lock.
   *
   * @param issuer exact validated issuer
   * @param subject exact validated subject
   * @return the currently established business UUID, if any
   */
  Optional<UUID> findIdByPrincipal(String issuer, String subject);

  /**
   * Reads the current mapping without creating an account or consulting a provider.
   *
   * @param issuer exact validated issuer
   * @param subject exact validated subject
   * @return the current account, if established
   */
  Optional<Account> findByPrincipal(String issuer, String subject);

  /**
   * Reads an original lifecycle without resolving a later replacement through its principal.
   *
   * @param id original business UUID
   * @return the original account, or empty after erasure
   */
  Optional<Account> findById(UUID id);

  /**
   * Reads accepted-photo presence without loading its private bytes.
   *
   * @param id original business UUID
   * @return whether that lifecycle currently has a photo
   */
  boolean hasPhoto(UUID id);

  /** The owned object and media type committed together on the original account. */
  record PhotoReference(String photoKey, String photoMediaType) {}

  /**
   * Checks the original holder and resolves their current photo reference without fetching bytes.
   *
   * @param issuer exact validated issuer
   * @param subject exact validated subject
   * @param id original lifecycle UUID
   * @return accepted reference, or empty for an absent photo or a different holder
   */
  Optional<PhotoReference> photo(String issuer, String subject, UUID id);

  /**
   * Applies supplied profile fields to an already locked original row and flushes uniqueness.
   * Omitted values preserve the locked current state.
   *
   * @param id original UUID locked by the caller
   * @param username normalized supplied username, or null to preserve
   * @param photoAction supplied canonical photo intent, or null to preserve
   * @param replacement uploaded reference for replacement only
   * @return superseded owned key under the lock, or null if none was displaced
   * @throws UsernameUnavailableException when another account holds the supplied username
   */
  String changeProfile(
      UUID id, String username, ProfilePhotoActionEnum photoAction, PhotoReference replacement);

  /**
   * Locks the original account until the caller's transaction completes. Acquire any domain root
   * locks first; acquire multiple account locks in UUID order.
   *
   * @param id original business UUID
   * @return the locked account, or empty after erasure
   */
  Optional<Account> lockById(UUID id);

  /**
   * Creates a new lifecycle. PostgreSQL enforces principal and case-insensitive username
   * uniqueness; the caller may read a concurrent principal winner after rollback but does not
   * replay a rejected generated-name creation.
   *
   * @param issuer exact validated issuer
   * @param subject exact validated subject
   * @param username neutral candidate, trimmed before native validation
   * @param email usable required provider email
   * @return the new account with its generated business UUID
   * @throws AccountCreationConflictException for a competing principal creation
   * @throws AccountUnavailableException when the generated username is already held
   */
  Account create(String issuer, String subject, String username, String email);

  /**
   * Locks and synchronizes only the captured lifecycle. Absence never becomes creation or an update
   * to a replacement. Provider retrieval must have completed before the caller's transaction.
   *
   * @param id captured original business UUID
   * @param email usable provider email, or null/blank when unavailable
   * @return updated account, or empty if the original lifecycle was erased
   */
  Optional<Account> synchronize(UUID id, String email);
}
