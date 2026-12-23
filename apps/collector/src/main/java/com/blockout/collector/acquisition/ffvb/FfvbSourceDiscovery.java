package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.CompetitionPassage;
import com.blockout.collector.acquisition.application.CompetitionSource;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Entries;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Qualification;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Read;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Source;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.acquisition.ffvb.FfvbCatalog.Link;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.jsoup.nodes.Document;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

/** Current directories propose seasonal menus. Bound catalogues use only their retained root. */
@Component
@ConditionalOnBooleanProperty("blockout.acquisition.ffvb-enabled")
public final class FfvbSourceDiscovery implements CompetitionSource {
  record Entry(CollectionSourceScopeEnum scope, URI url) {}

  static final List<Entry> ENTRIES =
      List.of(
          new Entry(
              CollectionSourceScopeEnum.NATIONAL,
              URI.create("https://www.ffvb.org/119-37-1-Championnats-Nationaux")),
          new Entry(
              CollectionSourceScopeEnum.REGIONAL,
              URI.create("https://www.ffvb.org/120-37-1-Championnats-Regionaux")),
          new Entry(
              CollectionSourceScopeEnum.DEPARTMENTAL,
              URI.create("https://www.ffvb.org/122-37-1-Championnats-Departementaux")));

  private static final int MAX_PAGES = 512;
  private static final Duration SWEEP = Duration.ofHours(6);
  // One non-overlapping callback per provider. Failed directories remain due at the next poll.
  private final Map<Entry, Instant> nextRefresh = new HashMap<>();
  private final ProviderHttpClient http;
  private final CollectorLifecycle lifecycle;
  private final Clock clock;
  private final MeterRegistry meters;
  private final FfvbRequestBudget budget;

  public FfvbSourceDiscovery(
      @Qualifier("ffvbProviderClient") ProviderHttpClient http,
      CollectorLifecycle lifecycle,
      Clock clock,
      MeterRegistry meters,
      FfvbRequestBudget budget) {
    this.http = http;
    this.lifecycle = lifecycle;
    this.clock = clock;
    this.meters = meters;
    this.budget = budget;
  }

  @Override
  public CollectionFamilyEnum family() {
    return CollectionFamilyEnum.FFVB;
  }

  @Override
  public CompetitionPassage passage(PassageObservations observations, LongSupplier nextOrdinal) {
    return new FfvbPassage(http, observations, nextOrdinal, clock, meters, budget);
  }

  @Override
  public void currentEntries(Entries entries) {
    Instant now = clock.instant();
    for (int i = 0; i < ENTRIES.size(); i++) {
      Entry entry = ENTRIES.get(i);
      Instant due = nextRefresh.get(entry);
      if (due != null && due.isAfter(now)) {
        continue;
      }
      boolean usable = false;
      try {
        usable = current(entry, entries);
      } catch (RuntimeException failure) {
        entries.failed(failure);
      }
      if (usable) {
        // Discover every directory at startup, then distribute the first recurring sweep.
        Duration interval =
            due == null ? SWEEP.dividedBy(ENTRIES.size()).multipliedBy(i + 1) : SWEEP;
        nextRefresh.put(entry, now.plus(interval));
      }
      entries.report("ffvb-" + entry.scope().getValue(), usable);
    }
  }

  private boolean current(Entry entry, Entries entries) {
    lifecycle.requireActive();
    ProviderResponse root = http.currentEntryPage(entry.url());
    if (!entry.url().equals(root.url())) {
      throw FfvbCatalog.invalid();
    }
    FfvbCatalog directory = new FfvbCatalog(null, null);
    ArrayDeque<Link> pending =
        new ArrayDeque<>(directory.navigation(FfvbPage.parse(root.body(), root.url())));
    Set<URI> visited = new HashSet<>();
    boolean accepted = false;
    boolean complete = directory.pageComplete();
    while (!pending.isEmpty()) {
      Link link = pending.remove();
      if (!visited.add(link.url())) {
        continue;
      }
      if (visited.size() > MAX_PAGES) {
        throw FfvbCatalog.invalid();
      }
      lifecycle.requireActive();
      try {
        FfvbCatalog catalog = new FfvbCatalog(link.organizer(), link.season());
        catalog.check(link.url());
        ProviderResponse response = http.currentEntryPage(link.url());
        catalog.check(response.url());
        Document page = FfvbPage.parse(response.body(), response.url());
        List<Link> children = catalog.readMenu(page);
        complete &= catalog.pageComplete();
        if (!catalog.menuFound()) {
          pending.addAll(children);
          continue;
        }
        if (catalog.pageComplete() || !catalog.pools().isEmpty()) {
          Source source =
              new Source(
                  catalog.organizer(),
                  catalog.season(),
                  response.url(),
                  name(entry.scope(), link.label()));
          boolean proposed = entries.propose(source, entry.url(), entry.scope());
          accepted |= proposed;
          complete &= proposed;
        }
      } catch (RuntimeException failure) {
        complete = false;
        entries.failed(failure);
      }
    }
    return accepted && complete;
  }

  private static String name(CollectionSourceScopeEnum scope, String label) {
    if (scope == CollectionSourceScopeEnum.NATIONAL) {
      return "Championnats nationaux";
    }
    String prefix = scope == CollectionSourceScopeEnum.REGIONAL ? "ligue " : "comité ";
    return label.length() <= 160 && label.toLowerCase(Locale.ROOT).startsWith(prefix)
        ? label
        : null;
  }

  @Override
  public Qualification qualify(CollectionBackend.Candidate candidate) {
    try {
      Read read =
          catalog(
              candidate.candidateUrl(),
              candidate.organizerReference(),
              candidate.seasonLabel(),
              () -> 0,
              ignored -> {});
      if (read.catalog().complete()) {
        return new Qualification(
            SourceValidationStateEnum.QUALIFIED, candidate.seasonLabel(), null, null);
      }
      return new Qualification(
          SourceValidationStateEnum.INVALID, null, "Incomplete FFVB catalogue", read.reasonType());
    } catch (FfvbAcquisitionException invalid) {
      return new Qualification(invalid, invalid.getMessage());
    }
  }

  @Override
  public Read catalog(
      CollectionBackend.Target target,
      boolean verifiedHistorical,
      LongSupplier nextOrdinal,
      Consumer<PageRead> consume) {
    return catalog(
        target.url(), target.organizerReference(), target.seasonLabel(), nextOrdinal, consume);
  }

  private Read catalog(
      URI root,
      String organizer,
      String season,
      LongSupplier nextOrdinal,
      Consumer<PageRead> consume) {
    if (organizer == null
        || organizer.isBlank()
        || season == null
        || season.isBlank()
        || FfvbPage.CALENDAR.equals(root.getRawPath())) {
      throw FfvbCatalog.invalid();
    }
    FfvbCatalog catalog = new FfvbCatalog(organizer, season);
    ArrayDeque<Link> pending = new ArrayDeque<>();
    pending.add(new Link(root, "", organizer, season));
    Set<URI> visited = new HashSet<>();
    RuntimeException firstFailure = null;
    Instant observedAt = clock.instant();
    while (!pending.isEmpty()) {
      Link link = pending.remove();
      URI url = link.url();
      if (!visited.add(url)) {
        continue;
      }
      if (visited.size() > MAX_PAGES) {
        throw FfvbCatalog.invalid();
      }
      lifecycle.requireActive();
      try {
        catalog.check(url);
        PageRead read = PageRead.read(http, url, nextOrdinal, clock, FfvbPage::parse);
        observedAt = read.observedAt();
        catalog.check(read.url());
        if (FfvbPage.CALENDAR.equals(url.getRawPath())) {
          if (!url.equals(read.url()) || !catalog.menuFound()) {
            throw FfvbCatalog.invalid();
          }
          FfvbCalendar calendar = new FfvbCalendar(read.document(), read.url());
          // A verified, previously admitted pool can remain readable on a partial group page.
          consume.accept(read);
          catalog.readShared(link, calendar.groups());
        } else {
          pending.addAll(catalog.readMenu(read.document()));
        }
        // Only a fully interpreted redirect covers its final URL for the rest of this walk.
        if (catalog.pageComplete()) {
          visited.add(read.url());
        } else if (firstFailure == null) {
          firstFailure = FfvbCatalog.invalid();
        }
      } catch (CollectionBackendFailure | CancellationException failure) {
        throw failure;
      } catch (RuntimeException failure) {
        observedAt = clock.instant();
        if (firstFailure == null) {
          firstFailure = failure;
        }
      }
    }
    if (!catalog.menuFound()) {
      throw firstFailure != null ? firstFailure : FfvbCatalog.invalid();
    }
    return new Read(
        new SportingObservation.Catalog(firstFailure == null, catalog.pools()),
        observedAt,
        firstFailure,
        catalog.sharedPages());
  }
}
