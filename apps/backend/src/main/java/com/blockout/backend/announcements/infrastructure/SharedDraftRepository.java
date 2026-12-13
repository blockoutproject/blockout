package com.blockout.backend.announcements.infrastructure;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The slot is created once by the migration and is never deleted. */
public interface SharedDraftRepository extends Repository<SharedDraftEntity, Integer> {
  @Query("select d from SharedDraftEntity d where d.id = 1")
  SharedDraftEntity current();

  @Transactional(propagation = Propagation.MANDATORY)
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select d from SharedDraftEntity d where d.id = 1")
  SharedDraftEntity currentForUpdate();
}
