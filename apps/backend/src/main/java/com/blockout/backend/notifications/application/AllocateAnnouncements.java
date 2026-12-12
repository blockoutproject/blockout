package com.blockout.backend.notifications.application;

import com.blockout.backend.following.application.FollowContext.Target;
import com.blockout.backend.following.application.FollowContext.TargetType;
import com.blockout.backend.following.application.ReadFollowEligibility;
import com.blockout.backend.notifications.domain.NotificationFamily;
import com.blockout.backend.sporting.application.model.SportingViews.MatchView;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** One allocation rule for result and link announcements inside their producer transaction. */
@Service
@RequiredArgsConstructor
public class AllocateAnnouncements {
  private final ReadFollowEligibility follows;
  private final NotificationStore store;
  private final AfterCommitAnnouncements handoff;

  /**
   * Selects once after the producer consumes the allowance under the sporting locks. The inbox
   * foreign keys enforce account integrity at flush. Only committed entries reach the sender.
   *
   * @param match current locked match and its team and pool identities
   * @param family accepted announcement family
   * @param now original processing instant
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public void create(MatchView match, NotificationFamily family, Instant now) {
    Set<Target> origins =
        Set.copyOf(
            List.of(
                new Target(TargetType.TEAM, match.homeTeamId()),
                new Target(TargetType.TEAM, match.awayTeamId()),
                new Target(TargetType.POOL, match.poolId())));
    List<Entry> created =
        follows.recipients(origins).stream()
            .map(owner -> new Entry(UUID.randomUUID(), owner, match.id(), family, now))
            .toList();
    store.create(created);
    handoff.submit(created);
  }

  /**
   * Immutable personal allocation for persistence and later ephemeral handoff, without read
   * mutation.
   *
   * @param id personal UUID
   * @param accountId selected original owner
   * @param matchId locked original match
   * @param family fixed family
   * @param createdAt original processing instant in UTC
   */
  public record Entry(
      UUID id, UUID accountId, UUID matchId, NotificationFamily family, Instant createdAt) {}
}
