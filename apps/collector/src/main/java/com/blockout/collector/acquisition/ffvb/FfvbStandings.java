package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.SportingObservation.Standing;
import com.blockout.collector.acquisition.application.SportingObservation.Standings;
import com.blockout.collector.generated.ingestion.model.StandingsPublicationStateEnum;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jsoup.nodes.Element;

/** FFVB prints the rank separately from the order of its team rows. */
final class FfvbStandings {
  private FfvbStandings() {}

  static Standings read(List<Element> rows) {
    List<Element> header = rows.getFirst().children();
    Map<String, Integer> columns = new LinkedHashMap<>();
    for (int index = 2; index < header.size(); index++) {
      String label = header.get(index).text();
      if (!label.isBlank() && columns.put(label, index) != null) {
        throw new FfvbAcquisitionException("Ambiguous FFVB statistic columns");
      }
    }
    Integer played = columns.get("Jou.");
    if (played == null || !columns.containsKey("Points")) {
      throw new FfvbAcquisitionException("Missing FFVB statistic columns");
    }
    List<Standing> standings = new ArrayList<>();
    for (Element row : rows.subList(1, rows.size())) {
      if (!row.hasText()) {
        continue;
      }
      List<Element> cells = row.children();
      if (cells.size() <= played
          || !cells.get(1).hasText()
          || !cells.get(played).text().matches("[0-9]+")
          || row.selectFirst("td[colspan]:not([colspan=1]), td[rowspan]:not([rowspan=1])")
              != null) {
        throw new FfvbAcquisitionException("Unreadable FFVB standings row");
      }
      Map<String, String> statistics = new LinkedHashMap<>();
      columns.forEach(
          (name, index) -> {
            if (index < cells.size() && cells.get(index).hasText()) {
              statistics.put(name, cells.get(index).text());
            }
          });
      standings.add(
          new Standing(cells.get(1).text(), null, rank(cells.getFirst().text()), statistics));
    }
    if (standings.isEmpty()) {
      throw new FfvbAcquisitionException("Missing FFVB standings rows");
    }
    return new Standings(
        StandingsPublicationStateEnum.PUBLISHED, List.copyOf(columns.keySet()), standings);
  }

  private static Integer rank(String printed) {
    if (printed.isBlank()) {
      return null;
    }
    try {
      int rank = Integer.parseInt(printed.replaceFirst("\\.$", ""));
      return rank > 0 ? rank : null;
    } catch (NumberFormatException unreadable) {
      return null;
    }
  }
}
