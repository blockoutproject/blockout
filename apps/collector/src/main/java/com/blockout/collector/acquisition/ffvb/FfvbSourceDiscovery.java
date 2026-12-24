package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.CompetitionSource;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Entries;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Qualification;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Read;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Source;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.jspecify.annotations.Nullable;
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
  private static final Duration RETRY = Duration.ofMinutes(30);

  private record Refresh(Instant due, Duration interval) {}

  private final Map<Entry, Refresh> nextRefresh = new HashMap<>();
  private final ProviderHttpClient http;
  private final CollectorLifecycle lifecycle;
  private final Clock clock;
  private final MeterRegistry meters;

  public FfvbSourceDiscovery(
      @Qualifier("ffvbProviderClient") ProviderHttpClient http,
      CollectorLifecycle lifecycle,
      Clock clock,
      MeterRegistry meters) {
    this.http = http;
    this.lifecycle = lifecycle;
    this.clock = clock;
    this.meters = meters;
  }

  @Override
  public CollectionFamilyEnum family() {
    return CollectionFamilyEnum.FFVB;
  }

  @Override
  public boolean schedules(CollectionFamilyEnum family) {
    return family == CollectionFamilyEnum.FFVB || family == CollectionFamilyEnum.CLUB_SHEETS;
  }

  @Override
  public FfvbPassage passage(PassageObservations observations, LongSupplier nextOrdinal) {
    return new FfvbPassage(http, observations, nextOrdinal, clock, meters);
  }

  @Override
  public void currentEntries(Entries entries) {
    for (Directory directory : directories(entries, clock.instant())) {
      boolean complete;
      do {
        complete = directory.next();
      } while (!complete);
    }
  }

  /** Keep the original deadline during a walk. Only a finished directory moves its next visit. */
  List<Directory> directories(Entries entries, Instant now) {
    List<Directory> ready = new ArrayList<>();
    for (int i = 0; i < ENTRIES.size(); i++) {
      Entry entry = ENTRIES.get(i);
      Duration initial = SWEEP.dividedBy(ENTRIES.size()).multipliedBy(i + 1);
      Refresh refresh = nextRefresh.computeIfAbsent(entry, ignored -> new Refresh(now, initial));
      if (!refresh.due().isAfter(now)) {
        ready.add(new Directory(entry, entries, refresh));
      }
    }
    return ready;
  }

  /** Only paths, their published context and the first diagnostic survive a scheduling turn. */
  final class Directory {
    private final Entry entry;
    private final Entries entries;
    private final Refresh refresh;
    private final Links links;
    private boolean accepted;
    private boolean complete = true;
    private @Nullable RuntimeException firstFailure;

    private Directory(Entry entry, Entries entries, Refresh refresh) {
      this.entry = entry;
      this.entries = entries;
      this.refresh = refresh;
      links = new Links(new Link(entry.url(), "", null, null));
    }

    URI url() {
      return links.first().url();
    }

    Instant due() {
      return refresh.due();
    }

    /** Read one directory, frame or menu. A local refusal leaves the current link pending. */
    boolean next() {
      lifecycle.requireActive();
      Link link = links.first();
      try {
        if (link.url().equals(entry.url())) {
          readRoot();
        } else {
          readMenu(link);
        }
      } catch (CancellationException | PermitUnavailable stopped) {
        throw stopped;
      } catch (RuntimeException failure) {
        if (failure instanceof CollectionBackendFailure backend) {
          lifecycle.inspectConflict(backend);
        }
        if (firstFailure == null) {
          firstFailure = failure;
        }
      }
      if (!links.finish(link.url())) {
        return false;
      }
      // Entries is shared by the three walks. Report each diagnostic with its own summary.
      if (firstFailure != null) {
        entries.failed(firstFailure);
      }
      boolean usable = accepted && complete && firstFailure == null;
      Duration delay = usable ? refresh.interval() : RETRY;
      nextRefresh.put(
          entry, new Refresh(clock.instant().plus(delay), usable ? SWEEP : refresh.interval()));
      entries.report("ffvb-" + entry.scope().getValue(), usable);
      return true;
    }

    private void readRoot() {
      ProviderResponse root = http.currentEntryPage(entry.url());
      if (!entry.url().equals(root.url())) {
        throw FfvbCatalog.invalid();
      }
      FfvbCatalog directory = new FfvbCatalog(null, null);
      links.follow(directory.navigation(FfvbPage.parse(root.body(), root.url())));
      complete = directory.pageComplete();
    }

    private void readMenu(Link link) {
      FfvbCatalog catalog = new FfvbCatalog(link.organizer(), link.season());
      catalog.check(link.url());
      ProviderResponse response = http.currentEntryPage(link.url());
      catalog.check(response.url());
      List<Link> children = catalog.readMenu(FfvbPage.parse(response.body(), response.url()));
      complete &= catalog.pageComplete();
      if (!catalog.menuFound()) {
        links.follow(children);
      } else if (catalog.pageComplete() || !catalog.pools().isEmpty()) {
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
    }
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
      Read read = traversal(candidate).complete(() -> 0, ignored -> {});
      return qualification(candidate, read);
    } catch (FfvbAcquisitionException invalid) {
      return new Qualification(invalid, invalid.getMessage());
    }
  }

  Qualification qualification(CollectionBackend.Candidate candidate, Read read) {
    if (read.catalog().complete()) {
      return new Qualification(
          SourceValidationStateEnum.QUALIFIED, candidate.seasonLabel(), null, null);
    }
    return new Qualification(
        SourceValidationStateEnum.INVALID, null, "Incomplete FFVB catalogue", read.reasonType());
  }

  @Override
  public Read catalog(
      CollectionBackend.Target target,
      boolean verifiedHistorical,
      LongSupplier nextOrdinal,
      Consumer<PageRead> consume) {
    return traversal(target).complete(nextOrdinal, consume);
  }

  Traversal traversal(CollectionBackend.Target target) {
    return new Traversal(target.url(), target.organizerReference(), target.seasonLabel());
  }

  Traversal traversal(CollectionBackend.Candidate candidate) {
    return new Traversal(
        candidate.candidateUrl(), candidate.organizerReference(), candidate.seasonLabel());
  }

  /** A catalogue and a validation walk use the same source checks and read attribution. */
  final class Traversal {
    private final FfvbCatalog catalog;
    private final Links links;
    private @Nullable RuntimeException firstFailure;

    private Traversal(URI root, String organizer, String season) {
      if (organizer == null
          || organizer.isBlank()
          || season == null
          || season.isBlank()
          || FfvbPage.CALENDAR.equals(root.getRawPath())) {
        throw FfvbCatalog.invalid();
      }
      catalog = new FfvbCatalog(organizer, season);
      links = new Links(new Link(root, "", organizer, season));
    }

    URI url() {
      return links.first().url();
    }

    private Read complete(LongSupplier nextOrdinal, Consumer<PageRead> consume) {
      Read read;
      do {
        read = next(nextOrdinal, consume);
      } while (read == null);
      return read;
    }

    /** Return a result only when no other link remains. Never retain the page between reads. */
    @Nullable Read next(LongSupplier nextOrdinal, Consumer<PageRead> consume) {
      lifecycle.requireActive();
      Link link = links.first();
      Instant observedAt;
      try {
        catalog.check(link.url());
        PageRead read = PageRead.read(http, link.url(), nextOrdinal, clock, FfvbPage::parse);
        observedAt = read.observedAt();
        interpret(link, read, consume);
      } catch (CollectionBackendFailure | CancellationException | PermitUnavailable stopped) {
        throw stopped;
      } catch (RuntimeException failure) {
        observedAt = clock.instant();
        if (firstFailure == null) {
          firstFailure = failure;
        }
      }
      if (!links.finish(link.url())) {
        return null;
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

    private void interpret(Link link, PageRead read, Consumer<PageRead> consume) {
      catalog.check(read.url());
      if (FfvbPage.CALENDAR.equals(link.url().getRawPath())) {
        if (!link.url().equals(read.url()) || !catalog.menuFound()) {
          throw FfvbCatalog.invalid();
        }
        FfvbCalendar calendar = new FfvbCalendar(read.document(), read.url());
        // A verified, previously admitted pool can remain readable on a partial group page.
        consume.accept(read);
        catalog.readShared(link, calendar.groups());
      } else {
        links.follow(catalog.readMenu(read.document()));
      }
      // Only a fully interpreted redirect covers its final URL for the rest of this walk.
      if (catalog.pageComplete()) {
        if (!link.url().equals(read.url())) {
          links.cover(read.url());
        }
      } else if (firstFailure == null) {
        firstFailure = FfvbCatalog.invalid();
      }
    }
  }

  /** Preserve published order, ignore duplicates and never dequeue a link before its outcome. */
  private static final class Links {
    private final LinkedHashMap<URI, Link> pending = new LinkedHashMap<>();
    private final Set<URI> seen = new HashSet<>();

    private Links(Link root) {
      follow(List.of(root));
    }

    private Link first() {
      return pending.sequencedValues().getFirst();
    }

    private void follow(List<Link> children) {
      for (Link child : children) {
        if (seen.contains(child.url())) {
          continue;
        }
        if (seen.size() >= MAX_PAGES) {
          throw FfvbCatalog.invalid();
        }
        seen.add(child.url());
        pending.put(child.url(), child);
      }
    }

    private void cover(URI url) {
      seen.add(url);
      pending.remove(url);
    }

    private boolean finish(URI url) {
      pending.remove(url);
      return pending.isEmpty();
    }
  }
}
