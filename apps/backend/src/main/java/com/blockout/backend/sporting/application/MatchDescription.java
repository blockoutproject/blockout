package com.blockout.backend.sporting.application;

import org.slf4j.spi.LoggingEventBuilder;

/** Public sporting facts shared by result reporting and push preparation. */
public record MatchDescription(String homeTeam, String awayTeam, String officialScore) {
  /** Formats accepted totals or recognized administrative notation only. */
  public static String score(Integer home, Integer away, String special) {
    if (special != null && !special.isBlank()) {
      return special.strip();
    }
    return home == null || away == null ? null : home + "-" + away;
  }

  /** Adds only the public match labels, never a message or the underlying sporting record. */
  public LoggingEventBuilder describe(LoggingEventBuilder event) {
    event.addKeyValue("home_team", homeTeam).addKeyValue("away_team", awayTeam);
    return officialScore == null ? event : event.addKeyValue("official_score", officialScore);
  }
}
