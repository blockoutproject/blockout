package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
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
  private enum Section {
    NONE,
    SUPPORTED,
    UNSUPPORTED
  }

  /** Detached HTML evidence only. A comparison never requests an export for missing club codes. */
  record Content(List<Row> fixtures, Standings table) {}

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
    Section section = Section.NONE;
    for (Element row : rows) {
      List<Element> cells = FfvbPage.cells(row);
      if (cells.isEmpty()) {
        continue;
      }
      Element first = cells.getFirst();
      String text = first.text();
      boolean heading = supported(text);
      if (heading || first.is("td.lienblanc_pt[colspan=12]")) {
        section = heading ? Section.SUPPORTED : Section.UNSUPPORTED;
        if (shared && heading && !group.days.add(text)) {
          // A restarted schedule can be the only trace of a missing group boundary.
          group.ambiguous = true;
          group = unattributed;
        }
      } else if (first.is("td:not([colspan])")
          && row.hasText()
          && (section != Section.NONE
              || first.hasClass("lienquestion_pt")
              || resemblesFixture(cells))) {
        group.unsupported |= section != Section.SUPPORTED;
        group.fixtures.add(row);
        if (!text.isBlank()) {
          references.merge(text, group, (left, right) -> left == right ? left : unattributed);
        }
      }
    }
    return group;
  }

  private static boolean resemblesFixture(List<Element> cells) {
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

  /** Check unadmitted groups structurally, without parsing or keeping their sporting facts. */
  boolean hasBothRoles(String name) {
    Group group = groups.get(name);
    return !group.unsupported
        && !group.ambiguous
        && !group.fixtures.isEmpty()
        && group.tables.size() == 1
        && group.tables.getFirst().size() > 1;
  }

  /** Only unambiguous rows and a published table can corroborate an individual menu link. */
  @Nullable Content content(Target target) {
    try {
      Group group = group(target);
      List<Row> rows = group.rows(target);
      if (uncertainGroups || !group.failures.isEmpty() || rows.isEmpty()) {
        return null;
      }
      // The shared page must also be able to supply any club codes missing from its HTML.
      boolean shared = selection.getOrDefault("poule", "").isBlank();
      Set<String> seen = new HashSet<>();
      for (Row row : rows) {
        if (row.facts() == null
            || !seen.add(row.reference())
            || shared && row.needsExport() && exportForm() == null) {
          return null;
        }
      }
      Standings table = standings(target);
      return table.publicationState() == StandingsPublicationStateEnum.PUBLISHED
          ? new Content(List.copyOf(rows), table)
          : null;
    } catch (FfvbAcquisitionException invalid) {
      return null;
    }
  }

  boolean needsExport(Target target) {
    return group(target).rows(target).stream()
        .anyMatch(row -> row.needsExport() || target.pointsFollowUp() && row.needsPoints());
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
  record Fixtures(List<Row> rows, List<Failure> rejected, boolean pointsFollowUp) {
    Calendar calendar(@Nullable FfvbExport export) {
      List<Failure> failures = new ArrayList<>(rejected);
      if (export != null) {
        failures.addAll(export.unattributed());
      }
      if (pointsFollowUp) {
        for (Row row : rows) {
          if (row.needsPoints()
              && !row.needsExport()
              && (export == null || !export.references().contains(row.reference()))) {
            failures.add(
                new Failure(
                    row.reference(), URI.create("urn:blockout:acquisition:missing-match"), false));
          }
        }
      }
      return FfvbFacts.calendar(rows, export, failures);
    }
  }

  Fixtures fixtures(Target target) {
    Group group = group(target);
    return new Fixtures(
        List.copyOf(group.rows(target)), List.copyOf(group.failures), target.pointsFollowUp());
  }

  Calendar calendar(Target target, @Nullable FfvbExport export) {
    return fixtures(target).calendar(export);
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
    private final List<Element> fixtures = new ArrayList<>();
    private final List<Failure> failures = new ArrayList<>();
    private List<Row> rows;
    private boolean unsupported;
    private boolean ambiguous;
    private boolean empty;

    /**
     * Discovery and standings alone do not require interpreting fixture facts or document forms.
     */
    private List<Row> rows(Target target) {
      if (unsupported) {
        throw FfvbAcquisitionException.unsupportedCalendar();
      }
      if (ambiguous || fixtures.isEmpty() && !empty) {
        throw new FfvbAcquisitionException("Missing or ambiguous FFVB calendar");
      }
      if (rows == null) {
        List<Row> parsed = new ArrayList<>();
        for (Element fixture : fixtures) {
          Row row = FfvbFacts.read(fixture, target.seasonLabel(), target.organizerReference());
          String reference = row.reference();
          if (!reference.isBlank() && references.get(reference) != this) {
            failures.add(FfvbFacts.failure(reference, "contradictory-match"));
          } else {
            parsed.add(row);
          }
        }
        rows = parsed;
      }
      return rows;
    }
  }
}
