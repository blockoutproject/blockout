package com.blockout.collector.acquisition.lnv;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.ProviderObservation;
import com.blockout.collector.acquisition.application.ProviderReadAttempt;
import com.blockout.collector.acquisition.application.SportingObservation;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.jsoup.nodes.Document;

/** Explicit professional-page boundary for sporting observations and document references. */
public interface LnvAcquisition {
  /** Match documents with distinct PDF references in a sporting observation. */
  enum DocumentTab {
    SCORESHEET,
    DATA_VOLLEY
  }

  /** One bounded shared page, discarded after its selected contextual groups. */
  interface Resource {
    /**
     * Interprets one already admitted calendar group from the shared page.
     *
     * @param target admitted group
     * @return independently interpreted calendar
     * @throws RuntimeException when source context is contradictory or cannot be interpreted
     */
    Calendar calendar(CollectionBackend.Target target);

    /**
     * Interprets one independently published official standings group.
     *
     * @param target admitted group
     * @return independently interpreted standings
     * @throws RuntimeException when source context or the official table cannot be interpreted
     */
    ProviderObservation<SportingObservation.Standings> standings(CollectionBackend.Target target);

    /**
     * Interprets usable sporting details and retains partial-field evidence.
     *
     * @param target admitted match
     * @return independently interpreted sporting detail
     * @throws RuntimeException when the source contradicts the admitted match or is uninterpretable
     */
    Detail detail(CollectionBackend.Target target);

    /**
     * Prepares a published document tab from this match page without another source request.
     *
     * @param target admitted match and championship context
     * @param tab requested document on the admitted match page
     * @return a detached form submission for this passage, or null when unpublished. The submission
     *     returns document-only facts or null when explicitly unavailable. Either absence leaves
     *     previously accepted references intact.
     * @throws RuntimeException when the page or form contradicts the admitted context or is invalid
     */
    Supplier<Detail> prepareDocument(CollectionBackend.Target target, DocumentTab tab);
  }

  /**
   * Acquires one bounded professional page without durable caching.
   *
   * @param uri admitted page
   * @return one shared source read, without a durable page cache
   * @throws IllegalArgumentException when the source URL is outside the configured origins
   * @throws RuntimeException when the finite shared permit budget cannot be obtained
   * @throws UncheckedIOException when the bounded synchronous page read fails
   */
  Resource read(URI uri);

  /**
   * Reuses a decoded discovery page only while its already admitted scopes are consumed.
   *
   * @param page read-only source document
   * @param url final source URL
   * @param observedAt actual response completion time
   * @return transient resource without another page request
   */
  Resource fromPage(Document page, URI url, Instant observedAt);

  /** Calendar with the source time and group context for document references. */
  record Calendar(
      SportingObservation.Calendar observation, Instant observedAt, String documentCompetition) {}

  /** Passage-local auxiliary index access; no durable cache or separate schedule. */
  interface DocumentIndexes {
    /**
     * Associates auxiliary codes using only verified identities and actual index evidence.
     *
     * @param target admitted pool
     * @param calendar actual sporting evidence
     * @return the acquisition attempt with its original time and order, or null without configured
     *     associations. Another scope reuses a failed read without retrying it.
     */
    DocumentRead informationSheets(CollectionBackend.Target target, Calendar calendar);
  }

  /**
   * Creates passage-local index reuse with the original observation tokens.
   *
   * @param nextOrdinal allocates order immediately before each actual XML source read
   * @return empty passage-local index state, discarded when the admitted passage ends
   */
  DocumentIndexes documentIndexes(LongSupplier nextOrdinal);

  /** Match or document facts with their own acquisition completeness. */
  record Detail(SportingObservation.Facts observation, Instant observedAt, boolean complete) {
    /**
     * Creates a fully usable independently interpreted observation.
     *
     * @param observation acquired facts
     * @param observedAt actual source completion time
     */
    public Detail(SportingObservation.Facts observation, Instant observedAt) {
      this(observation, observedAt, true);
    }
  }

  /** Both successful associations and failures retain the original XML observation token. */
  record DocumentRead(
      ProviderReadAttempt<Map<String, SportingObservation.InformationSheet>> sheets,
      Instant observedAt,
      long readOrdinal) {}
}
