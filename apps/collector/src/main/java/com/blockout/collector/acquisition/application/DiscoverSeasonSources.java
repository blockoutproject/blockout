package com.blockout.collector.acquisition.application;

import com.blockout.collector.acquisition.ffvb.FfvbDiscovery;
import com.blockout.collector.acquisition.ffvb.FfvbSourceDiscovery;
import com.blockout.collector.acquisition.lnv.LnvDiscovery;
import com.blockout.collector.acquisition.lnv.LnvSourceDiscovery;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.nodes.Document;
import org.slf4j.event.Level;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Explicit current-entry and bound-catalog discovery; no scraper registry or activation authority.
 */
@Service
@Slf4j
public class DiscoverSeasonSources {
  private final FfvbSourceDiscovery ffvb;
  private final LnvSourceDiscovery lnv;
  private final CollectionBackend backend;
  private final CollectorLifecycle lifecycle;
  private final Clock clock;

  /** Seasonal source evidenced by an official entry and submitted by the caller. */
  public record Source(String organizer, String season, URI url, String displayName) {}

  /** Contextual catalog with actual read completion time and optional incomplete-read evidence. */
  public record Read(
      SportingObservation.Catalog catalog, Instant observedAt, URI reasonType, String reason) {
    /**
     * Records the first incomplete read with its safe operational reason.
     *
     * @param catalog discovered, contextual pools
     * @param observedAt actual end of the last discovery read
     * @param failure first failure, or null for a complete traversal
     */
    public Read(SportingObservation.Catalog catalog, Instant observedAt, RuntimeException failure) {
      this(
          catalog,
          observedAt,
          failure == null ? null : AcquisitionFailure.reasonType(failure),
          failure == null ? null : AcquisitionFailure.reason(failure));
    }
  }

  /** Supported structure and optional published season evidence, without operator confirmation. */
  public record Qualification(
      SourceValidationStateEnum state, String seasonEvidence, String reason, URI reasonType) {
    /** Rejects a failed read with a safe reason and its shared failure category. */
    public Qualification(RuntimeException failure, String reason) {
      this(SourceValidationStateEnum.INVALID, null, reason, AcquisitionFailure.reasonType(failure));
    }
  }

  /** One decoded publication shared synchronously with the admitted groups of its final URL. */
  public record PageRead(Document document, URI url, Instant observedAt, long ordinal) {
    /**
     * Allocates read order before HTTP and captures completion time before interpreting the page.
     *
     * @param provider supplier's shared transport
     * @param url published page
     * @param nextOrdinal pre-read allocator
     * @param clock observation clock
     * @param decode supplier's native decoding
     * @return decoded page with the original read attribution
     */
    public static PageRead read(
        ProviderPages provider,
        URI url,
        LongSupplier nextOrdinal,
        Clock clock,
        BiFunction<byte[], URI, Document> decode) {
      long ordinal = nextOrdinal.getAsLong();
      ProviderResponse response = provider.page(url);
      Instant observedAt = clock.instant();
      return new PageRead(
          decode.apply(response.body(), response.url()), response.url(), observedAt, ordinal);
    }
  }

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
    this.ffvb = new FfvbSourceDiscovery(ffvbHttp, ffvb, clock, lifecycle::requireActive);
    this.lnv = new LnvSourceDiscovery(lnvHttp, lnv, clock, lifecycle::requireActive);
    this.backend = backend;
    this.lifecycle = lifecycle;
    this.clock = clock;
  }

  /** Reads the official FFVB entries and reports usable evidence for each scope. */
  public void currentFfvbEntries() {
    lifecycle.requireActive();
    for (FfvbSourceDiscovery.Entry entry : FfvbSourceDiscovery.ENTRIES) {
      boolean usable =
          ffvb.currentEntry(
              entry,
              source -> propose(CollectionProviderEnum.FFVB, source, entry.url(), entry.scope()),
              this::discoveryFailure);
      reportEntry(CollectionProviderEnum.FFVB, "ffvb-" + entry.scope().getValue(), usable);
    }
  }

  /** Reads the official LNV entries and reports usable evidence for each championship. */
  public void currentLnvEntries() {
    for (LnvSourceDiscovery.Entry entry : LnvSourceDiscovery.ENTRIES) {
      boolean usable =
          lnv.currentEntry(
              entry,
              source -> propose(CollectionProviderEnum.LNV, source, entry.url(), null),
              this::discoveryFailure);
      reportEntry(CollectionProviderEnum.LNV, entry.scope(), usable);
    }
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
          ffvb.catalog(
              target.url(),
              target.seasonLabel(),
              target.organizerReference(),
              nextOrdinal,
              consume);
      case LNV -> lnv.catalog(target, verifiedHistorical, nextOrdinal, consume);
    };
  }

  /**
   * Interprets a supported candidate, including its final redirected context.
   *
   * @param candidate exact expected provider, organizer/championship and season
   * @return safe terminal evidence; confirmation fills absence only, never contradiction
   */
  Qualification qualify(CollectionBackend.Candidate candidate) {
    try {
      return switch (candidate.provider()) {
        case FFVB -> ffvb.qualify(candidate);
        case LNV -> lnv.qualify(candidate);
      };
    } catch (RuntimeException failure) {
      return new Qualification(failure, "Unavailable or unsupported source context");
    }
  }

  /**
   * Submits one actually evidenced year; changed IDs alone never create a season.
   *
   * @param provider source authority
   * @param source published seasonal root and its evidence
   * @param entry official evidence entry
   * @param scope official FFVB discovery scope, absent for LNV
   * @return whether a qualified consecutive year proposal was accepted
   */
  private boolean propose(
      CollectionProviderEnum provider, Source source, URI entry, CollectionSourceScopeEnum scope) {
    String season = source.season();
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
            source.organizer(),
            source.url(),
            entry,
            clock.instant(),
            source.displayName(),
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
