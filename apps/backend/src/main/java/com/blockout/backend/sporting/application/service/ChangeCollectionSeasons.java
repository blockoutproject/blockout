package com.blockout.backend.sporting.application.service;

import com.blockout.backend.sporting.application.exception.SportingResourceNotFoundException;
import com.blockout.backend.sporting.application.model.SportingViews;
import com.blockout.backend.sporting.application.model.SportingViews.SeasonView;
import com.blockout.backend.sporting.application.port.SportingStore;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Establishes the one canonical season reused by F01; it never infers lifecycle from a match. */
@Service
@RequiredArgsConstructor
public class ChangeCollectionSeasons {
  private final SportingStore store;

  /**
   * Locks the same canonical season used by classification and terminal acquisition closure.
   *
   * @param id canonical season identity; caller has already acquired its runtime fence
   * @return current lifecycle held through the caller transaction
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public SportingViews.CollectionSeasonView lockCollectionState(UUID id) {
    store.lockSeason(id);
    return collectionState(id);
  }

  /** Holds the current lifecycle for admission under a shared season lock. */
  @Transactional(propagation = Propagation.MANDATORY)
  public SportingViews.CollectionSeasonView lockCollectionStateForShare(UUID id) {
    lockShared(id);
    return collectionState(id);
  }

  /** Guards an admitted write against season-wide changes without checking its lifecycle. */
  @Transactional(propagation = Propagation.MANDATORY)
  public void lockShared(UUID id) {
    store.lockSeasonForShare(id);
  }

  private SportingViews.CollectionSeasonView collectionState(UUID id) {
    return store.collectionSeason(id).orElseThrow(SportingResourceNotFoundException::new);
  }

  /**
   * Activates a season within the caller's already locked open-season transaction.
   *
   * @param id season whose lifecycle was checked before the authorized mutation
   * @return current active lifecycle
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public SportingViews.CollectionSeasonView activateCollectionSeason(UUID id) {
    return store.activateCollectionSeason(id);
  }

  /**
   * Persists terminal acquisition closure inside the already authorized caller transaction.
   *
   * @param id canonical open season held exclusively by the caller
   * @return terminal lifecycle
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public SportingViews.CollectionSeasonView closeCollectionSeason(UUID id) {
    return store.closeCollectionSeason(id);
  }

  /**
   * Reuses an explicitly qualified sporting year; concurrent creation is protected by uniqueness.
   *
   * @param startYear qualified year within the source contract's safe-integer range
   * @return canonical identity, without reopening or changing acquisition lifecycle
   */
  @Transactional
  public SeasonView getOrCreate(long startYear) {
    return store
        .seasonByYear(startYear)
        .orElseGet(() -> store.createSeason(startYear, startYear + "/" + (startYear + 1)));
  }
}
