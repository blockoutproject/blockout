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
import com.blockout.collector.acquisition.application.ProviderPages;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.acquisition.ffvb.FfvbDiscovery.NavigationLink;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.jsoup.nodes.Document;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

/** Traverses official FFVB entries and bound catalogs through the shared FFVB transport. */
@Component
@ConditionalOnBooleanProperty("blockout.acquisition.ffvb-enabled")
public final class FfvbSourceDiscovery implements CompetitionSource {
  /** Official entry and the competition scope attested by that entry. */
  public record Entry(CollectionSourceScopeEnum scope, URI url) {}

  /** Fixed official roots for ordinary discovery. */
  public static final List<Entry> ENTRIES =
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

  private final ProviderPages http;
  private final FfvbDiscovery parser;
  private final Clock clock;
  private final Runnable requireActive;
  private final FfvbAcquisition reader;
  private final FfvbPassageActivity activity;

  public FfvbSourceDiscovery(
      @Qualifier("ffvbProviderClient") ProviderPages http,
      FfvbDiscovery parser,
      Clock clock,
      CollectorLifecycle lifecycle,
      FfvbAcquisition reader,
      FfvbPassageActivity activity) {
    this.http = http;
    this.parser = parser;
    this.clock = clock;
    this.requireActive = lifecycle::requireActive;
    this.reader = reader;
    this.activity = activity;
  }

  @Override
  public CollectionFamilyEnum family() {
    return CollectionFamilyEnum.FFVB;
  }

  @Override
  public CompetitionPassage passage(PassageObservations observations, LongSupplier nextOrdinal) {
    return new FfvbPublications(reader, observations, requireActive, nextOrdinal, activity);
  }

  @Override
  public void currentEntries(Entries entries) {
    for (Entry entry : ENTRIES) {
      boolean usable = currentEntry(entry, entries);
      entries.report("ffvb-" + entry.scope().getValue(), usable);
    }
  }

  /**
   * Reads published current FFVB menus and submits only a uniquely evidenced sporting year.
   *
   * @param entry one fixed official current entry, never an archive crawl root
   * @return whether the entry yielded qualified evidence without an unreadable branch; a leaf must
   *     have attributable catalog context or native navigation
   */
  private boolean currentEntry(Entry entry, Entries entries) {
    boolean usable = false;
    boolean complete = true;
    try {
      requireActive.run();
      ProviderResponse root = http.currentEntryPage(entry.url());
      Set<URI> seen = new LinkedHashSet<>();
      ArrayDeque<NavigationLink> pending =
          new ArrayDeque<>(
              parser.publishedNavigation(FfvbPage.document(root.body(), root.url())).stream()
                  .filter(NavigationLink::isNavigation)
                  .toList());
      while (!pending.isEmpty()) {
        NavigationLink candidate = pending.removeFirst();
        if (!seen.add(candidate.target())) {
          continue;
        }
        if (seen.size() > 512) {
          throw new IllegalArgumentException("Discovery navigation bound");
        }
        requireActive.run();
        try {
          ProviderResponse source = http.currentEntryPage(candidate.target());
          Document page = FfvbPage.document(source.body(), source.url());
          List<NavigationLink> links = parser.publishedNavigation(page);
          List<String> organizers =
              links.stream()
                  .map(NavigationLink::organizerReference)
                  .filter(Objects::nonNull)
                  .distinct()
                  .toList();
          List<String> seasons =
              links.stream()
                  .map(NavigationLink::seasonLabel)
                  .filter(Objects::nonNull)
                  .distinct()
                  .toList();
          List<NavigationLink> navigation =
              links.stream().filter(NavigationLink::isNavigation).toList();
          if (!organizers.isEmpty() && seasons.size() == 1) {
            for (String organizer : organizers) {
              try {
                FfvbDiscovery.Catalog catalog = parser.parse(page, seasons.getFirst(), organizer);
                complete &= catalog.pageComplete();
                if (catalog.seasonal() && (catalog.pageComplete() || !catalog.pools().isEmpty())) {
                  boolean accepted =
                      entries.propose(
                          new Source(
                              organizer,
                              seasons.getFirst(),
                              source.url(),
                              displayName(
                                  entry.scope(), candidate, organizer, organizers.size() == 1)),
                          entry.url(),
                          entry.scope());
                  usable |= accepted;
                  complete &= accepted;
                }
              } catch (FfvbAcquisitionException unsupported) {
                complete = false;
              }
            }
          } else if (navigation.isEmpty()) {
            complete = false;
          }
          pending.addAll(navigation);
        } catch (RuntimeException failure) {
          complete = false;
          entries.failed(failure);
        }
      }
    } catch (RuntimeException failure) {
      complete = false;
      entries.failed(failure);
    }
    return usable && complete;
  }

  /**
   * Uses a visible league or committee name only when the link or its resolved menu identifies the
   * organizer. Generic navigation and multi-organizer headings supply no display name.
   */
  private String displayName(
      CollectionSourceScopeEnum scope, NavigationLink link, String organizer, boolean singleMenu) {
    if (scope == CollectionSourceScopeEnum.NATIONAL) {
      return "Championnats nationaux";
    }
    String linkedOrganizer = link.organizerReference();
    if (!(organizer.equals(linkedOrganizer) || linkedOrganizer == null && singleMenu)) {
      return null;
    }
    String prefix = scope == CollectionSourceScopeEnum.REGIONAL ? "ligue " : "comité ";
    List<String> names =
        link.labels().stream()
            .filter(
                label -> label.length() <= 160 && label.toLowerCase(Locale.ROOT).startsWith(prefix))
            .distinct()
            .limit(2)
            .toList();
    return names.size() == 1 ? names.getFirst() : null;
  }

  /**
   * Qualifies an admitted historical candidate from its own complete seasonal catalog.
   *
   * @param candidate retained season, organizer and root
   * @return qualification evidence for the caller's terminal handoff
   */
  @Override
  public Qualification qualify(CollectionBackend.Candidate candidate) {
    Read read =
        catalog(
            candidate.candidateUrl(),
            candidate.seasonLabel(),
            candidate.organizerReference(),
            () -> 0,
            ignored -> {});
    if (!read.catalog().complete()) {
      return new Qualification(
          SourceValidationStateEnum.INVALID,
          null,
          "Incomplete FFVB catalog",
          URI.create("urn:blockout:acquisition:structure"));
    }
    return new Qualification(
        SourceValidationStateEnum.QUALIFIED, candidate.seasonLabel(), null, null);
  }

  @Override
  public Read catalog(
      CollectionBackend.Target target,
      boolean verifiedHistorical,
      LongSupplier nextOrdinal,
      Consumer<PageRead> consume) {
    return catalog(
        target.url(), target.seasonLabel(), target.organizerReference(), nextOrdinal, consume);
  }

  /**
   * Reads a bound seasonal catalog and makes decoded pages available to already admitted scopes.
   *
   * @param root qualified root for the binding
   * @param season expected season
   * @param organizer expected organizer
   * @param nextOrdinal allocator invoked before each page read
   * @param consume synchronous consumer of a page and its original read token
   * @return usable pools with actual coverage and first failure attribution
   */
  private Read catalog(
      URI root,
      String season,
      String organizer,
      LongSupplier nextOrdinal,
      Consumer<PageRead> consume) {
    parser.requireContext(root, season, organizer);
    ArrayDeque<URI> pending = new ArrayDeque<>(List.of(root));
    Set<URI> visited = new LinkedHashSet<>();
    FfvbDiscovery.Catalog catalog = new FfvbDiscovery.Catalog();
    int navigationReads = 0;
    RuntimeException firstFailure = null;
    Instant observedAt = clock.instant();
    while (!pending.isEmpty()) {
      URI url = pending.removeFirst();
      if (!visited.add(url)) {
        continue;
      }
      if (++navigationReads > 512) {
        throw new FfvbAcquisitionException("FFVB discovery exceeds bounded navigation");
      }
      requireActive.run();
      try {
        PageRead read = PageRead.read(http, url, nextOrdinal, clock, FfvbPage::document);
        observedAt = read.observedAt();
        parser.requireContext(read.url(), season, organizer);
        consume.accept(read);
        pending.addAll(parser.read(read.document(), season, organizer, catalog));
        if (catalog.pageComplete()) {
          visited.add(read.url());
        } else if (firstFailure == null) {
          firstFailure = new FfvbAcquisitionException(catalog.pageFailure());
        }
      } catch (CollectionBackendFailure failure) {
        throw failure;
      } catch (RuntimeException failure) {
        observedAt = clock.instant();
        if (firstFailure == null) {
          firstFailure = failure;
        }
      }
    }
    if (!catalog.seasonal()) {
      if (firstFailure != null) {
        throw firstFailure;
      }
      throw new FfvbAcquisitionException("No qualified FFVB catalog");
    }
    return new Read(
        new SportingObservation.Catalog(firstFailure == null, catalog.pools()),
        observedAt,
        firstFailure);
  }
}
