package com.blockout.collector.acquisition.application;

import com.blockout.collector.acquisition.application.CollectionBackend.Publication;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import java.net.URI;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/** Reads the eligible competition publications of one provider in an admitted passage. */
public interface CompetitionPassage {
  /** Registers a frozen sporting scope before the passage reads any publication. */
  void add(Target target);

  /** Includes a conditional table in read ordering when it can use a separate publication. */
  default void groupConditionalStandings(Target target) {}

  /** Providers may defer discovery until their independent groups are ready. */
  default void discover(Target target, Runnable read) {
    read.run();
  }

  /** Releases a provider's active passage after closure, refusal or interruption. */
  default void finish() {}

  /** Consumes an already qualified discovery page without repeating the supplier read. */
  void reuse(PageRead page);

  /** Checks an accepted catalogue pair using only reads already admitted to this passage. */
  default Optional<Publication> verifyPublication(UUID poolId, URI individual, URI shared) {
    return Optional.empty();
  }

  /** Executes the remaining eligible supplier reads and consumes their observations. */
  void collect(boolean periodic, Predicate<Target> present);

  /** Reports any evidence accumulated across multiple reads of the same scope. */
  default void flushEvidence() {}
}
