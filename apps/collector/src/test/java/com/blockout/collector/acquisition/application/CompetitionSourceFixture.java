package com.blockout.collector.acquisition.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import com.blockout.collector.acquisition.lnv.LnvAcquisition;
import com.blockout.collector.acquisition.lnv.LnvDiscovery;
import com.blockout.collector.acquisition.lnv.LnvSourceDiscovery;
import com.blockout.collector.config.AcquisitionConfiguration;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** Uses production routing with controlled page and publication readers. */
public final class CompetitionSourceFixture {
  private CompetitionSourceFixture() {}

  public static DiscoverSeasonSources discovery(
      ProviderPages lnv, CollectionBackend backend, CollectorLifecycle lifecycle, Clock clock) {
    return new DiscoverSeasonSources(
        sources(lnv, mock(LnvAcquisition.class), lifecycle, clock), backend, lifecycle, clock);
  }

  public static Map<CollectionProviderEnum, CompetitionSource> sources(
      ProviderPages pages, LnvAcquisition lnv, CollectorLifecycle lifecycle, Clock clock) {
    return AcquisitionConfiguration.competitionSources(
        null, new LnvSourceDiscovery(pages, new LnvDiscovery(), clock, lifecycle, lnv));
  }

  /** Supplies normalized facts to the real passage for backend tests with synthetic FFVB scopes. */
  @FunctionalInterface
  interface Sample {
    void submit(PassageObservations observations, Target target, long ordinal);
  }

  static Map<CollectionProviderEnum, CompetitionSource> synthetic(Sample sample) {
    CompetitionSource.Ordinary source = mock(CompetitionSource.Ordinary.class);
    when(source.family()).thenReturn(CollectionFamilyEnum.FFVB);
    when(source.catalog(any(), anyBoolean(), any(), any()))
        .thenThrow(new IllegalStateException("Synthetic unavailable discovery"));
    when(source.passage(any(), any()))
        .thenAnswer(call -> passage(sample, call.getArgument(0), call.getArgument(1)));
    return Map.of(CollectionProviderEnum.FFVB, source);
  }

  private static CompetitionPassage passage(
      Sample sample, PassageObservations observations, LongSupplier nextOrdinal) {
    return new CompetitionPassage() {
      private final List<Target> targets = new ArrayList<>();

      @Override
      public void add(Target target) {
        targets.add(target);
      }

      @Override
      public void reuse(PageRead page) {
        throw new AssertionError("Synthetic observations have no discovery page");
      }

      @Override
      public void collect(boolean periodic, Predicate<Target> present) {
        for (Target target : targets) {
          if (present.test(target)) {
            sample.submit(observations, target, nextOrdinal.getAsLong());
          }
        }
      }
    };
  }

  static ProviderPages unavailableCatalogs() {
    ProviderPages pages = mock(ProviderPages.class);
    when(pages.page(any())).thenThrow(new IllegalStateException("Synthetic unavailable discovery"));
    return pages;
  }
}
