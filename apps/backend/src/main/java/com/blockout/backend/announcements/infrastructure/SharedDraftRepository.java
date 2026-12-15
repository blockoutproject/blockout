package com.blockout.backend.announcements.infrastructure;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The slot is created once by the migration and is never deleted. */
public interface SharedDraftRepository extends Repository<SharedDraftEntity, Integer> {
  String CURRENT_SELECT = "SELECT d FROM SharedDraftEntity d WHERE d.id = 1";

  @Query(CURRENT_SELECT)
  SharedDraftEntity current();

  @Transactional(propagation = Propagation.MANDATORY)
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(CURRENT_SELECT)
  SharedDraftEntity currentForUpdate();
}
