package com.blockout.backend.contributions.application;

import com.blockout.backend.accounts.application.AccountAccess;
import com.blockout.backend.contributions.domain.ContributionVersion;
import java.net.URI;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coordinates accepted moderator publication with current attribution read after its local commit.
 */
@Service
@RequiredArgsConstructor
public class SubmitModeratedContribution {
  private final SubmitContribution submissions;
  private final AccountAccess accounts;
  private final ModerationStore reads;

  /**
   * Publishes through the locked command, then resolves current attribution independently. A later
   * rename or erasure may change the displayed name. A failed read never repeats publication. A new
   * version starts with zero reports. An unchanged submission counts all retained reports for that
   * exact version, including anonymous reports.
   *
   * @param accountId original admitted moderator, checked again under the command's account lock
   * @param matchId exact sporting match
   * @param revision viewed contribution revision
   * @param address explicit locally recognized literal, never fetched
   * @return accepted contribution with its current post-commit attribution, possibly absent
   * @throws ContributionRejectedException when the locked command rejects the explicit intent
   * @throws org.springframework.security.access.AccessDeniedException when the current grant is
   *     absent
   */
  @Transactional(propagation = Propagation.NEVER)
  public Result submit(UUID accountId, UUID matchId, String revision, URI address) {
    SubmitContribution.Outcome outcome =
        submissions.submit(accountId, matchId, revision, address, true);
    ContributionVersion version = outcome.version();
    Map<UUID, String> names = accounts.displayNames(version.attributionAccounts());
    long reportCount =
        outcome.created()
            ? 0
            : reads.reportCounts(Set.of(version.id())).getOrDefault(version.id(), 0L);
    return new Result(
        outcome.revision(),
        new ReadModeration.Version(version, names, reportCount, true),
        outcome.created());
  }

  /** Preserves the committed revision and creation outcome with current attribution. */
  public record Result(String revision, ReadModeration.Version contribution, boolean created) {}
}
