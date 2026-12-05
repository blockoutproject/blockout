package com.blockout.collector.acquisition.application;

import com.blockout.collector.acquisition.ffvb.FfvbDiscovery;
import com.blockout.collector.acquisition.ffvb.FfvbDiscovery.NavigationLink;
import com.blockout.collector.acquisition.ffvb.FfvbPage;
import com.blockout.collector.acquisition.lnv.LnvAcquisitionException;
import com.blockout.collector.acquisition.lnv.LnvDiscovery;
import com.blockout.collector.acquisition.lnv.LnvDiscovery.Championship;
import com.blockout.collector.acquisition.lnv.LnvDiscovery.Phase;
import com.blockout.collector.acquisition.lnv.LnvDiscovery.PhaseCatalog;
import com.blockout.collector.acquisition.lnv.LnvDiscovery.Root;
import com.blockout.collector.acquisition.lnv.LnvPage;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.event.Level;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Explicit current-entry and bound-catalog discovery; no scraper registry or activation authority.
 */
@Service
@Slf4j
public class DiscoverSeasonSources {
  /** Fixed official-entry identity; no provider URL or discovered identifier becomes a log key. */
  private record CurrentEntry(CollectionSourceScopeEnum scope, URI url) {}

  private record LnvEntry(String scope, URI url, Championship championship, String displayName) {}

  private static final List<CurrentEntry> FFVB_ENTRIES =
      List.of(
          new CurrentEntry(
              CollectionSourceScopeEnum.NATIONAL,
              URI.create("https://www.ffvb.org/119-37-1-Championnats-Nationaux")),
          new CurrentEntry(
              CollectionSourceScopeEnum.REGIONAL,
              URI.create("https://www.ffvb.org/120-37-1-Championnats-Regionaux")),
          new CurrentEntry(
              CollectionSourceScopeEnum.DEPARTMENTAL,
              URI.create("https://www.ffvb.org/122-37-1-Championnats-Departementaux")));
  private static final List<LnvEntry> LNV_ENTRIES =
      List.of(
          new LnvEntry(
              "lnv-women-first",
              URI.create("https://www.lnv.fr/competitions/saforelle-volstar"),
              Championship.WOMEN_FIRST,
              "D1 féminine"),
          new LnvEntry(
              "lnv-men-first",
              URI.create("https://www.lnv.fr/competitions/alterna-volstar"),
              Championship.MEN_FIRST,
              "D1 masculine"),
          new LnvEntry(
              "lnv-men-second",
              URI.create("https://www.lnv.fr/competitions/volstar-masculine-2"),
              Championship.MEN_SECOND,
              "D2 masculine"));
  private final ProviderPages ffvbHttp;
  private final ProviderPages lnvHttp;
  private final FfvbDiscovery ffvb;
  private final LnvDiscovery lnv;
  private final CollectionBackend backend;
  private final CollectorLifecycle lifecycle;
  private final Clock clock;

  /** Contextual catalog with actual read completion time and optional incomplete-read evidence. */
  public record Read(
      SportingObservation.Catalog catalog, Instant observedAt, URI reasonType, String reason) {
    private Read(
        SportingObservation.Catalog catalog, Instant observedAt, RuntimeException failure) {
      this(
          catalog,
          observedAt,
          failure == null ? null : AcquisitionFailure.reasonType(failure),
          failure == null ? null : AcquisitionFailure.reason(failure));
    }
  }

  /** One decoded publication shared synchronously with the admitted groups of its final URL. */
  public record PageRead(Document document, URI url, Instant observedAt, long ordinal) {}

  /**
   * Composes the existing budgets, native interpreters and generated proposal boundary.
   *
   * @param ffvbHttp shared FFVB transport
   * @param lnvHttp shared LNV transport
   * @param ffvb native FFVB discovery
   * @param lnv native LNV discovery
   * @param backend current source proposal owner
   * @param lifecycle current startup without a separate discovery control
   * @param clock actual read times
   */
  public DiscoverSeasonSources(
      @Qualifier("ffvbProviderClient") ProviderPages ffvbHttp,
      @Qualifier("lnvProviderClient") ProviderPages lnvHttp,
      FfvbDiscovery ffvb,
      LnvDiscovery lnv,
      CollectionBackend backend,
      CollectorLifecycle lifecycle,
      Clock clock) {
    this.ffvbHttp = ffvbHttp;
    this.lnvHttp = lnvHttp;
    this.ffvb = ffvb;
    this.lnv = lnv;
    this.backend = backend;
    this.lifecycle = lifecycle;
    this.clock = clock;
  }

  /**
   * Reads current official entries independently of pre-existing seasons or active calendars. The
   * owning scheduler chooses when to call this operation; no schedule is created here.
   */
  public void currentEntries() {
    lifecycle.requireActive();
    for (CurrentEntry entry : FFVB_ENTRIES) {
      reportEntry(
          CollectionProviderEnum.FFVB, "ffvb-" + entry.scope().getValue(), currentFfvb(entry));
    }
    for (LnvEntry entry : LNV_ENTRIES) {
      boolean usable = false;
      boolean complete = true;
      try {
        lifecycle.requireActive();
        ProviderResponse page = lnvHttp.page(entry.url());
        for (Element frame : LnvPage.parse(page.body(), page.url()).select("iframe[src]")) {
          URI candidate = URI.create(frame.absUrl("src"));
          String competition = lnv.championshipReference(candidate);
          if (competition == null) {
            continue;
          }
          ProviderResponse source = lnvHttp.page(candidate);
          Document document = LnvPage.parse(source.body(), source.url());
          Root root = lnv.root(document, source.url(), competition);
          if (root.championship() != entry.championship()) {
            complete = false;
            continue;
          }
          String season = currentLnvSeason(document, source.url(), root, competition);
          boolean accepted =
              season != null
                  && propose(
                      CollectionProviderEnum.LNV,
                      competition,
                      season,
                      candidate,
                      entry.url(),
                      entry.displayName(),
                      null);
          usable |= accepted;
          complete &= accepted;
        }
      } catch (RuntimeException failure) {
        complete = false;
        discoveryFailure(failure);
      }
      reportEntry(CollectionProviderEnum.LNV, entry.scope(), usable && complete);
    }
  }

  /**
   * The standings iframe can omit the season. In that case, find seasonal evidence in a calendar
   * published by this exact championship without relying on which phase is currently selected.
   */
  private String currentLnvSeason(Document document, URI url, Root root, String competition) {
    if (root.season() != null) {
      return root.season();
    }
    String season = null;
    for (Phase phase : root.phases()) {
      lifecycle.requireActive();
      String phaseSeason;
      try {
        if (phase.url().equals(url)) {
          phaseSeason = lnv.phaseCatalog(document, url, competition, phase, null).season();
        } else {
          ProviderResponse page = lnvHttp.page(phase.url());
          phaseSeason =
              lnv.phaseCatalog(
                      LnvPage.parse(page.body(), page.url()), page.url(), competition, phase, null)
                  .season();
        }
      } catch (RuntimeException failure) {
        discoveryFailure(failure);
        continue;
      }
      if (phaseSeason != null) {
        if (season != null && !season.equals(phaseSeason)) {
          throw new LnvAcquisitionException("Contradictory LNV championship season evidence");
        }
        season = phaseSeason;
      }
    }
    return season;
  }

  /**
   * Traverses the bound source's catalog and makes shared pages available synchronously to already
   * admitted scopes. A partial catalog reports usable entries without declaring absence.
   *
   * @param target seasonal discovery scope
   * @param verifiedHistorical exact historical source admitted with verified reference evidence
   * @param nextOrdinal allocator called before every actual page read
   * @param consume immediate consumer; must not retain raw pages or ineligible sporting rows
   * @return aggregated catalog with actual final discovery read time
   * @throws RuntimeException if no seasonal catalog is recognized; failed reads retain their
   *     original category
   */
  public Read catalog(
      CollectionBackend.Target target,
      boolean verifiedHistorical,
      LongSupplier nextOrdinal,
      Consumer<PageRead> consume) {
    return switch (target.provider()) {
      case FFVB ->
          ffvbCatalog(
              target.url(),
              target.seasonLabel(),
              target.organizerReference(),
              nextOrdinal,
              consume);
      case LNV -> lnvCatalog(target, verifiedHistorical, nextOrdinal, consume);
    };
  }

  /** Uses the candidate's published FFVB catalogue solely as qualification evidence. */
  boolean hasCompleteFfvbCatalog(URI url, String season, String organizer) {
    return ffvbCatalog(url, season, organizer, () -> 0, page -> {}).catalog().complete();
  }

  private Read ffvbCatalog(
      URI root,
      String season,
      String organizer,
      LongSupplier nextOrdinal,
      Consumer<PageRead> consume) {
    ffvb.requireContext(root, season, organizer);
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
      lifecycle.requireActive();
      try {
        PageRead read = readPage(ffvbHttp, url, nextOrdinal, FfvbPage::document);
        observedAt = read.observedAt();
        ffvb.requireContext(read.url(), season, organizer);
        consume.accept(read);
        Document page = read.document();
        try {
          SportingObservation.Catalog found = ffvb.parse(page, season, organizer);
          boolean seasonal = ffvb.seasonal(page);
          recognized |= seasonal;
          if (!found.complete() && firstFailure == null) {
            firstFailure =
                new FfvbAcquisitionException(
                    seasonal
                        ? "Unqualified FFVB catalog entries"
                        : "FFVB shared round has no published group references");
          }
          pools.addAll(found.pools());
          pending.addAll(ffvb.roundLinks(page, season, organizer));
          if (found.complete()) {
            visited.add(read.url());
          }
        } catch (FfvbAcquisitionException unsupported) {
          List<NavigationLink> links = ffvb.publishedNavigation(page);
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

  /**
   * Follows the bound championship's own phases; rollover at today's entry cannot remove old roots.
   *
   * @param target exact admitted championship
   * @param verifiedHistorical whether stored historical verification supplies missing root season
   * @param nextOrdinal pre-read order allocator
   * @param consume immediate selected-scope consumer
   * @return published phase/group references, never sampled numeric IDs
   */
  private Read lnvCatalog(
      CollectionBackend.Target target,
      boolean verifiedHistorical,
      LongSupplier nextOrdinal,
      Consumer<PageRead> consume) {
    PageRead root = readPage(lnvHttp, target.url(), nextOrdinal, LnvPage::parse);
    Instant observedAt = root.observedAt();
    Root qualified = lnv.root(root.document(), root.url(), target.organizerReference());
    if (qualified.season() != null && !qualified.season().equals(target.seasonLabel())) {
      throw new LnvAcquisitionException("LNV championship belongs to a different season");
    }
    boolean seasonVerified = qualified.season() != null || verifiedHistorical;
    List<SportingObservation.Pool> pools = new ArrayList<>();
    Map<String, String> phaseLabels = new HashMap<>();
    RuntimeException firstFailure = null;
    for (Phase phase : qualified.phases()) {
      lifecycle.requireActive();
      try {
        PageRead read = root;
        if (!phase.url().equals(root.url())) {
          read = readPage(lnvHttp, phase.url(), nextOrdinal, LnvPage::parse);
          observedAt = read.observedAt();
        }
        PhaseCatalog catalog =
            lnv.phaseCatalog(
                read.document(),
                read.url(),
                target.organizerReference(),
                phase,
                target.seasonLabel());
        pools.addAll(catalog.pools());
        if (catalog.label() != null) {
          phaseLabels.put(phase.reference(), catalog.label());
        }
        seasonVerified |= catalog.season() != null;
        // The consumer can write sporting facts inline. Defer earlier undated phases to their
        // ordinary admitted reads rather than retaining provider bodies or writing before proof.
        if (seasonVerified) {
          consume.accept(read);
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
    if (firstFailure != null && (pools.isEmpty() || !seasonVerified)) {
      throw firstFailure;
    }
    if (!seasonVerified) {
      throw new LnvAcquisitionException("LNV championship has no published season");
    }
    return new Read(
        new SportingObservation.Catalog(firstFailure == null, pools, phaseLabels),
        observedAt,
        firstFailure);
  }

  private PageRead readPage(
      ProviderPages provider,
      URI url,
      LongSupplier nextOrdinal,
      BiFunction<byte[], URI, Document> decode) {
    long ordinal = nextOrdinal.getAsLong();
    ProviderResponse response = provider.page(url);
    Instant observedAt = clock.instant();
    return new PageRead(
        decode.apply(response.body(), response.url()), response.url(), observedAt, ordinal);
  }

  /**
   * Reads published current FFVB menus and submits only a uniquely evidenced sporting year.
   *
   * @param entry one fixed official current entry, never an archive crawl root
   * @return whether the entry yielded qualified evidence without an unreadable branch; a leaf must
   *     have attributable catalog context or native navigation
   */
  private boolean currentFfvb(CurrentEntry entry) {
    boolean usable = false;
    boolean complete = true;
    try {
      ProviderResponse root = ffvbHttp.currentEntryPage(entry.url());
      Set<URI> seen = new LinkedHashSet<>();
      ArrayDeque<NavigationLink> pending =
          new ArrayDeque<>(ffvb.publishedNavigation(FfvbPage.document(root.body(), root.url())));
      while (!pending.isEmpty()) {
        NavigationLink candidate = pending.removeFirst();
        if (!seen.add(candidate.target())) {
          continue;
        }
        if (seen.size() > 512) {
          throw new IllegalArgumentException("Discovery navigation bound");
        }
        lifecycle.requireActive();
        try {
          ProviderResponse source = ffvbHttp.currentEntryPage(candidate.target());
          Document page = FfvbPage.document(source.body(), source.url());
          List<NavigationLink> links = ffvb.publishedNavigation(page);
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
                    ffvb.parse(page, seasons.getFirst(), organizer);
                complete &= catalog.complete();
                if (catalog.complete()) {
                  boolean accepted =
                      propose(
                          CollectionProviderEnum.FFVB,
                          organizer,
                          seasons.getFirst(),
                          source.url(),
                          entry.url(),
                          ffvbName(entry.scope(), candidate, organizer, organizers.size() == 1),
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
          discoveryFailure(failure);
        }
      }
    } catch (RuntimeException failure) {
      complete = false;
      discoveryFailure(failure);
    }
    return usable && complete;
  }

  /**
   * Uses a visible league or committee name only when the link or its resolved menu identifies the
   * organizer. Generic navigation and multi-organizer headings supply no display name.
   */
  private String ffvbName(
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
   * Submits one actually evidenced year; changed IDs alone never create a season.
   *
   * @param provider source authority
   * @param organizer native root
   * @param season positive published season label
   * @param candidate published root URL
   * @param entry official evidence entry
   * @param displayName attributable or established name, when available
   * @param scope official FFVB discovery scope, absent for LNV
   * @return whether a qualified consecutive year proposal was accepted
   */
  private boolean propose(
      CollectionProviderEnum provider,
      String organizer,
      String season,
      URI candidate,
      URI entry,
      String displayName,
      CollectionSourceScopeEnum scope) {
    if (!season.matches("[0-9]{4}/[0-9]{4}")) {
      return false;
    }
    long year = Long.parseLong(season.substring(0, 4));
    if (!season.endsWith(Long.toString(year + 1))) {
      return false;
    }
    backend.observeSource(
        new CollectionBackend.SourceProposal(
            lifecycle.getIncarnationId(),
            year,
            provider,
            organizer,
            candidate,
            entry,
            clock.instant(),
            displayName,
            scope));
    return true;
  }

  /**
   * Leaves this entry unusable while refusing further work from a replaced collector.
   *
   * @param failure failed read or proposal
   */
  private void discoveryFailure(RuntimeException failure) {
    if (failure instanceof CollectionBackendFailure refused) {
      lifecycle.inspectConflict(refused);
    }
    lifecycle.requireActive();
  }

  /**
   * Emits one bounded ordinary entry summary, so only this entry's usable reread ends its
   * condition. A readable page without qualified source context is not recovery; accepted neighbors
   * survive partial failure. Native Grafana owns grouping and reminders, without persisted alert
   * state.
   *
   * @param provider fixed entry authority
   * @param scope fixed nonpersonal official-entry identity
   * @param usable whether the whole attempted entry yielded usable evidence
   */
  private void reportEntry(CollectionProviderEnum provider, String scope, boolean usable) {
    log.atLevel(usable ? Level.INFO : Level.WARN)
        .addKeyValue("operation", "source_discovery")
        .addKeyValue("provider", provider.getValue())
        .addKeyValue("scope", scope)
        .addKeyValue("stage", "discovery")
        .addKeyValue("outcome", usable ? "success" : "failed")
        .addKeyValue("collection_entry_usable", usable ? 1 : 0)
        .log("Current official entry observation");
  }
}
