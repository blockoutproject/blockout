package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
import com.blockout.collector.acquisition.application.SportingObservation.ContextSlot;
import com.blockout.collector.acquisition.application.SportingObservation.Facts;
import com.blockout.collector.acquisition.application.SportingObservation.Failure;
import com.blockout.collector.acquisition.application.SportingObservation.Match;
import com.blockout.collector.acquisition.application.SportingObservation.Result;
import com.blockout.collector.acquisition.application.SportingObservation.ScoreNotation;
import com.blockout.collector.acquisition.application.SportingObservation.SetScore;
import com.blockout.collector.acquisition.application.SportingObservation.Team;
import com.blockout.collector.generated.ingestion.model.ContextSlotKindEnum;
import com.blockout.collector.generated.ingestion.model.ResultStateEnum;
import java.net.URI;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVRecord;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.jspecify.annotations.Nullable;
import org.openapitools.jackson.nullable.JsonNullable;

/** Match columns detached from the HTML row, within a separately verified pool. */
record FfvbFacts(
    Team home,
    Team away,
    String date,
    String time,
    String result,
    String points,
    FfvbDocuments documents) {
  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT);
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("HH:mm").withResolverStyle(ResolverStyle.STRICT);
  private static final Pattern TOTAL = Pattern.compile("([0-9]+)/([0-9]+)");
  private static final Pattern DAY_NUMBER = Pattern.compile("0*([1-9][0-9]*)");
  private static final Pattern POINTS = Pattern.compile("([0-9]+)\\s*[:-]\\s*([0-9]+)");
  private static final Pattern CONTROL_LABEL = Pattern.compile("\\p{L}[^:-]*");

  /** A shortened or ambiguous row still reserves its reference against other rows. */
  record Row(String reference, String matchday, @Nullable FfvbFacts facts) {
    /** A later export can fill a blank with a value that disagrees with the other page. */
    boolean compatible(Row observed, FfvbExport export) {
      CSVRecord csv = export.row(reference);
      // A rejected export row contributes no facts to the individual observation.
      return csv == null
          || !observed.facts.agrees(csv, observed.matchday)
          || facts.identifies(csv, matchday)
              && facts.compatibleDetails(
                  knownDay(csv.get("Date").strip()), knownTime(csv.get("Heure").strip()),
                  csv.get("Set").strip(), csv.get("Score").strip());
    }

    boolean needsExport() {
      return facts != null
          && facts.slot() == null
          && (facts.home.clubReference().isBlank() || facts.away.clubReference().isBlank());
    }

    boolean needsPoints() {
      return facts != null
          && facts.slot() == null
          && facts.points.isEmpty()
          && TOTAL.matcher(facts.result).matches();
    }
  }

  static Row read(Element row, String matchday, String season, String organizer) {
    Elements cells = FfvbPage.cells(row);
    String reference = cells.getFirst().text();
    if (reference.isBlank() || cells.size() < 8) {
      return new Row(reference, matchday, null);
    }
    int pointsColumn = pointsColumn(cells.get(6));
    boolean merged = pointsColumn < 8;
    for (int i = 0; i <= pointsColumn && i < cells.size(); i++) {
      Element cell = cells.get(i);
      if (cell.hasAttr("rowspan") && !"1".equals(cell.attr("rowspan"))
          || cell.hasAttr("colspan") && !"1".equals(cell.attr("colspan")) && !(i == 6 && merged)) {
        return new Row(reference, matchday, null);
      }
    }
    Team home = team(cells.get(3));
    Team away = team(cells.get(5));
    if (home == null || away == null) {
      return new Row(reference, matchday, null);
    }
    String left = cells.get(6).text();
    String right = merged ? "" : cells.get(7).text();
    String total = left.isEmpty() || right.isEmpty() ? left + right : left + "/" + right;
    String points = cells.size() > pointsColumn ? cells.get(pointsColumn).text() : "";
    // Without a total, the adjacent cell can hold a label instead of set points.
    if (merged && total.isEmpty() && CONTROL_LABEL.matcher(points).matches()) {
      points = "";
    }
    return new Row(
        reference,
        matchday,
        new FfvbFacts(
            home,
            away,
            fullDate(knownDay(cells.get(1).text()), season),
            knownTime(cells.get(2).text()),
            total,
            points,
            FfvbDocuments.read(row, season, organizer, reference)));
  }

  private static int pointsColumn(Element total) {
    // An empty three-column cell covers both the total and the set points.
    if ("3".equals(total.attr("colspan")) && !total.hasText()) {
      return 6;
    }
    return "2".equals(total.attr("colspan")) ? 7 : 8;
  }

  /** A two-digit year belongs to the admitted season, including historical reconstruction. */
  private static String fullDate(String day, String season) {
    if (day.length() == 8 && day.charAt(5) == '/') {
      for (String year : season.split("/")) {
        if (year.endsWith(day.substring(6))) {
          return day.substring(0, 6) + year;
        }
      }
    }
    return day;
  }

  private static @Nullable Team team(Element cell) {
    Elements codes = cell.select("input[name=id_club][value]");
    if (codes.size() > 1 || cell.text().isBlank()) {
      return null;
    }
    return new Team(cell.text(), null, codes.attr("value").strip(), null);
  }

  private @Nullable ContextSlotKindEnum slot() {
    if ("xxxxx".equalsIgnoreCase(home.sourceName())
        || "xxxxx".equalsIgnoreCase(away.sourceName())) {
      return ContextSlotKindEnum.BYE;
    }
    if ("A déterminer".equalsIgnoreCase(home.sourceName())
        || "A déterminer".equalsIgnoreCase(away.sourceName())) {
      return ContextSlotKindEnum.UNDETERMINED_QUALIFIER;
    }
    return null;
  }

  static Calendar calendar(
      List<Row> rows, @Nullable FfvbExport export, List<Failure> scopeFailures) {
    List<Failure> failures = new ArrayList<>(scopeFailures);
    if (export != null) {
      failures.addAll(export.unattributed());
    }
    List<Match> matches = new ArrayList<>();
    List<ContextSlot> slots = new ArrayList<>();
    for (Row row : rows) {
      String reference = row.reference();
      FfvbFacts facts = row.facts();
      CSVRecord csv = export == null ? null : export.row(reference);
      if (facts == null) {
        failures.add(failure(reference, "invalid-row"));
      } else if (csv == null
          && (row.needsExport() || export != null && export.hasReference(reference))) {
        failures.add(failure(reference, "missing-match"));
      } else if (csv != null && !facts.agrees(csv, row.matchday())) {
        failures.add(failure(reference, "contradictory-match"));
      } else if (facts.slot() != null) {
        slots.add(new ContextSlot(reference, facts.slot()));
      } else {
        matches.add(facts.match(reference, csv, failures));
      }
    }
    return new Calendar(
        failures.stream().noneMatch(Failure::blocksCoverage), matches, slots, failures);
  }

  /** A value newly supplied on one page does not contradict a blank on the other. */
  boolean compatible(FfvbFacts other) {
    return sameName(home, other.home.sourceName())
        && sameName(away, other.away.sourceName())
        && compatible(home.clubReference(), other.home.clubReference())
        && compatible(away.clubReference(), other.away.clubReference())
        && compatibleDetails(other.date, other.time, other.result, other.points);
  }

  private boolean compatibleDetails(String day, String start, String total, String detail) {
    return compatible(date, day, FfvbFacts::parseDay)
        && compatible(time, start, value -> LocalTime.parse(value, TIME))
        && compatible(result, total, FfvbFacts::score)
        && compatible(points, detail, FfvbFacts::sets);
  }

  private static boolean compatible(String left, String right) {
    return left.isBlank() || right.isBlank() || left.equals(right);
  }

  /** Only two readable values can establish a conflict. Check each field independently. */
  private static <T> boolean compatible(
      String left, String right, Function<String, @Nullable T> parse) {
    if (compatible(left, right)) {
      return true;
    }
    try {
      T first = parse.apply(left);
      T second = parse.apply(right);
      return first == null || second == null || first.equals(second);
    } catch (DateTimeParseException invalid) {
      return true;
    }
  }

  private boolean agrees(CSVRecord csv, String matchday) {
    return identifies(csv, matchday)
        && (slot() != null || compatible(result, csv.get("Set").strip()));
  }

  private boolean identifies(CSVRecord csv, String matchday) {
    return !conflictingDay(matchday, csv.get("Jo").strip())
        && sameName(home, csv.get("EQA_nom"))
        && sameName(away, csv.get("EQB_nom"))
        && (slot() != null
            || agrees(home, csv.get("EQA_no").strip()) && agrees(away, csv.get("EQB_no").strip()));
  }

  /** Jo can contradict a numbered matchday. It never identifies a group or a round. */
  private static boolean conflictingDay(String heading, String exported) {
    String prefix = "Journée ";
    if (!heading.startsWith(prefix)) {
      return false;
    }
    Matcher day = DAY_NUMBER.matcher(heading.substring(prefix.length()));
    Matcher other = DAY_NUMBER.matcher(exported);
    return day.matches() && other.matches() && !day.group(1).equals(other.group(1));
  }

  private static boolean agrees(Team team, String code) {
    return !code.isEmpty() && (team.clubReference().isEmpty() || team.clubReference().equals(code));
  }

  private static boolean sameName(Team team, String sourceName) {
    return team.sourceName()
        .replace('’', '\'')
        .equalsIgnoreCase(sourceName.strip().replace('’', '\'').replaceAll("(?U)\\s+", " "));
  }

  private Match match(String reference, @Nullable CSVRecord csv, List<Failure> failures) {
    Facts.FactsBuilder facts = Facts.builder();
    Team first = home;
    Team second = away;
    if (csv != null) {
      first = new Team(home.sourceName(), null, csv.get("EQA_no").strip(), null);
      second = new Team(away.sourceName(), null, csv.get("EQB_no").strip(), null);
      if (!csv.get("Salle").isBlank()) {
        facts.venueName(JsonNullable.of(csv.get("Salle").strip()));
      }
      List<String> referees =
          List.of(csv.get("Arb1").strip(), csv.get("Arb2").strip()).stream()
              .filter(name -> !name.isEmpty())
              .toList();
      if (!referees.isEmpty()) {
        facts.referees(JsonNullable.of(referees));
      }
    }
    if (documents.information() != null) {
      facts.informationSheet(JsonNullable.of(documents.information()));
    }
    if (documents.scoresheet() != null) {
      facts.scoresheetUrl(JsonNullable.of(documents.scoresheet()));
    }
    schedule(facts, reference, csv, failures);
    String total = result.isEmpty() && csv != null ? csv.get("Set").strip() : result;
    if (!total.isEmpty()) {
      Result score = score(total);
      if (score == null) {
        failures.add(Failure.invalidResult(reference, ScoreNotation.parse(total)));
      } else {
        facts.result(JsonNullable.of(score));
      }
    }
    String exportedPoints = csv == null ? "" : csv.get("Score").strip();
    if (!points.isEmpty() || !exportedPoints.isEmpty()) {
      List<SetScore> detail = sets(points.isEmpty() ? exportedPoints : points);
      if (detail == null
          || !points.isEmpty()
              && !exportedPoints.isEmpty()
              && !detail.equals(sets(exportedPoints))) {
        failures.add(
            new Failure(reference, URI.create("urn:blockout:acquisition:invalid-sets"), false));
      } else {
        facts.sets(JsonNullable.of(detail));
      }
    }
    return new Match(reference, first, second, facts.build(), null);
  }

  private static String knownDay(String value) {
    return value.equals("0000-00-00") ? "" : value;
  }

  private static String knownTime(String value) {
    return value.equals("00:00") ? "" : value;
  }

  private void schedule(
      Facts.FactsBuilder facts, String reference, @Nullable CSVRecord csv, List<Failure> failures) {
    String exportedTime = csv == null ? "" : knownTime(csv.get("Heure").strip());
    String start = time.isEmpty() ? exportedTime : time;
    try {
      LocalDate day = parseDay(date);
      if (csv != null) {
        LocalDate exportedDay = parseDay(knownDay(csv.get("Date").strip()));
        // A changed schedule cannot supply just the missing half of the old one.
        if (day != null && exportedDay != null && !day.equals(exportedDay)
            || !exportedTime.isEmpty() && !start.equals(exportedTime)) {
          failures.add(failure(reference, "contradictory-match"));
          return;
        }
        if (day == null) {
          day = exportedDay;
        }
      }
      facts.localDate(JsonNullable.of(day));
    } catch (DateTimeParseException invalid) {
      failures.add(failure(reference, "invalid-date"));
    }
    if (start.isEmpty()) {
      facts.localTime(JsonNullable.of(null));
    } else {
      try {
        LocalTime.parse(start, TIME);
        facts.localTime(JsonNullable.of(start)).timeZone("Europe/Paris");
      } catch (DateTimeParseException invalid) {
        failures.add(failure(reference, "invalid-time"));
      }
    }
  }

  private static @Nullable LocalDate parseDay(String value) {
    return value.isEmpty()
        ? null
        : LocalDate.parse(value, value.contains("/") ? DATE : DateTimeFormatter.ISO_LOCAL_DATE);
  }

  private static @Nullable List<SetScore> sets(String detail) {
    List<SetScore> sets = new ArrayList<>();
    for (String part : detail.split(",", -1)) {
      Matcher set = POINTS.matcher(part.strip());
      if (!set.matches()) {
        return null;
      }
      try {
        sets.add(new SetScore(Integer.parseInt(set.group(1)), Integer.parseInt(set.group(2))));
      } catch (NumberFormatException overflow) {
        return null;
      }
    }
    return sets;
  }

  private static @Nullable Result score(String token) {
    Matcher total = TOTAL.matcher(token);
    if (total.matches()) {
      try {
        return new Result(
            ResultStateEnum.FINAL,
            Integer.valueOf(total.group(1)),
            Integer.valueOf(total.group(2)),
            null);
      } catch (NumberFormatException overflow) {
        return null;
      }
    }
    if (ScoreNotation.parse(token) != null
        && token
            .chars()
            .filter(Character::isLetter)
            .allMatch(letter -> letter == 'F' || letter == 'P')) {
      return new Result(ResultStateEnum.FINAL, null, null, token);
    }
    return null;
  }

  static Failure failure(String reference, String reason) {
    return new Failure(reference, URI.create("urn:blockout:acquisition:" + reason));
  }
}
