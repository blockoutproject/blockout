package com.blockout.backend.notifications.application;

import static org.springframework.util.StringUtils.hasText;

import com.blockout.backend.following.application.ReadFollowEligibility;
import com.blockout.backend.notifications.application.AllocateAnnouncements.Entry;
import com.blockout.backend.notifications.application.PushProvider.Message;
import com.blockout.backend.notifications.application.PushSubscriptionStore.Destination;
import com.blockout.backend.notifications.application.PushSubscriptionStore.Target;
import com.blockout.backend.notifications.domain.NotificationFamily;
import com.blockout.backend.notifications.domain.NotificationMessage;
import com.blockout.backend.sporting.application.ConsultationViews.MatchSummary;
import com.blockout.backend.sporting.application.ConsultationViews.Result;
import com.blockout.backend.sporting.application.MatchDescription;
import com.blockout.backend.sporting.application.ReadSportingResources;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Prepares the original destinations of one announcement in a single consistent snapshot. */
@Service
@RequiredArgsConstructor
public class ReadPushEligibility {
  static final int BATCH_SIZE = 100;

  private final ReadSportingResources sporting;
  private final Clock clock;
  private final ReadFollowEligibility follows;
  private final PushSubscriptionStore subscriptions;

  /**
   * Checks retained entries, exact device bindings and current follows before sharing match text.
   *
   * @param attempts up to 100 captured destinations for one match and family
   * @return one result per attempt in input order
   */
  @Transactional(
      readOnly = true,
      propagation = Propagation.REQUIRES_NEW,
      isolation = Isolation.REPEATABLE_READ)
  public List<Preparation> current(List<Attempt> attempts) {
    if (attempts.isEmpty()) {
      return List.of();
    }
    Entry event = attempts.getFirst().entry();
    if (attempts.size() > BATCH_SIZE) {
      throw new IllegalArgumentException("Too many destinations for one batch");
    }
    List<Destination> destinations = new ArrayList<>(attempts.size());
    for (Attempt attempt : attempts) {
      Entry entry = attempt.entry();
      if (!entry.matchId().equals(event.matchId()) || entry.family() != event.family()) {
        throw new IllegalArgumentException("Expected one announcement per batch");
      }
      destinations.add(new Destination(entry.id(), entry.accountId(), attempt.target()));
    }

    Instant now = clock.instant();
    Set<Destination> current =
        subscriptions.current(destinations, event.matchId(), event.family(), now);
    Set<UUID> owners =
        destinations.stream()
            .filter(current::contains)
            .map(Destination::accountId)
            .collect(Collectors.toSet());
    Preparation ineligible = Preparation.skip(event, "ineligible");
    if (owners.isEmpty()) {
      return Collections.nCopies(attempts.size(), ineligible);
    }
    MatchSummary match = sporting.matchSummaries(Set.of(event.matchId()), now).get(event.matchId());
    if (match == null) {
      return Collections.nCopies(attempts.size(), ineligible);
    }
    Set<UUID> following =
        follows.followersOfMatch(
            owners, match.home().id(), match.away().id(), match.pool().pool().id());
    Predicate<Destination> eligible = d -> current.contains(d) && following.contains(d.accountId());

    String home = match.home().name();
    String away = match.away().name();
    String score = event.family().announcesResult() ? officialScore(match.result()) : null;
    boolean missingName = !hasText(home) || !hasText(away);
    if (missingName || (event.family().announcesResult() && score == null)) {
      String reason = missingName ? "missing_team_name" : "missing_official_score";
      Preparation missing = Preparation.skip(event, reason);
      return destinations.stream().map(d -> eligible.test(d) ? missing : ineligible).toList();
    }

    MatchDescription description = new MatchDescription(home.strip(), away.strip(), score);
    Notice notice = new Notice(match.id(), event.family(), description);
    NotificationMessage text =
        NotificationMessage.render(
            event.family(), description.homeTeam() + " - " + description.awayTeam(), score);
    return destinations.stream()
        .map(
            d -> {
              if (!eligible.test(d)) {
                return ineligible;
              }
              Message message =
                  new Message(d.target(), d.accountId(), d.entryId(), match.id(), text);
              return new Preparation(notice, message, null);
            })
        .toList();
  }

  private static String officialScore(Result result) {
    if (!Result.isFinal(result)) {
      return null;
    }
    return MatchDescription.score(result.homeSets(), result.awaySets(), result.specialLabel());
  }

  /** One original allocation and selected association; never a durable job. */
  public record Attempt(Entry entry, Target target) {}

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
