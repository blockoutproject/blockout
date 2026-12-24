package com.blockout.collector.acquisition.application;

import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Entries;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Qualification;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Read;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** One official competition source, using the same client across discovery and sporting reads. */
public interface CompetitionSource {
  CollectionFamilyEnum family();

  /** A provider with its own dispatcher takes exclusive responsibility for these families. */
  boolean schedules(CollectionFamilyEnum family);

  /** Ordinary work can only use sources whose reads run on the common scheduler. */
  static Ordinary ordinary(
      Map<CollectionProviderEnum, CompetitionSource> sources, CollectionProviderEnum provider) {
    if (sources.get(provider) instanceof Ordinary source) {
      return source;
    }
    throw new IllegalArgumentException("Unsupported ordinary competition provider");
  }

  /** Sources polled by the common scheduler execute their admitted passage synchronously. */
  interface Ordinary extends CompetitionSource {
    @Override
    default boolean schedules(CollectionFamilyEnum family) {
      return false;
    }

    /** Reports each entry independently, including incomplete reads with usable neighbors. */
    void currentEntries(Entries entries);

    /** Interprets the exact candidate frozen at admission, including redirected context. */
    Qualification qualify(CollectionBackend.Candidate candidate);

    /** Shares qualified pages synchronously with admitted scopes under the original read token. */
    Read catalog(
        CollectionBackend.Target target,
        boolean verifiedHistorical,
        LongSupplier nextOrdinal,
        Consumer<PageRead> consume);

    /** Creates fresh publication groups for one admitted passage, before any provider read. */
    CompetitionPassage passage(PassageObservations observations, LongSupplier nextOrdinal);
  }
}
