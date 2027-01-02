package com.blockout.collector.acquisition.lnv;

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
import com.blockout.collector.acquisition.lnv.LnvDiscovery.Championship;
import com.blockout.collector.acquisition.lnv.LnvDiscovery.Phase;
import com.blockout.collector.acquisition.lnv.LnvDiscovery.PhaseCatalog;
import com.blockout.collector.acquisition.lnv.LnvDiscovery.Root;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

/** Follows LNV's published championships and phases and qualifies their seasonal evidence. */
@Component
@ConditionalOnBooleanProperty("blockout.acquisition.lnv-enabled")
public final class LnvSourceDiscovery implements CompetitionSource.Ordinary {
  /** Official competition page and the championship it must identify. */
  public record Entry(String scope, URI url, Championship championship, String displayName) {}

  /** Published LNV championship entries, in discovery order. */
  public static final List<Entry> ENTRIES =
      List.of(
          new Entry(
              "lnv-women-first",
              URI.create("https://www.lnv.fr/competitions/saforelle-volstar"),
              Championship.WOMEN_FIRST,
              "D1 féminine"),
          new Entry(
              "lnv-men-first",
              URI.create("https://www.lnv.fr/competitions/alterna-volstar"),
              Championship.MEN_FIRST,
              "D1 masculine"),
          new Entry(
              "lnv-men-second",
              URI.create("https://www.lnv.fr/competitions/volstar-masculine-2"),
              Championship.MEN_SECOND,
              "D2 masculine"));

  private final ProviderPages http;
  private final LnvDiscovery parser;
  private final Clock clock;
  private final Runnable requireActive;
  private final LnvAcquisition reader;

  public LnvSourceDiscovery(
      @Qualifier("lnvProviderClient") ProviderPages http,
      LnvDiscovery parser,
      Clock clock,
      CollectorLifecycle lifecycle,
      LnvAcquisition reader) {
    this.http = http;
    this.parser = parser;
    this.clock = clock;
    this.requireActive = lifecycle::requireActive;
    this.reader = reader;
  }

  @Override
  public CollectionFamilyEnum family() {
    return CollectionFamilyEnum.LNV;
  }

  @Override
  public CompetitionPassage passage(PassageObservations observations, LongSupplier nextOrdinal) {
    return new LnvPassage(reader, observations, requireActive, nextOrdinal, clock);
  }

  @Override
  public void currentEntries(Entries entries) {
    for (Entry entry : ENTRIES) {
      boolean usable = currentEntry(entry, entries);
      entries.report(entry.scope(), usable);
    }
  }

  /**
   * Reads one official entry and immediately submits each championship evidenced by its own phases.
   *
   * @param entry official page with its expected championship
   * @return whether the entry yielded usable evidence without an incomplete candidate
   */
  private boolean currentEntry(Entry entry, Entries entries) {
    boolean usable = false;
    boolean complete = true;
    try {
      requireActive.run();
      ProviderResponse page = http.page(entry.url());
      for (Element frame : LnvPage.parse(page.body(), page.url()).select("iframe[src]")) {
        URI candidate = URI.create(frame.absUrl("src"));
        String competition = parser.championshipReference(candidate);
        if (competition == null) {
          continue;
        }
        requireActive.run();
        ProviderResponse source = http.page(candidate);
        Document document = LnvPage.parse(source.body(), source.url());
        Root root = parser.root(document, source.url(), competition);
        if (root.championship() != entry.championship()) {
          complete = false;
          continue;
        }
        String season = currentSeason(document, source.url(), root, competition, entries);
        boolean accepted =
            season != null
                && entries.propose(
                    new Source(competition, season, candidate, entry.displayName()),
                    entry.url(),
                    null);
        usable |= accepted;
        complete &= accepted;
      }
    } catch (RuntimeException failure) {
      complete = false;
      entries.failed(failure);
    }
    return usable && complete;
  }

  /**
   * The standings iframe can omit the season. In that case, find seasonal evidence in a calendar
   * published by this exact championship without relying on which phase is currently selected.
   */
  private String currentSeason(
      Document document, URI url, Root root, String competition, Entries entries) {
    if (root.season() != null) {
      return root.season();
    }
    String season = null;
    for (Phase phase : root.phases()) {
      requireActive.run();
      String phaseSeason;
      try {
        if (phase.url().equals(url)) {
          phaseSeason = parser.phaseCatalog(document, url, competition, phase, null).season();
        } else {
          ProviderResponse page = http.page(phase.url());
          phaseSeason =
              parser
                  .phaseCatalog(
                      LnvPage.parse(page.body(), page.url()), page.url(), competition, phase, null)
                  .season();
        }
      } catch (RuntimeException failure) {
        entries.failed(failure);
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

  /** A reused phase keeps the order granted before HTTP and the receipt time before parsing. */
  private PageRead readPage(URI url, LongSupplier nextOrdinal) {
    long ordinal = nextOrdinal.getAsLong();
    ProviderResponse response = http.page(url);
    Instant observedAt = response.observedAt(clock);
    return new PageRead(
        LnvPage.parse(response.body(), response.url()), response.url(), observedAt, ordinal);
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
  @Override
  public Read catalog(
      CollectionBackend.Target target,
      boolean verifiedHistorical,
      LongSupplier nextOrdinal,
      Consumer<PageRead> consume) {
    PageRead root = readPage(target.url(), nextOrdinal);
    Instant observedAt = root.observedAt();
    Root qualified = parser.root(root.document(), root.url(), target.organizerReference());
    if (qualified.season() != null && !qualified.season().equals(target.seasonLabel())) {
      throw new LnvAcquisitionException("LNV championship belongs to a different season");
    }
    boolean seasonVerified = qualified.season() != null || verifiedHistorical;
    List<SportingObservation.Pool> pools = new ArrayList<>();
    Map<String, String> phaseLabels = new HashMap<>();
    RuntimeException firstFailure = null;
    for (Phase phase : qualified.phases()) {
      requireActive.run();
      try {
        PageRead read = root;
        if (!phase.url().equals(root.url())) {
          read = readPage(phase.url(), nextOrdinal);
          observedAt = read.observedAt();
        }
        PhaseCatalog catalog =
            parser.phaseCatalog(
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
      } catch (CollectionBackendFailure | CancellationException failure) {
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

  /**
   * Qualifies the exact candidate from its redirected championship and published season evidence.
   *
   * @param candidate retained championship, season and source URL
   * @return qualification evidence for the caller's terminal handoff
   */
  @Override
  public Qualification qualify(CollectionBackend.Candidate candidate) {
    String season;
    try {
      ProviderResponse response = http.page(candidate.candidateUrl());
      season =
          parser.candidateSeason(
              LnvPage.parse(response.body(), response.url()),
              response.url(),
              candidate.organizerReference(),
              candidate.seasonLabel());
    } catch (LnvAcquisitionException failure) {
      return new Qualification(failure, failure.getMessage());
    }
    if (season == null) {
      return new Qualification(SourceValidationStateEnum.CONFIRMATION_REQUIRED, null, null, null);
    }
    if (!season.equals(candidate.seasonLabel())) {
      return new Qualification(
          SourceValidationStateEnum.INVALID,
          season,
          "Contradictory season evidence",
          URI.create("urn:blockout:acquisition:context"));
    }
    return new Qualification(SourceValidationStateEnum.QUALIFIED, season, null, null);
  }
}
