package com.blockout.backend.accounts.infrastructure;

import com.blockout.backend.accounts.application.AccountStore.PhotoReference;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

/** Native Spring Data queries for exact account identities and original-row locking. */
interface AccountRepository extends JpaRepository<AccountEntity, UUID> {
  /** Current scalar attribution; no provider identity or private profile content. */
  interface Name {
    UUID getId();

    String getUsername();
  }

  /**
   * Loads names for one bounded original-account selection without profile/photo hydration.
   *
   * @param ids original lifecycles
   * @return existing scalar names
   */
  @Query("SELECT a.id AS id, a.username AS username FROM AccountEntity a WHERE a.id IN :ids")
  java.util.List<Name> findNames(java.util.Set<UUID> ids);

  /**
   * Projects the exact principal's lifecycle without adding a profile to the persistence context.
   *
   * @param issuer exact validated issuer
   * @param subject exact validated subject
   * @return currently established business UUID
   */
  @Query("SELECT a.id FROM AccountEntity a WHERE a.issuer = :issuer AND a.subject = :subject")
  Optional<UUID> findIdByIssuerAndSubject(String issuer, String subject);

  /**
   * Finds only the exact provider principal, never an email-derived identity.
   *
   * @param issuer exact validated issuer
   * @param subject exact validated subject
   * @return currently established account
   */
  Optional<AccountEntity> findByIssuerAndSubject(String issuer, String subject);

  @Transactional(readOnly = true)
  Optional<PhotoReference> findByIdAndIssuerAndSubjectAndPhotoKeyIsNotNull(
      UUID id, String issuer, String subject);

  /**
   * Acquires the original row's write lock in the active transaction.
   *
   * @param id original business UUID
   * @return locked original row, or empty after erasure
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT a FROM AccountEntity a WHERE a.id = :id")
  Optional<AccountEntity> findByIdForUpdate(UUID id);
}
