package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
import com.blockout.collector.acquisition.application.SportingObservation.CalendarTooLargeException;
import com.blockout.collector.acquisition.application.SportingObservation.Failure;
import com.blockout.collector.acquisition.application.SportingObservation.Standings;
import com.blockout.collector.acquisition.ffvb.FfvbFacts.Row;
import com.blockout.collector.acquisition.ffvb.FfvbPage.ExportForm;
import com.blockout.collector.generated.ingestion.model.StandingsPublicationStateEnum;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jspecify.annotations.Nullable;

/** One complete HTML response. Only explicit boundaries may partition a shared publication. */
final class FfvbCalendar {
  private record Fixture(Element row, String matchday) {}

  private final Document document;
  private final URI url;
  private final Map<String, String> selection;
  private final Map<String, Group> groups = new LinkedHashMap<>();
  private final Map<String, Group> references = new HashMap<>();
  private final Group unattributed = new Group();
  private boolean uncertainGroups;
  private @Nullable ExportForm form;

  FfvbCalendar(Document document, URI url) {
    this.document = document;
    this.url = url;
    selection = FfvbPage.requireContext(document, url);
    String pool = selection.getOrDefault("poule", "");
    Group current =
        pool.isBlank() ? unattributed : groups.computeIfAbsent(pool, key -> new Group());
    for (Element table : document.select("table:not(:has(table))")) {
      List<String> markers =
          table.select("input[name=poule]").stream()
              .map(input -> input.attr("value").strip())
              .distinct()
              .toList();
      if (!markers.isEmpty()) {
        if (!pool.isBlank() && !markers.equals(List.of(pool))) {
          throw new FfvbAcquisitionException("Contradictory FFVB pool selection");
        }
        if (markers.size() != 1 || markers.getFirst().isEmpty()) {
          current = unattributed;
          uncertainGroups = true;
        } else {
          current = groups.computeIfAbsent(markers.getFirst(), key -> new Group());
        }
      }
      List<Element> rows = table.select("tr");
      if (rows.isEmpty()) {
        continue;
      }
      List<String> heading = FfvbPage.cells(rows.getFirst()).eachText();
      if (heading.contains("Points") && heading.contains("Jou.")) {
        // A shared page prints the table before the group's fixtures. Never borrow the next
        // group's standings or matches when its marker disappears.
        if (pool.isBlank() && markers.isEmpty() && !current.fixtures.isEmpty()) {
          current = unattributed;
        }
        current.tables.add(rows);
        if (pool.isBlank() && current.tables.size() > 1) {
          current = unattributed;
        }
      } else if (heading.stream().anyMatch(FfvbCalendar::supported)
          || table.selectFirst("td.lienquestion_pt, td.lienblanc_pt[colspan=12]") != null) {
        current = index(rows, current, pool.isBlank());
      } else {
        continue;
      }
      uncertainGroups |= current == unattributed;
    }
    if (!pool.isBlank()) {
      qualifyIndividual(pool, current);
    }
  }

  /** The empty cell and the named pool must belong to the same published container. */
  private void qualifyIndividual(String pool, Group group) {
    boolean identified =
        document.select("input[name=poule],select[name=poule] option[selected]").stream()
            .anyMatch(control -> pool.equals(control.val()));
    if (identified && (!group.fixtures.isEmpty() || !group.tables.isEmpty())) {
      return;
    }
    for (Element cell : document.select("td")) {
      if (!cell.ownText().startsWith(pool + " - ")) {
        continue;
      }
      Element container = cell.closest("table");
      group.empty =
          group.fixtures.isEmpty()
              && group.tables.isEmpty()
              && container != null
              && container.select("td[colspan=11]:empty").stream()
                  .anyMatch(blank -> blank.closest("table") == container);
      return;
    }
    if (!identified && exportForm() == null) {
      groups.clear();
    }
  }

  /** Keep references from discarded groups and unsupported sections in the uniqueness check. */
  private Group index(List<Element> rows, Group group, boolean shared) {
    String section = "";
    for (Element row : rows) {
      List<Element> cells = FfvbPage.cells(row);
      if (cells.isEmpty()) {
        continue;
      }
      Element first = cells.getFirst();
      String text = first.text();
      boolean heading = supported(text);
      if (heading || first.is("td.lienblanc_pt[colspan=12]")) {
        section = text;
        if (shared && heading && !group.days.add(text)) {
          // A restarted schedule can be the only trace of a missing group boundary.
          group.ambiguous = true;
          group = unattributed;
        }
      } else if (row.hasText() && resemblesFixture(cells, !section.isEmpty())) {
        group.unsupported |= !supported(section);
        group.fixtures.add(new Fixture(row, section));
        if (!text.isBlank()) {
          references.merge(text, group, (left, right) -> left == right ? left : unattributed);
        }
      }
    }
    return group;
  }

  private static boolean resemblesFixture(List<Element> cells, boolean inSection) {
    Element first = cells.getFirst();
    if (first.hasClass("lienquestion_pt")) {
      return true;
    }
    // Only a full-width note is presentation. Leave ambiguous spans to the row parser.
    if (inSection) {
      return cells.size() > 1 || !first.is("[colspan=12]");
    }
    // Before any heading, wide layout rows can repeat links without either team.
    return cells.size() >= 6 && cells.size() <= 12
        || cells.size() > 3 && cells.get(3).hasText()
        || cells.size() > 5 && cells.get(5).hasText();
  }

  private static boolean supported(String heading) {
    return heading.startsWith("Journée ") || heading.startsWith("Tour ");
  }

  Set<String> groups() {
    if (uncertainGroups || groups.isEmpty()) {
      throw new FfvbAcquisitionException("Incomplete FFVB group boundaries");
    }
    return Collections.unmodifiableSet(groups.keySet());
  }

  private Group group(Target target) {
    FfvbPage.requireSelection(url, selection, target);
    String selected =
        target.groupReference() == null ? target.poolReference() : target.groupReference();
    Group group = groups.get(selected);
    if (group == null) {
      throw new FfvbAcquisitionException("Missing FFVB group");
    }
    return group;
  }

  /** Keep only attributable facts for an explicit alternative, never the source document. */
  FfvbComparison comparison(URI individual, String name) {
    Group group = groups.get(name);
    Fixtures fixtures = null;
    Standings table = null;
    try {
      Fixtures parsed = group.readFixtures();
      // A readable row can contradict its counterpart even without a usable export form.
      if (parsed.rows().stream().anyMatch(row -> row.facts() != null)) {
        fixtures = parsed;
      }
    } catch (FfvbAcquisitionException | CalendarTooLargeException invalid) {
      // A table on the same page can still be compared.
    }
    if (group.tables.size() == 1) {
      try {
        table = FfvbStandings.read(group.tables.getFirst());
      } catch (FfvbAcquisitionException invalid) {
        // An unreadable table cannot invalidate a separately attributable schedule.
      }
    }
    return new FfvbComparison(individual, url, fixtures, table);
  }

  /** A form used to identify an individual page also authorizes the same scoped export. */
  @Nullable ExportForm exportForm() {
    if (form == null) {
      form = FfvbPage.export(document, selection);
    }
    return form;
  }

  /** The deferred CSV may only supplement references already seen in the original page. */
  record ExportContext(String organizer, Set<String> references) {
    FfvbExport read(byte[] body) {
      return FfvbExport.read(body, organizer, references);
    }
  }

  ExportContext exportContext() {
    return new ExportContext(selection.get("codent"), Set.copyOf(references.keySet()));
  }

  /** Row evidence detached from the document, including exclusions for this pool only. */
  record Fixtures(List<Row> rows, List<Failure> rejected) {
    boolean incompleteStructure() {
      return !rejected.isEmpty() || rows.stream().anyMatch(row -> row.facts() == null);
    }

    /** A pool-level follow-up cannot prove that all totals on the page were already accepted. */
    boolean needsExport() {
      return rows.stream().anyMatch(Row::needsExport);
    }

    Calendar calendar(@Nullable FfvbExport export) {
      List<Failure> failures = new ArrayList<>(rejected);
      if (export != null) {
        failures.addAll(export.unattributed());
      }
      return FfvbFacts.calendar(rows, export, failures);
    }
  }

  Fixtures fixtures(Target target) {
    return group(target).readFixtures();
  }

  Standings standings(Target target) {
    Group group = group(target);
    if (group.empty) {
      return new Standings(StandingsPublicationStateEnum.NOT_PUBLISHED, List.of(), List.of());
    }
    if (group.tables.size() != 1) {
      throw new FfvbAcquisitionException("Missing or ambiguous FFVB standings");
    }
    return FfvbStandings.read(group.tables.getFirst());
  }

  private final class Group {
    private final Set<String> days = new HashSet<>();
    private final List<List<Element>> tables = new ArrayList<>();
    private final List<Fixture> fixtures = new ArrayList<>();
    private Fixtures parsed;
    private boolean unsupported;
    private boolean ambiguous;
    private boolean empty;

    /**
     * Discovery and standings alone do not require interpreting fixture facts or document forms.
     */
    private Fixtures readFixtures() {
      if (unsupported) {
        throw FfvbAcquisitionException.unsupportedCalendar();
      }
      if (ambiguous || fixtures.isEmpty() && !empty) {
        throw new FfvbAcquisitionException("Missing or ambiguous FFVB calendar");
      }
      if (parsed == null) {
        List<Failure> failures = new ArrayList<>();
        // A CSV cannot resolve a reference assigned to conflicting HTML rows or groups.
        Map<String, Row> unique = new LinkedHashMap<>();
        Set<String> conflicts = new HashSet<>();
        for (Fixture fixture : fixtures) {
          Row row =
              FfvbFacts.read(
                  fixture.row(),
                  fixture.matchday(),
                  selection.get("saison"),
                  selection.get("codent"));
          String reference = row.reference();
          if (reference.isBlank()) {
            failures.add(FfvbFacts.failure("row", "invalid-row"));
            continue;
          }
          Row previous = unique.putIfAbsent(reference, row);
          if ((references.get(reference) != this || previous != null && !previous.equals(row))
              && conflicts.add(reference)) {
            failures.add(FfvbFacts.failure(reference, "contradictory-match"));
          }
        }
        unique.keySet().removeAll(conflicts);
        Calendar.requireCapacity(unique.size() + failures.size());
        parsed = new Fixtures(List.copyOf(unique.values()), List.copyOf(failures));
      }
      return parsed;
    }
  }
}
