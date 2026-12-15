package com.blockout.backend.notifications.application;

import com.blockout.backend.contributions.application.ReadPublicContribution.ActiveMatches;
import com.blockout.backend.sporting.application.service.MatchContributionAccess;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Ordinary bounded eligibility pass; each candidate commits independently in a proxied method. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProcessDueLinkAnnouncements {
  private static final int PAGE_SIZE = 100;

  private final NotificationStore store;
  private final ProcessDueMatch transaction;
  private final Clock clock;

  /**
   * Reconsiders active links with an available live allowance. Mutable eligibility is checked in
   * each match transaction. A failed candidate can return on the next ordinary pass.
   */
  @Transactional(propagation = Propagation.NEVER)
  public void run() {
    Instant cutoff = clock.instant();
    UUID after = null;
    do {
      ActiveMatches candidates = store.liveLinkCandidates(after, PAGE_SIZE, cutoff);
      for (UUID id : candidates.matchIds()) {
        try {
          transaction.process(id);
        } catch (RuntimeException failure) {
          log.atError()
              .addKeyValue("operation", "link_announcement_pass")
              .addKeyValue("scope", id)
              .addKeyValue("reason", failure.getClass().getSimpleName())
              .log("Link announcement candidate failed");
        }
      }
      after = candidates.nextAfter();
    } while (after != null);
  }

  /** Required independent transaction owner, separate from the nontransactional scheduled loop. */
  @Service
  @RequiredArgsConstructor
  public static class ProcessDueMatch {
    private final MatchContributionAccess sporting;
    private final ProcessLinkAnnouncement announcements;
    private final Clock clock;

    /**
     * Holds the sporting roots through current eligibility and announcement processing.
     *
     * @param matchId candidate from current active links, possibly changed since selection
     */
    @Transactional
    public void process(UUID matchId) {
      announcements.processDueMatch(sporting.lockForLinkAnnouncement(matchId), clock.instant());
    }
  }
}
