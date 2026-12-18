package com.blockout.collector.acquisition.application;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import java.util.function.Predicate;

/** Reads the eligible competition publications of one provider in an admitted passage. */
public interface CompetitionPassage {
  /** Registers a frozen sporting scope before the passage reads any publication. */
  void add(Target target);

  /** Includes a conditional table in read ordering when it can use a separate publication. */
  default void groupConditionalStandings(Target target) {}

  /** Starts provider activity after selection, before any catalog can consume a publication. */
  default void start(boolean periodic) {}

  /** Releases passage activity after the closure attempt, including exceptional exits. */
  default void finish() {}

  /** Consumes an already qualified discovery page without repeating the supplier read. */
  void reuse(PageRead page);

  /** Executes the remaining eligible supplier reads and consumes their observations. */
  void collect(boolean periodic, Predicate<Target> present);

  /** Reports any evidence accumulated across multiple reads of the same scope. */
  default void flushEvidence() {}
}
