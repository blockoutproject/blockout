package com.blockout.backend.accounts.infrastructure;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** PostgreSQL owns daily uniqueness and cascade deletion on account erasure. */
@Entity
@Table(name = "account_daily_presence")
@IdClass(AccountDailyPresenceEntity.Key.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class AccountDailyPresenceEntity {
  @Id
  @Column(nullable = false, updatable = false)
  private LocalDate observedOn;

  @Id
  @Column(nullable = false, updatable = false)
  private UUID accountId;

  record Key(LocalDate observedOn, UUID accountId) {}
}
