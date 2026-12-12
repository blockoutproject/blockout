package com.blockout.backend.notifications.application;

import static org.springframework.util.StringUtils.hasText;

import com.blockout.backend.following.application.ReadFollowEligibility;
import com.blockout.backend.notifications.application.AllocateAnnouncements.Entry;
import com.blockout.backend.notifications.application.PushProvider.Message;
import com.blockout.backend.notifications.application.PushSubscriptionStore.Target;
import com.blockout.backend.notifications.domain.NotificationFamily;
import com.blockout.backend.notifications.domain.NotificationMessage;
import com.blockout.backend.sporting.application.ConsultationViews.MatchSummary;
import com.blockout.backend.sporting.application.ConsultationViews.Result;
import com.blockout.backend.sporting.application.MatchDescription;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Prepares one message for the original family using currently authorized match facts. */
@Service
@RequiredArgsConstructor
public class ReadPushEligibility {
  private final ReadInbox inbox;
  private final ReadFollowEligibility follows;
  private final PushSubscriptionStore subscriptions;

  /**
   * Rechecks the original owner, entry, age, visibility, destination and current qualifying follow
   * in one short snapshot before composing the message for handoff.
   *
   * @param created newly committed personal allocation
   * @param target trigger-time association identity/revision/address
   * @return current message or a fixed reason for skipping this attempt
   */
  @Transactional(
      readOnly = true,
      propagation = Propagation.REQUIRES_NEW,
      isolation = Isolation.REPEATABLE_READ)
  public Preparation current(Entry created, Target target) {
    if (!subscriptions.current(created.accountId(), target)) {
      return Preparation.skip(created, "ineligible");
    }
    Optional<MatchSummary> available =
        inbox.availableMatch(new NotificationContext(created.accountId()), created.id());
    if (available.isEmpty()) {
      return Preparation.skip(created, "ineligible");
    }
    MatchSummary match = available.orElseThrow();
    if (!match.id().equals(created.matchId())
        || !follows.followsMatch(
            created.accountId(), match.home().id(), match.away().id(), match.pool().pool().id())) {
      return Preparation.skip(created, "ineligible");
    }
    String home = match.home().name();
    String away = match.away().name();
    if (!hasText(home) || !hasText(away)) {
      return Preparation.skip(created, "missing_team_name");
    }
    String score = null;
    if (created.family().announcesResult()) {
      score = officialScore(match.result());
      if (score == null) {
        return Preparation.skip(created, "missing_official_score");
      }
    }
    MatchDescription description = new MatchDescription(home.strip(), away.strip(), score);
    NotificationMessage text =
        NotificationMessage.render(
            created.family(), description.homeTeam() + " - " + description.awayTeam(), score);
    return new Preparation(
        new Notice(match.id(), created.family(), description),
        new Message(target, created.accountId(), created.id(), match.id(), text),
        null);
  }

  private static String officialScore(Result result) {
    if (!Result.isFinal(result)) {
      return null;
    }
    return MatchDescription.score(result.homeSets(), result.awaySets(), result.specialLabel());
  }

  /** Only public match context travels with a receipt lookup. */
  public record Notice(UUID matchId, NotificationFamily family, MatchDescription description) {
    static Notice of(Entry entry) {
      return new Notice(entry.matchId(), entry.family(), null);
    }
  }

  /** A skipped attempt has no message and carries only a bounded reason. */
  public record Preparation(Notice notice, Message message, String reason) {
    static Preparation skip(Entry entry, String reason) {
      return new Preparation(Notice.of(entry), null, reason);
    }
  }
}
