package com.blockout.collector.acquisition.application;

import com.blockout.collector.generated.ingestion.model.ContextSlotKindEnum;
import com.blockout.collector.generated.ingestion.model.GeocodingOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ResultStateEnum;
import com.blockout.collector.generated.ingestion.model.StandingsPublicationStateEnum;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.ToString;
import lombok.Value;
import org.openapitools.jackson.nullable.JsonNullable;

/** Interpreted provider facts; sporting identity, acceptance and absence effects remain in F02. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SportingObservation {
  /**
   * Order allocated before acquisition; publication time exists only when supplied by the provider.
   */
  public record Context(
      UUID cycleId, long readOrdinal, Instant observedAt, Instant providerPublishedAt) {}

  /** Native participant evidence, preserving textual references and source labels. */
  public record Team(
      String sourceName, String nativeTeamReference, String clubReference, String clubSourceName) {}

  /** Published overall result with source-qualified finality and the original special notation. */
  public record Result(
      ResultStateEnum state, Integer homeSets, Integer awaySets, String specialLabel) {}

  /** Actually published points, never replacement totals derived from a special result. */
  public record SetScore(int home, int away) {}

  /** Qualified document context, not a second sporting authority. */
  public record InformationSheet(String seasonLabel, String organizerReference, String matchCode) {}

  /** Nullable proposals use the library's presence type; a null wrapper means no proposal. */
  @Builder
  public record Facts(
      JsonNullable<LocalDate> localDate,
      JsonNullable<String> localTime,
      String timeZone,
      JsonNullable<Result> result,
      JsonNullable<List<SetScore>> sets,
      JsonNullable<String> venueName,
      JsonNullable<String> venueAddress,
      JsonNullable<List<String>> referees,
      JsonNullable<URI> professionalStreamUrl,
      JsonNullable<InformationSheet> informationSheet,
      JsonNullable<URI> scoresheetUrl,
      JsonNullable<URI> statisticsUrl) {}

  /** Identifiable match with its original URL provenance when available. */
  public record Match(
      String nativeMatchReference, Team home, Team away, Facts facts, URI detailUrl) {}

  /** Recognized non-match context without fabricated participants. */
  public record ContextSlot(String sourceReference, ContextSlotKindEnum kind) {}

  /** A score-shaped token with at least one letter. Each provider qualifies its meaning. */
  @Value
  @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
  public static class ScoreNotation {
    private static final Pattern TOKEN = Pattern.compile("[A-Z](?:/[1-3A-Z])?|[1-3]/[A-Z]");
    @ToString.Exclude String value;

    /** Tests the provider's alphabet after the shape and numeric side have been validated. */
    public boolean usesOnlyLetters(String alphabet) {
      return value
          .chars()
          .filter(Character::isLetter)
          .allMatch(letter -> alphabet.indexOf(letter) >= 0);
    }

    /** Returns null for free text, malformed scores and purely numeric results. */
    public static ScoreNotation parse(String value) {
      return value != null && TOKEN.matcher(value).matches() ? new ScoreNotation(value) : null;
    }
  }

  /** Safe acquisition diagnostic and its effect on calendar coverage. */
  public record Failure(
      String sourceReference,
      URI reasonType,
      boolean blocksCoverage,
      ScoreNotation unknownNotation) {
    private static final URI INVALID_RESULT = URI.create("urn:blockout:acquisition:invalid-result");

    public Failure {
      if (unknownNotation != null && (!blocksCoverage || !INVALID_RESULT.equals(reasonType))) {
        throw new IllegalArgumentException("Only a blocking invalid result can carry a notation");
      }
    }

    /** Retains only qualified notation for the acquisition reason. */
    public static Failure invalidResult(String reference, ScoreNotation notation) {
      return new Failure(reference, INVALID_RESULT, true, notation);
    }

    public Failure(String sourceReference, URI reasonType) {
      this(sourceReference, reasonType, true);
    }

    public Failure(String sourceReference, URI reasonType, boolean blocksCoverage) {
      this(sourceReference, reasonType, blocksCoverage, null);
    }
  }

  /** One bounded pool observation; rejected rows never silently become absent matches. */
  public record Calendar(
      boolean complete,
      List<Match> matches,
      List<ContextSlot> contextSlots,
      List<Failure> failures) {
    /**
     * Detaches parsed rows and prevents later scope changes.
     *
     * @param complete whether the bounded observation establishes calendar membership
     * @param matches identifiable parsed matches
     * @param contextSlots recognized non-match entries
     * @param failures safe diagnostics for row refusals or unusable fields
     * @throws CalendarTooLargeException when the whole calendar cannot fit in one ingestion request
     */
    public Calendar {
      matches = List.copyOf(matches);
      contextSlots = List.copyOf(contextSlots);
      failures = List.copyOf(failures);
      // Only coverage failures cross the ingestion boundary. Splitting would imply false absence.
      long blocking = failures.stream().filter(Failure::blocksCoverage).count();
      if (blocking + matches.size() + contextSlots.size() > 1_000) {
        throw new CalendarTooLargeException();
      }
    }

    /** Whether the acquisition established coverage without any recorded defect. */
    public boolean acquisitionSuccessful() {
      return complete && failures.isEmpty();
    }
  }

  /** Allows a provider to retain its own diagnostic for an oversized calendar. */
  public static final class CalendarTooLargeException extends IllegalArgumentException {
    private CalendarTooLargeException() {
      super("Calendar exceeds the observation item bound");
    }
  }

  /** One published native pool identity with optional qualified acquisition URLs. */
  public record Pool(
      String packReference,
      String competitionReference,
      String poolReference,
      String tourReference,
      String groupReference,
      URI calendarUrl,
      URI standingsUrl,
      String sourceName) {}

  /** Qualified catalog presence; partial discovery cannot prove absence. */
  public record Catalog(boolean complete, List<Pool> pools, Map<String, String> phaseLabels) {
    /**
     * Retains the provider's ordered identity proposals.
     *
     * @param complete whether discovery can establish the full catalog presence
     * @param pools qualified native pool identities in provider order
     * @param phaseLabels attributed LNV phase names; null for a catalogue without phase evidence
     */
    public Catalog {
      pools = List.copyOf(pools);
      phaseLabels = phaseLabels == null ? null : Map.copyOf(phaseLabels);
    }

    /** Catalogue with native pool references only, as used for FFVB. */
    public Catalog(boolean complete, List<Pool> pools) {
      this(complete, pools, null);
    }
  }

  /** Official display values, including special ratios, without locally calculated rankings. */
  public record Standing(
      String sourceName,
      String nativeTeamReference,
      Integer position,
      Map<String, String> statistics) {
    /**
     * Detaches the selected nonpersonal statistics.
     *
     * @param sourceName official team display name
     * @param nativeTeamReference attributable native team identity when available
     * @param position official published position when supplied
     * @param statistics selected nonpersonal display statistics
     */
    public Standing {
      statistics = Map.copyOf(statistics);
    }
  }

  /** Explicit publication evidence; an unreadable response cannot be represented by this value. */
  public record Standings(
      StandingsPublicationStateEnum publicationState, List<String> columns, List<Standing> rows) {
    /**
     * Refuses contradictory absence and preserves source order.
     *
     * @param publicationState explicit provider publication evidence
     * @param columns official display column order
     * @param rows official table rows in source order
     * @throws IllegalArgumentException when unpublished standings contain table content
     */
    public Standings {
      columns = List.copyOf(columns);
      rows = List.copyOf(rows);
      if (publicationState == StandingsPublicationStateEnum.NOT_PUBLISHED
          && (!columns.isEmpty() || !rows.isEmpty())) {
        throw new IllegalArgumentException("Unpublished standings cannot contain a table");
      }
    }
  }

  /** Permitted source-managed club proposals, independently omittable and withdrawable. */
  @Builder
  public record Club(
      String sourceName,
      JsonNullable<String> address,
      JsonNullable<String> city,
      JsonNullable<String> postalCode,
      JsonNullable<String> email,
      JsonNullable<String> phone,
      JsonNullable<String> website) {}

  /** Geocoding evidence for the backend-supplied current locality revision. */
  public record Locality(
      String localityRevision, GeocodingOutcomeEnum outcome, Double latitude, Double longitude) {}

  /**
   * F02-owned outcome and resolved identities; acquisition cannot substitute its own acceptance.
   */
  public record Outcome(
      String sourceReference,
      ObservationOutcomeEnum outcome,
      UUID resourceId,
      URI reasonType,
      UUID homeTeamId,
      UUID awayTeamId,
      Boolean created,
      boolean finalResultChanged,
      URI sportingDetailFollowUpUrl) {
    /** Represents an outcome with no additional sporting read authorized. */
    public Outcome(
        String sourceReference,
        ObservationOutcomeEnum outcome,
        UUID resourceId,
        URI reasonType,
        UUID homeTeamId,
        UUID awayTeamId,
        Boolean created,
        boolean finalResultChanged) {
      this(
          sourceReference,
          outcome,
          resourceId,
          reasonType,
          homeTeamId,
          awayTeamId,
          created,
          finalResultChanged,
          null);
    }

    /**
     * Represents outcomes without a calendar-creation assertion.
     *
     * @param sourceReference native reference
     * @param outcome acceptance state
     * @param resourceId resolved identity
     * @param reasonType safe refusal
     * @param homeTeamId resolved home participant
     * @param awayTeamId resolved away participant
     */
    public Outcome(
        String sourceReference,
        ObservationOutcomeEnum outcome,
        UUID resourceId,
        URI reasonType,
        UUID homeTeamId,
        UUID awayTeamId) {
      this(sourceReference, outcome, resourceId, reasonType, homeTeamId, awayTeamId, null, false);
    }
  }

  /** Exact bounded per-match outcomes, independent from acquisition completeness. */
  public record CalendarOutcome(
      List<Outcome> outcomes,
      long acceptedCount,
      long unchangedCount,
      long staleCount,
      long rejectedCount,
      boolean absenceReconciled) {
    /**
     * Detaches backend acceptance evidence.
     *
     * @param outcomes exact per-match backend outcomes
     * @param acceptedCount accepted observations
     * @param unchangedCount observations matching current facts
     * @param staleCount observations refused as stale
     * @param rejectedCount observations refused by the backend
     * @param absenceReconciled whether the backend reconciled absence in the bounded scope
     */
    public CalendarOutcome {
      outcomes = List.copyOf(outcomes);
    }
  }

  /** Catalog acceptance correlates compound identities by original array position. */
  public record CatalogOutcome(List<Outcome> outcomes, boolean absenceReconciled) {
    /**
     * Retains the backend's original response order.
     *
     * @param outcomes backend outcomes correlated by original catalog position
     * @param absenceReconciled whether the backend reconciled catalog absence
     */
    public CatalogOutcome {
      outcomes = List.copyOf(outcomes);
    }
  }
}
