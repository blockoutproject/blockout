package com.blockout.backend.sporting.domain;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Pure compatibility decisions; official finality and overall scores are never inferred. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MatchFacts {
  private static final Pattern SPECIAL =
      Pattern.compile("[FP]|(?:[0-9]+|[FP])/[FP]|[FP]/(?:[0-9]+|[FP])");
  private static final Pattern FFVB_ADMINISTRATIVE =
      Pattern.compile("([1-3])/[FP]|[FP](?:/[FP]|/([1-3]))?");

  /**
   * Accepts either complete numeric totals or recognized special notation, never both.
   *
   * @param home published home total, or null
   * @param away published away total, or null
   * @param special original special label, or null
   * @return whether the proposal has an interpretable representation
   */
  public static boolean usableResult(Integer home, Integer away, String special) {
    return special == null
        ? home != null && away != null && home >= 0 && away >= 0
        : home == null && away == null && SPECIAL.matcher(special).matches();
  }

  /**
   * Checks the exact FFVB forfeit or penalty notation.
   *
   * @param notation published administrative result
   * @return whether the letters and any awarded set count are recognized
   */
  public static boolean recognizesFfvbAdministrativeResult(String notation) {
    return notation != null && FFVB_ADMINISTRATIVE.matcher(notation).matches();
  }

  /** Exchanges the sides of an accepted FFVB verdict, preserving a standalone F or P. */
  public static String reverseFfvbVerdict(String notation) {
    if (notation == null) {
      return null;
    }
    String[] sides = notation.split("/");
    return sides.length == 2 ? sides[1] + "/" + sides[0] : notation;
  }

  /**
   * Derives FFVB points from an explicitly awarded side and set count.
   *
   * @param notation exact FFVB administrative result
   * @return awarded sets, empty if the notation gives no side and count
   */
  public static List<SetScore> ffvbAwardedSets(String notation) {
    Matcher score = FFVB_ADMINISTRATIVE.matcher(notation);
    if (score.matches()) {
      String home = score.group(1);
      String away = score.group(2);
      if (home != null) {
        return Collections.nCopies(Integer.parseInt(home), new SetScore(25, 0));
      }
      if (away != null) {
        return Collections.nCopies(Integer.parseInt(away), new SetScore(0, 25));
      }
    }
    return List.of();
  }

  /**
   * Checks supplied played-set winners against the authoritative totals without adjudicating
   * points.
   *
   * @param home official home set total
   * @param away official away set total
   * @param sets ordered played sets, or null for unavailable detail
   * @return whether detail describes exactly the supplied overall totals
   */
  public static boolean compatibleSets(Integer home, Integer away, List<SetScore> sets) {
    if (home == null || away == null || sets == null) {
      return false;
    }
    int homeWins = 0;
    int awayWins = 0;
    for (SetScore set : sets) {
      if (!usableSetScore(set)) {
        return false;
      }
      if (set.home() > set.away()) {
        homeWins++;
      } else {
        awayWins++;
      }
    }
    return homeWins == home && awayWins == away;
  }

  /**
   * Validates published point pairs independently of an administrative score.
   *
   * @param sets ordered published point pairs
   * @return whether the points are usable as set detail
   */
  public static boolean usableSetScores(List<SetScore> sets) {
    return sets != null && sets.stream().allMatch(MatchFacts::usableSetScore);
  }

  private static boolean usableSetScore(SetScore set) {
    return set.home() >= 0 && set.away() >= 0 && set.home() != set.away();
  }

  /**
   * Resolves only one valid source-zone offset; missing values and DST ambiguity remain unknown.
   *
   * @param date published date, possibly absent
   * @param time confirmed HH:mm time, possibly absent
   * @param zone established source zone, possibly absent
   * @return reliable instant or null
   */
  public static Instant resolveStart(LocalDate date, String time, String zone) {
    if (date == null || time == null || zone == null) {
      return null;
    }
    try {
      LocalDateTime local = LocalDateTime.of(date, LocalTime.parse(time));
      List<ZoneOffset> offsets = ZoneId.of(zone).getRules().getValidOffsets(local);
      return offsets.size() == 1 ? local.toInstant(offsets.getFirst()) : null;
    } catch (DateTimeException invalid) {
      return null;
    }
  }

  /** Points in one published or awarded set. */
  public record SetScore(int home, int away) {}
}
