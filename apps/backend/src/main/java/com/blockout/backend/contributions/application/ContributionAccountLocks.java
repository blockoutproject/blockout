package com.blockout.backend.contributions.application;

import com.blockout.backend.accounts.application.AccountAccess;
import com.blockout.backend.accounts.application.exception.AccountNotFoundException;
import java.util.Set;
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

  void lock(UUID actor, UUID matchId) {
    lock(actor, matchId, null);
  }

  /**
   * Locks the actor and all affected attributions once in UUID order, including a moderation target
   * even when it is historical. Only the actor must still exist. Read mutable versions and current
   * grants after locking so an erased attribution cannot be restored by a write.
   */
  void lock(UUID actor, UUID matchId, UUID versionId) {
    Set<UUID> affected = new TreeSet<>(store.attributionAccounts(matchId));
    if (versionId != null) {
      affected.addAll(store.versionAttributionAccounts(versionId));
    }
    affected.add(actor);
    for (UUID account : affected) {
      if (!accounts.lock(account) && account.equals(actor)) {
        throw new AccountNotFoundException();
      }
    }
  }
}
