package com.blockout.backend.sporting.domain;

import com.blockout.backend.sporting.domain.MatchFacts.SetScore;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** FFVB forfeit and penalty notation and its awarded points when source points are unavailable. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class FfvbAdministrativeResult {
  private static final Pattern NOTATION = Pattern.compile("[FP](?:/[FP]|/([1-3]))?|([1-3])/[FP]");

  /**
   * Checks the exact notation supplied by FFVB.
   *
   * @param notation source result with one or both sides sanctioned
   * @return whether its letters and any awarded set count are recognized
   */
  public static boolean recognizes(String notation) {
    return notation != null && NOTATION.matcher(notation).matches();
  }

  /**
   * Supplies fallback points when the official notation identifies a side and awarded set count.
   *
   * @param notation exact FFVB administrative result
   * @return awarded sets, or an empty list if no sets can be attributed
   */
  public static List<SetScore> awardedSets(String notation) {
    Matcher score = NOTATION.matcher(notation);
    if (!score.matches()) {
      return List.of();
    }
    String home = score.group(2);
    String away = score.group(1);
    if (home != null) {
      return Collections.nCopies(Integer.parseInt(home), new SetScore(25, 0));
    }
    if (away != null) {
      return Collections.nCopies(Integer.parseInt(away), new SetScore(0, 25));
    }
    return List.of();
  }
}
