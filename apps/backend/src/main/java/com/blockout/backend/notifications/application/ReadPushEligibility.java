package com.blockout.backend.notifications.application;

import static org.springframework.util.StringUtils.hasText;

import com.blockout.backend.following.application.ReadFollowEligibility;
import com.blockout.backend.notifications.application.AllocateAnnouncements.Entry;
import com.blockout.backend.notifications.application.PushProvider.Message;
import com.blockout.backend.notifications.application.PushSubscriptionStore.Target;
import com.blockout.backend.notifications.domain.NotificationMessage;
import com.blockout.backend.sporting.application.ConsultationViews.MatchSummary;
import com.blockout.backend.sporting.application.ConsultationViews.Result;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Prepares one message for the original family using currently authorized match facts. */
@Service
@Slf4j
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
   * @return prepared push, or empty after loss of access or required content
   */
  @Transactional(
      readOnly = true,
      propagation = Propagation.REQUIRES_NEW,
      isolation = Isolation.REPEATABLE_READ)
  public Optional<Message> current(Entry created, Target target) {
    if (!subscriptions.current(created.accountId(), target)) {
      return Optional.empty();
    }
    Optional<MatchSummary> available =
        inbox.availableMatch(new NotificationContext(created.accountId()), created.id());
    if (available.isEmpty()) {
      return Optional.empty();
    }
    MatchSummary match = available.orElseThrow();
    if (!match.id().equals(created.matchId())
        || !follows.followsMatch(
            created.accountId(), match.home().id(), match.away().id(), match.pool().pool().id())) {
      return Optional.empty();
    }
    String home = match.home().name();
    String away = match.away().name();
    if (!hasText(home) || !hasText(away)) {
      missingFacts(created, "missing_team_name");
      return Optional.empty();
    }
    String score = null;
    if (created.family().announcesResult()) {
      score = officialScore(match.result());
      if (score == null) {
        missingFacts(created, "missing_official_score");
        return Optional.empty();
      }
    }
    NotificationMessage text =
        NotificationMessage.render(created.family(), home.strip() + " - " + away.strip(), score);
    return Optional.of(new Message(target, created.accountId(), created.id(), match.id(), text));
  }

  private static String officialScore(Result result) {
    if (!Result.isFinal(result)) {
      return null;
    }
    if (hasText(result.specialLabel())) {
      return result.specialLabel().strip();
    }
    return result.homeSets() == null || result.awaySets() == null
        ? null
        : result.homeSets() + "-" + result.awaySets();
  }

  private static void missingFacts(Entry created, String reason) {
    log.atWarn()
        .addKeyValue("operation", "sporting_push")
        .addKeyValue("stage", "preparation")
        .addKeyValue("outcome", "dropped")
        .addKeyValue("match_id", created.matchId())
        .addKeyValue("notification_family", created.family().name().toLowerCase(Locale.ROOT))
        .addKeyValue("reason", reason)
        .log("Sporting push dropped because required facts are missing");
  }
}
