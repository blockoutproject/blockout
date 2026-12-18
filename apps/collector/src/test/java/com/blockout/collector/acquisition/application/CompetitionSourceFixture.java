package com.blockout.collector.acquisition.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.ffvb.FfvbAcquisition;
import com.blockout.collector.acquisition.ffvb.FfvbDiscovery;
import com.blockout.collector.acquisition.ffvb.FfvbPassageActivity;
import com.blockout.collector.acquisition.ffvb.FfvbSourceDiscovery;
import com.blockout.collector.acquisition.lnv.LnvAcquisition;
import com.blockout.collector.acquisition.lnv.LnvDiscovery;
import com.blockout.collector.acquisition.lnv.LnvSourceDiscovery;
import com.blockout.collector.config.AcquisitionConfiguration;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import java.time.Clock;
import java.util.Map;

/** Uses production routing with controlled page and publication readers. */
public final class CompetitionSourceFixture {
  private CompetitionSourceFixture() {}

  public static DiscoverSeasonSources discovery(
      ProviderPages ffvb,
      ProviderPages lnv,
      CollectionBackend backend,
      CollectorLifecycle lifecycle,
      Clock clock) {
    return new DiscoverSeasonSources(
        AcquisitionConfiguration.competitionSources(
            new FfvbSourceDiscovery(
                ffvb,
                new FfvbDiscovery(),
                clock,
                lifecycle,
                mock(FfvbAcquisition.class),
                new FfvbPassageActivity()),
            new LnvSourceDiscovery(
                lnv, new LnvDiscovery(), clock, lifecycle, mock(LnvAcquisition.class))),
        backend,
        lifecycle,
        clock);
  }

  public static Map<CollectionProviderEnum, CompetitionSource> sources(
      ProviderPages pages,
      FfvbAcquisition ffvb,
      LnvAcquisition lnv,
      CollectorLifecycle lifecycle,
      Clock clock,
      FfvbPassageActivity activity) {
    return AcquisitionConfiguration.competitionSources(
        new FfvbSourceDiscovery(pages, new FfvbDiscovery(), clock, lifecycle, ffvb, activity),
        new LnvSourceDiscovery(pages, new LnvDiscovery(), clock, lifecycle, lnv));
  }

  static ProviderPages unavailableCatalogs() {
    ProviderPages pages = mock(ProviderPages.class);
    when(pages.page(any())).thenThrow(new IllegalStateException("Synthetic unavailable discovery"));
    return pages;
  }
}
