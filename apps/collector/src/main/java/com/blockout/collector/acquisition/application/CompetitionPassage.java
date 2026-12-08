package com.blockout.collector.acquisition.application;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import java.util.function.Predicate;

/** Reads the eligible competition publications of one provider in an admitted passage. */
public interface CompetitionPassage {
  /** Registers a frozen sporting scope before the passage reads any publication. */
  void add(Target target);

  /** Registers a frozen table eligible only after an accepted change to a final result. */
  default void conditionalStandings(Target target) {
    throw new IllegalArgumentException(
        "Conditional standings are unsupported for " + target.provider());
  }

  /** Consumes an already qualified discovery page without repeating the supplier read. */
  void reuse(PageRead page);

  /** Executes the remaining eligible supplier reads and consumes their observations. */
  void collect(boolean periodic, Predicate<Target> present);

  /** Reports any evidence accumulated across multiple reads of the same scope. */
  default void flushEvidence() {}
}
