package com.blockout.backend.following.infrastructure;

import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Team relations and combined F06 eligibility reads, with no sporting presentation copies. */
interface TeamFollowRepository extends JpaRepository<TeamFollowEntity, UUID> {
  /**
   * Counts retained relations for the exact target, independently of current presentation.
   *
   * @param teamId original team identity already admitted by the application owner
   * @return number of persisted distinct owner/target relationships
   */
  long countByTeamId(UUID teamId);

  /**
   * Deletes every original-owner row, including hidden entries, under its account lock.
   *
   * @param accountId locked original lifecycle
   */
  @Modifying
  @Query("DELETE FROM TeamFollowEntity e WHERE e.accountId = :accountId")
  void erase(UUID accountId);

  /**
   * Checks one exact owner/target pair without resolving replacements.
   *
   * @param accountId original account
   * @param teamId exact target
   * @return whether the relation currently exists
   */
  boolean existsByAccountIdAndTeamId(UUID accountId, UUID teamId);

  /**
   * Deletes only this pair; the caller holds the original account lock.
   *
   * @param accountId locked original account
   * @param teamId exact target
   */
  void deleteByAccountIdAndTeamId(UUID accountId, UUID teamId);

  /**
   * Selects each account once across overlapping team and pool follows.
   *
   * @param homeTeamId current home team
   * @param awayTeamId current away team
   * @param poolId current match pool
   * @return distinct follower account IDs
   */
  @Query(
      """
      SELECT t.accountId FROM TeamFollowEntity t
      WHERE t.teamId IN (:homeTeamId, :awayTeamId)
      UNION
      SELECT p.accountId FROM PoolFollowEntity p
      WHERE p.poolId = :poolId
      """)
  Set<UUID> recipientsForMatch(UUID homeTeamId, UUID awayTeamId, UUID poolId);

  /**
   * Checks either origin type without loading relations or materializing the audience.
   *
   * @param accountId original selected account
   * @param homeTeamId admitted current home team
   * @param awayTeamId admitted current away team
   * @param poolId admitted current pool
   * @return whether the selected account follows either team or the pool
   */
  @Query(
      """
      SELECT EXISTS (
        SELECT 1 FROM TeamFollowEntity t
        WHERE t.accountId = :accountId AND t.teamId IN (:homeTeamId, :awayTeamId)
      ) OR EXISTS (
        SELECT 1 FROM PoolFollowEntity p
        WHERE p.accountId = :accountId AND p.poolId = :poolId
      )
      """)
  boolean followsMatch(UUID accountId, UUID homeTeamId, UUID awayTeamId, UUID poolId);
}
