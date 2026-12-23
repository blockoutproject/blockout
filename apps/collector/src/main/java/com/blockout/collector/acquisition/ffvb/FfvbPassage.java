package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CompetitionPassage;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderObservation;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
import com.blockout.collector.acquisition.ffvb.FfvbPage.ExportForm;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** Groups only admitted scopes by complete URL. Decoded content lives for one read. */
@RequiredArgsConstructor
final class FfvbPassage implements CompetitionPassage {
  private final ProviderHttpClient http;
  private final PassageObservations observations;
  private final LongSupplier nextOrdinal;
  private final Clock clock;
  private final MeterRegistry meters;
  private final Map<URI, List<Target>> pending = new LinkedHashMap<>();
  private final Map<UUID, Target> conditional = new HashMap<>();

  @Override
  public void add(Target target) {
    pending
        .computeIfAbsent(FfvbPage.complete(target.url()), ignored -> new ArrayList<>())
        .add(target);
  }

  @Override
  public void groupConditionalStandings(Target target) {
    conditional.put(target.poolId(), target);
  }

  @Override
  public void reuse(PageRead page) {
    List<Target> targets = pending.remove(page.url());
    if (targets != null) {
      publish(page, targets);
    }
  }

  @Override
  public void collect(boolean periodic, Predicate<Target> present) {
    for (Map.Entry<URI, List<Target>> entry : pending.entrySet()) {
      List<Target> targets = entry.getValue().stream().filter(present).toList();
      if (targets.isEmpty()) {
        continue;
      }
      URI url = entry.getKey();
      long ordinal = nextOrdinal.getAsLong();
      PageRead page;
      try {
        FfvbPage.calendarFields(url);
        page = PageRead.read(http, url, () -> ordinal, clock, FfvbPage::parse);
      } catch (CancellationException stopped) {
        throw stopped;
      } catch (RuntimeException failure) {
        targets.forEach(target -> observations.acquisitionFailed(target, ordinal, failure));
        continue;
      }
      publish(page, targets);
    }
  }

  private void publish(PageRead page, List<Target> targets) {
    FfvbCalendar calendar;
    try {
      calendar = new FfvbCalendar(page.document(), page.url());
    } catch (RuntimeException failure) {
      targets.forEach(target -> observations.acquisitionFailed(target, page.ordinal(), failure));
      return;
    }
    boolean grouped = targets.stream().map(Target::poolId).distinct().limit(2).count() > 1;
    meters.counter("collection.ffvb.publication", "grouped", Boolean.toString(grouped)).increment();
    List<Target> deferred = new ArrayList<>();
    for (Target target : targets) {
      if (target.kind() != CollectionTargetKindEnum.CALENDAR) {
        continue;
      }
      try {
        if (calendar.needsExport(target)) {
          deferred.add(target);
          continue;
        }
      } catch (RuntimeException failure) {
        observations.acquisitionFailed(target, page.ordinal(), failure);
        continue;
      }
      submit(target, page, calendar, null);
    }
    for (Target target : targets) {
      if (target.kind() == CollectionTargetKindEnum.STANDINGS) {
        standings(target, page, calendar);
      }
    }
    if (!deferred.isEmpty()) {
      ProviderObservation<FfvbExport> export = export(page);
      deferred.forEach(target -> submit(target, page, calendar, export));
    }
  }

  private void submit(
      Target target,
      PageRead page,
      FfvbCalendar calendar,
      @Nullable ProviderObservation<FfvbExport> export) {
    Calendar facts;
    try {
      facts = calendar.calendar(target, export == null ? null : export.observation());
    } catch (RuntimeException failure) {
      observations.acquisitionFailed(target, page.ordinal(), failure);
      return;
    }
    observations.submitCalendar(
        target,
        page.ordinal(),
        facts,
        export == null ? page.observedAt() : export.observedAt(),
        () -> {
          Target table = conditional.remove(target.poolId());
          if (table != null) {
            standings(table, page, calendar);
          }
        });
  }

  private void standings(Target target, PageRead page, FfvbCalendar calendar) {
    observations.collectStandings(
        target,
        page.ordinal(),
        scope -> new ProviderObservation<>(calendar.standings(scope), page.observedAt()));
  }

  /** One shared attempt. Missing support must not discard independently attributable HTML rows. */
  private @Nullable ProviderObservation<FfvbExport> export(PageRead page) {
    String outcome = "unavailable";
    try {
      ExportForm form = FfvbPage.export(page.document(), page.url());
      outcome = "failed";
      ProviderResponse response = http.postExport(form.action(), form.fields(), FfvbPage.CHARSET);
      Instant received = clock.instant();
      if (!form.action().equals(response.url())) {
        throw new FfvbAcquisitionException("Unexpected FFVB export destination");
      }
      FfvbExport export =
          FfvbExport.read(response.body(), FfvbPage.fields(page.url()).get("codent"));
      outcome = "success";
      return new ProviderObservation<>(export, received);
    } catch (CancellationException stopped) {
      throw stopped;
    } catch (RuntimeException failure) {
      return null;
    } finally {
      meters.counter("collection.ffvb.export", "outcome", outcome).increment();
    }
  }
}
