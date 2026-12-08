package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Qualification;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Read;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Source;
import com.blockout.collector.acquisition.application.FfvbAcquisitionException;
import com.blockout.collector.acquisition.application.ProviderPages;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.acquisition.ffvb.FfvbDiscovery.NavigationLink;
import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jsoup.nodes.Document;

/** Traverses official FFVB entries and bound catalogs through the shared FFVB transport. */
@RequiredArgsConstructor
public final class FfvbSourceDiscovery {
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

  /**
   * Reads published current FFVB menus and submits only a uniquely evidenced sporting year.
   *
   * @param entry one fixed official current entry, never an archive crawl root
   * @param propose submits each qualified source immediately and reports its acceptance
   * @param onFailure checks the current runtime after a read or a proposal fails
   * @return whether the entry yielded qualified evidence without an unreadable branch; a leaf must
   *     have attributable catalog context or native navigation
   */
  public boolean currentEntry(
      Entry entry, Predicate<Source> propose, Consumer<RuntimeException> onFailure) {
    boolean usable = false;
    boolean complete = true;
    try {
      ProviderResponse root = http.currentEntryPage(entry.url());
      Set<URI> seen = new LinkedHashSet<>();
      ArrayDeque<NavigationLink> pending =
          new ArrayDeque<>(parser.publishedNavigation(FfvbPage.document(root.body(), root.url())));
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
              links.stream()
                  .filter(link -> !link.target().getPath().endsWith("vbspo_calendrier.php"))
                  .toList();
          if (!organizers.isEmpty() && seasons.size() == 1) {
            for (String organizer : organizers) {
              try {
                SportingObservation.Catalog catalog =
                    parser.parse(page, seasons.getFirst(), organizer);
                complete &= catalog.complete();
                if (catalog.complete()) {
                  boolean accepted =
                      propose.test(
                          new Source(
                              organizer,
                              seasons.getFirst(),
                              source.url(),
                              displayName(
                                  entry.scope(), candidate, organizer, organizers.size() == 1)));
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
          onFailure.accept(failure);
        }
      }
    } catch (RuntimeException failure) {
      complete = false;
      onFailure.accept(failure);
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
  public Read catalog(
      URI root,
      String season,
      String organizer,
      LongSupplier nextOrdinal,
      Consumer<PageRead> consume) {
    parser.requireContext(root, season, organizer);
    ArrayDeque<URI> pending = new ArrayDeque<>(List.of(root));
    Set<URI> visited = new LinkedHashSet<>();
    List<SportingObservation.Pool> pools = new ArrayList<>();
    int navigationReads = 0;
    boolean recognized = false;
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
        Document page = read.document();
        try {
          SportingObservation.Catalog found = parser.parse(page, season, organizer);
          boolean seasonal = parser.seasonal(page);
          recognized |= seasonal;
          if (!found.complete() && firstFailure == null) {
            firstFailure =
                new FfvbAcquisitionException(
                    seasonal
                        ? "Unqualified FFVB catalog entries"
                        : "FFVB shared round has no published group references");
          }
          pools.addAll(found.pools());
          pending.addAll(parser.roundLinks(page, season, organizer));
          if (found.complete()) {
            visited.add(read.url());
          }
        } catch (FfvbAcquisitionException unsupported) {
          List<NavigationLink> links = parser.publishedNavigation(page);
          if (links.isEmpty()) {
            if (firstFailure == null) {
              firstFailure = unsupported;
            }
          } else {
            links.forEach(link -> pending.addLast(link.target()));
          }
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
    if (!recognized) {
      if (firstFailure != null) {
        throw firstFailure;
      }
      throw new FfvbAcquisitionException("No qualified FFVB catalog");
    }
    return new Read(
        new SportingObservation.Catalog(firstFailure == null, pools.stream().distinct().toList()),
        observedAt,
        firstFailure);
  }
}
