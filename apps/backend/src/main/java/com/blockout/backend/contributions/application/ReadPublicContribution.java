package com.blockout.backend.contributions.application;

import com.blockout.backend.contributions.domain.StreamAddress;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reads public contributions for admitted consumers. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY, readOnly = true)
public class ReadPublicContribution {
  private final ContributionStore store;

  /**
   * Supplies current link presence after the caller has established sporting visibility in the same
   * transaction. Announcement callers hold the match lock through this read and allocation.
   *
   * @param matchIds bounded currently consultable match identities
   * @return identities with an active public contribution
   */
  public Set<UUID> availableForConsultableMatches(Set<UUID> matchIds) {
    return available(store.activeLinks(matchIds))
        .map(Link::matchId)
        .collect(Collectors.toUnmodifiableSet());
  }

  /** Reads current presence for a match whose visibility the caller has checked under lock. */
  public boolean availableForConsultableMatch(UUID matchId) {
    return readForConsultableMatch(matchId).isPresent();
  }

  /**
   * Resolves the public contribution for a match admitted by the caller in the same snapshot.
   *
   * @param matchId currently consultable match identity
   * @return exact contributed identity/address when publicly permitted
   */
  public Optional<Link> readForConsultableMatch(UUID matchId) {
    return available(store.activeLinks(Set.of(matchId))).findFirst();
  }

  /** Match detail and notification eligibility must agree even for previously stored links. */
  private static Stream<Link> available(List<Link> candidates) {
    return candidates.stream().filter(link -> new StreamAddress(link.address()).isPublishable());
  }

  /** Active candidate, without historical addresses or attribution. */
  public record Link(UUID matchId, UUID contributionId, String address) {}

  /** F07 visits only publishable candidates, even when none qualify on a full database page. */
  public record ActiveMatches(List<UUID> matchIds, UUID nextAfter) {
    /** Advance by the last visited row, independently of how many links passed validation. */
    public static ActiveMatches from(List<Link> page, int limit) {
      return new ActiveMatches(
          available(page).map(Link::matchId).toList(),
          page.size() == limit ? page.getLast().matchId() : null);
    }
  }
}
