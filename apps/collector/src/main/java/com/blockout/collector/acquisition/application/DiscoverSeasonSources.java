package com.blockout.collector.acquisition.application;

import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.collector.generated.ingestion.model.SourceValidationStateEnum;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.LongSupplier;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.nodes.Document;
import org.slf4j.event.Level;
import org.springframework.stereotype.Service;

/** Proposes qualified seasonal sources and records the outcome of each official entry. */
@Service
@RequiredArgsConstructor
@Slf4j
public class DiscoverSeasonSources {
  @Getter(AccessLevel.PACKAGE)
  private final Map<CollectionProviderEnum, CompetitionSource> sources;

  private final CollectionBackend backend;
  private final CollectorLifecycle lifecycle;
  private final Clock clock;

  /** Seasonal source evidenced by an official entry and submitted by the caller. */
  public record Source(String organizer, String season, URI url, String displayName) {}

  /** Contextual catalog with actual read completion time and optional incomplete-read evidence. */
  public record Read(
      SportingObservation.Catalog catalog,
      Instant observedAt,
      URI reasonType,
      String reason,
      Map<URI, URI> sharedPages) {
    /** A partial catalogue cannot establish a shared acquisition route. */
    public Read {
      sharedPages = catalog.complete() ? Map.copyOf(sharedPages) : Map.of();
    }

    /** A catalogue without separate acquisition links. */
    public Read(SportingObservation.Catalog catalog, Instant observedAt, RuntimeException failure) {
      this(catalog, observedAt, failure, Map.of());
    }

    /**
     * Records the first incomplete read with its safe operational reason.
     *
     * @param catalog discovered, contextual pools
     * @param observedAt actual end of the last discovery read
     * @param failure first failure, or null for a complete traversal
     * @param sharedPages individual calendar URL to verified shared page, outside sporting data
     */
    public Read(
        SportingObservation.Catalog catalog,
        Instant observedAt,
        RuntimeException failure,
        Map<URI, URI> sharedPages) {
      this(
          catalog,
          observedAt,
          failure == null ? null : AcquisitionFailure.reasonType(failure),
          failure == null ? null : AcquisitionFailure.reason(failure),
          sharedPages);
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

  /** Each independently scheduled source reports evidence under its own provider key. */
  public void currentEntries(CollectionProviderEnum provider) {
    sources.get(provider).currentEntries(entries(provider));
  }

  /** Keep discovery reporting tied to the same entry across consecutive reads. */
  public Entries entries(CollectionProviderEnum provider) {
    return new Entries(provider);
  }

  /**
   * Interprets a supported candidate, including its final redirected context.
   *
   * @param candidate exact expected provider, organizer/championship and season
   * @return safe terminal evidence; confirmation fills absence only, never contradiction
   */
  Qualification qualify(CollectionBackend.Candidate candidate) {
    CompetitionSource source = sources.get(candidate.provider());
    if (source == null) {
      throw new IllegalArgumentException("Unsupported candidate provider");
    }
    try {
      return source.qualify(candidate);
    } catch (RuntimeException failure) {
      return new Qualification(failure, "Unavailable or unsupported source context");
    }
  }

  /** Binds proposals and operational evidence to the source whose tick is running. */
  @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
  public final class Entries {
    private final CollectionProviderEnum provider;
    private String firstFailure;

    /** Submits one actually evidenced year. Changed IDs alone never create a season. */
    public boolean propose(Source source, URI entry, CollectionSourceScopeEnum scope) {
      String season = source.season();
      if (!season.matches("[0-9]{4}/[0-9]{4}")) {
        return false;
      }
      long year = Long.parseLong(season.substring(0, 4));
      if (!season.endsWith(Long.toString(year + 1))) {
        return false;
      }
      lifecycle.requireActive();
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
    public void failed(RuntimeException failure) {
      if (failure instanceof CollectionBackendFailure refused) {
        lifecycle.inspectConflict(refused);
      }
      lifecycle.requireActive();
      String reason = AcquisitionFailure.diagnostic(failure);
      if (firstFailure == null) {
        firstFailure = reason;
      }
    }

    /**
     * Emits one bounded ordinary entry summary, so only this entry's usable reread ends its
     * condition. A readable page without qualified source context is not recovery; accepted
     * neighbors survive partial failure. Native Grafana owns grouping and reminders, without
     * persisted alert state.
     *
     * @param scope fixed nonpersonal official-entry identity
     * @param usable whether the whole attempted entry yielded usable evidence
     */
    public void report(String scope, boolean usable) {
      String reason = firstFailure;
      firstFailure = null;
      log.atLevel(usable ? Level.INFO : Level.WARN)
          .addKeyValue("operation", "source_discovery")
          .addKeyValue("provider", provider.getValue())
          .addKeyValue("scope", scope)
          .addKeyValue("stage", "discovery")
          .addKeyValue("outcome", usable ? "success" : "failed")
          .addKeyValue("reason", usable ? null : reason)
          .addKeyValue("collection_entry_usable", usable ? 1 : 0)
          .log("Current official entry observation");
    }
  }
}
