package com.blockout.backend.accounts.infrastructure;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Stores at most one observation per existing account and Paris day. */
interface AccountDailyPresenceRepository
    extends Repository<AccountDailyPresenceEntity, AccountDailyPresenceEntity.Key> {

  /** Selects a live account so a delayed observation cannot recreate an erased presence. */
  @Modifying
  @Query(
      """
      INSERT INTO AccountDailyPresenceEntity (observedOn, accountId)
      SELECT CAST(:observedOn AS LocalDate), a.id FROM AccountEntity a WHERE a.id = :accountId
      ON CONFLICT DO NOTHING
      """)
  void record(LocalDate observedOn, UUID accountId);

  @Modifying
  @Query("DELETE FROM AccountDailyPresenceEntity p WHERE p.observedOn < :cutoff")
  void deleteBefore(LocalDate cutoff);

  long countByObservedOn(LocalDate observedOn);
}
