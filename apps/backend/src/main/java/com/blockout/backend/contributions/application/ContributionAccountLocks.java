package com.blockout.backend.contributions.application;

import com.blockout.backend.accounts.application.AccountAccess;
import com.blockout.backend.accounts.application.exception.AccountNotFoundException;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Coordinates contribution writes with account erasure after the caller locks the match. */
@Component
@RequiredArgsConstructor
class ContributionAccountLocks {
  private final ContributionStore store;
  private final AccountAccess accounts;

  /** A report, withdrawal or rejection can change only its exact target. */
  void lockVersion(UUID actor, UUID matchId, UUID versionId) {
    lock(actor, new TreeSet<>(store.versionAttributionAccounts(matchId, versionId)));
  }

  /**
   * Selection can replace every active or pending version. Reactivation also copies a historical
   * source. A submitter's moderation grant is authoritative only after these locks are held.
   */
  void lockForPublication(UUID actor, UUID matchId, UUID historicalSource) {
    SortedSet<UUID> affected = new TreeSet<>(store.attributionAccounts(matchId));
    if (historicalSource != null) {
      affected.addAll(store.versionAttributionAccounts(matchId, historicalSource));
    }
    lock(actor, affected);
  }

  /** Only the actor must still exist. Read current grants and mutable versions after locking. */
  private void lock(UUID actor, SortedSet<UUID> affected) {
    affected.add(actor);
    for (UUID account : affected) {
      if (!accounts.lock(account) && account.equals(actor)) {
        throw new AccountNotFoundException();
      }
    }
  }
}
