package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.ProviderQuery;
import com.blockout.collector.acquisition.application.SportingObservation.InformationSheet;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.hc.core5.http.NameValuePair;
import org.apache.hc.core5.http.message.BasicNameValuePair;
import org.apache.hc.core5.net.URIBuilder;
import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.FormElement;

/** Contextual HTML qualification shared by FFVB calendar and official standings interpretation. */
public final class FfvbPage {
  static final Charset CHARSET = Charset.forName("windows-1252");
  static final String EXPORT_FORM = "form[action$=vbspo_calendrier_export.php]";
  static final String RESULTS_HOST = "www.ffvbbeach.org";
  private static final String CALENDAR_MODE = "calend";
  private static final String COMPLETE_CALENDAR = "COMPLET";
  private static final String INFORMATION_PATH = "/ffvbapp/adressier/fiche_match_ffvb.php";
  private static final String SCORESHEET_PATH = "/ffvbapp/resu/ffvolley_fdme.php";
  private final FfvbScope scope;
  private final ExportForm export;
  private final List<StandingsTable> standings;
  private final Map<String, DocumentReferences> matches;
  private final Set<String> allReferences;
  private final Set<String> ambiguousReferences;
  private final boolean calendarPresent;
  private final boolean qualifiedEmpty;
  private final boolean unsupportedCalendarFormat;

  /** Requests the full calendar in discovery and in subsequent eligible sporting reads. */
  static URI completeCalendarUrl(URI url) throws URISyntaxException {
    return new URIBuilder(url).setParameter(CALENDAR_MODE, COMPLETE_CALENDAR).build();
  }

  /** Decodes bounded FFVB HTML with its response URL and native document base. */
  public static Document document(byte[] body, URI url) {
    return Jsoup.parse(new String(body, CHARSET), url.toString());
  }

  /**
   * Checks the actual published export form and associates tables using published pool context.
   *
   * @param body bounded complete-calendar HTML bytes
   * @param url actual complete-calendar URL
   * @param scope backend-qualified expected context
   */
  public FfvbPage(byte[] body, URI url, FfvbScope scope) {
    this(new Publication(url, document(body, url)), scope, url);
  }

  FfvbPage(Publication publication, FfvbScope scope, URI admittedUrl) {
    this.scope = scope;
    export = publication.export;
    Map<String, String> fields = export.fields();
    if (!scope.seasonLabel().equals(fields.get("cal_saison"))
        || !scope.organizerReference().equals(fields.get("cal_codent"))
        || !value(scope.tourReference()).equals(fields.get("cal_codtour"))
        || !"".equals(fields.get("rech_equipe"))
        || !"RES".equals(fields.get("type"))) {
      throw new FfvbAcquisitionException("FFVB context does not match the admitted scope");
    }
    if (!publication.url.equals(admittedUrl)
        && (publication.division || isDivision(query(admittedUrl)))) {
      throw new FfvbAcquisitionException("Redirected FFVB division");
    }
    String selected =
        scope.groupReference() == null ? scope.poolReference() : scope.groupReference();
    boolean grouped = fields.get("cal_codpoule").isEmpty();
    if (grouped && scope.tourReference() == null) {
      // The physical division is independent of the catalogue's original competition key.
      if (!publication.division
          || scope.groupReference() != null
          || !publication.groups.containsKey(selected)) {
        throw new FfvbAcquisitionException("Unqualified FFVB division pool");
      }
    } else if (grouped
        ? !fields.get("cal_coddiv").equals(scope.competitionReference())
        : !scope.poolReference().equals(fields.get("cal_codpoule"))) {
      throw new FfvbAcquisitionException("Unqualified FFVB pool context");
    }
    Group group = publication.group(selected, grouped);
    if (publication.contradictoryGroup || group.ambiguousBoundary) {
      throw new FfvbAcquisitionException("Contradictory FFVB group context");
    }
    standings = group.standings;
    matches = Collections.unmodifiableMap(group.matches);
    allReferences = Collections.unmodifiableSet(publication.allReferences);
    ambiguousReferences = Collections.unmodifiableSet(publication.ambiguousReferences);
    // Positive empty-pool context uses the named published scope and its native empty container.
    // An unknown pool, shared round without its group or header-only export supplies no such proof.
    unsupportedCalendarFormat = group.unsupportedCalendarFormat;
    qualifiedEmpty =
        !grouped
            && !unsupportedCalendarFormat
            && !group.calendarPresent
            && standings.isEmpty()
            && publication.emptyPoolContainer;
    calendarPresent = !unsupportedCalendarFormat && (group.calendarPresent || qualifiedEmpty);
  }

  private static Map<String, String> query(URI url) {
    return ProviderQuery.fields(
        url, () -> new FfvbAcquisitionException("Contradictory FFVB calendar URL fields"));
  }

  private static boolean isDivision(Map<String, String> query) {
    return query.containsKey("division")
        && !query.containsKey("tour")
        && !query.containsKey("poule");
  }

  /** Detached form, standings cells and match references shared by all scopes of a publication. */
  static final class Publication {
    private final ExportForm export;
    private final Map<String, Group> groups = new LinkedHashMap<>();
    private final Set<String> allReferences = new LinkedHashSet<>();
    private final Set<String> ambiguousReferences = new LinkedHashSet<>();
    private final URI url;
    private final boolean division;
    private final boolean emptyPoolContainer;
    private boolean contradictoryGroup;

    Publication(URI url, Document page) {
      Map<String, String> query = query(url);
      if (!COMPLETE_CALENDAR.equals(query.get(CALENDAR_MODE))) {
        throw new FfvbAcquisitionException("A complete FFVB calendar is required");
      }
      export = selectExport(page);
      if (!export
          .fields()
          .keySet()
          .containsAll(
              List.of(
                  "cal_saison",
                  "cal_codent",
                  "cal_codpoule",
                  "cal_coddiv",
                  "cal_codtour",
                  "typ_edition",
                  "type",
                  "rech_equipe"))) {
        throw new FfvbAcquisitionException("Incomplete FFVB export form");
      }
      this.url = url;
      String pool = export.fields().get("cal_codpoule");
      division = isDivision(query);
      if (division
          && (!pool.isEmpty()
              || !export.fields().get("cal_codtour").isEmpty()
              || export.fields().get("cal_coddiv").isBlank()
              || !export.fields().get("cal_coddiv").equals(query.get("division"))
              || !export.fields().get("cal_saison").equals(query.get("saison"))
              || !export.fields().get("cal_codent").equals(query.get("codent")))) {
        throw new FfvbAcquisitionException("Contradictory FFVB division context");
      }
      indexTables(page);
      Group initial = groups.get(null);
      emptyPoolContainer =
          !pool.isEmpty()
              && (initial == null || !initial.calendarPresent && initial.standings.isEmpty())
              && hasEmptyPoolContainer(page, pool);
    }

    private static boolean hasEmptyPoolContainer(Document page, String pool) {
      String poolHeading = pool + " - ";
      return page.select("td[colspan=11]").stream()
              .anyMatch(cell -> cell.text().isBlank() && cell.children().isEmpty())
          && page.select("td").stream()
              .map(cell -> cell.ownText().strip())
              .anyMatch(
                  text -> text.startsWith(poolHeading) && text.length() > poolHeading.length());
    }

    private void indexTables(Document page) {
      String publishedPool = export.fields().get("cal_codpoule");
      String currentGroup = null;
      for (Element table : page.select("table")) {
        if (table.select("table").size() > 1) {
          continue;
        }
        Set<String> pools =
            table.select("input[name=poule]").stream()
                .map(input -> input.attr("value"))
                .collect(Collectors.toSet());
        if (pools.size() > 1) {
          contradictoryGroup = true;
          return;
        }
        if (pools.size() == 1) {
          currentGroup = pools.iterator().next();
        }
        List<Element> rows = table.select("tr");
        if (rows.isEmpty()) {
          continue;
        }
        List<String> heading = cells(rows.getFirst());
        Group group = groups.computeIfAbsent(currentGroup, ignored -> new Group());
        if (heading.contains("Points") && heading.contains("Jou.")) {
          // A division publishes its table before the fixtures. A first table appearing after
          // them may belong to a neighbor whose marker is missing.
          if (division && group.calendarPresent && group.standings.isEmpty()) {
            group.ambiguousBoundary = true;
          }
          group.standings.add(new StandingsTable(rows.stream().map(FfvbPage::cells).toList()));
        }
        boolean supported = heading.stream().anyMatch(Publication::isSupportedCalendarHeading);
        boolean unsupported =
            (division
                    || !publishedPool.isEmpty()
                        && (currentGroup == null || publishedPool.equals(currentGroup)))
                && hasUnsupportedCalendarSection(rows);
        group.unsupportedCalendarFormat |= unsupported;
        if (supported || division && unsupported) {
          // Two tables before fixtures leave their pool unknown. A trailing extra table alone
          // affects standings only.
          if (division && group.standings.size() > 1) {
            group.ambiguousBoundary = true;
          }
          group.calendarPresent = true;
          indexFixtures(rows, group, supported);
        }
      }
    }

    private void indexFixtures(List<Element> rows, Group group, boolean supported) {
      for (Element row : rows) {
        List<String> cells = cells(row);
        if (cells.isEmpty() || cells.getFirst().isEmpty()) {
          continue;
        }
        String reference = cells.getFirst();
        // A restarted calendar can be the only trace of a missing pool marker and table.
        if (division
            && cells.size() == 1
            && isSupportedCalendarHeading(reference)
            && !group.matchdays.add(reference)) {
          group.ambiguousBoundary = true;
        }
        boolean readable = supported && cells.size() >= 6;
        // In a recognized calendar the first data column identifies even a shortened row.
        // Section headings and merged notes do not supply a match reference.
        boolean dataRow = supported && cells.size() > 1 && row.child(0).is("td:not([colspan])");
        if (readable || division && (dataRow || hasMatchReference(row))) {
          indexReference(reference, group, row, readable);
        }
      }
    }

    /** Unreadable division rows still identify references that a sibling cannot claim. */
    private void indexReference(String reference, Group group, Element row, boolean readable) {
      boolean first = allReferences.add(reference);
      if (!readable
          || !first
              && export.fields().get("cal_codpoule").isEmpty()
              && !group.matches.containsKey(reference)) {
        ambiguousReferences.add(reference);
      }
      group.matches.merge(
          reference,
          readable ? documents(row, export.fields(), reference) : DocumentReferences.NONE,
          DocumentReferences::merge);
    }

    private static boolean isSupportedCalendarHeading(String title) {
      return title.startsWith("Journée ") || title.startsWith("Tour ");
    }

    /** Detects native match rows that actually belong to an unsupported calendar section. */
    private boolean hasUnsupportedCalendarSection(List<Element> rows) {
      boolean unsupportedSection = false;
      for (Element row : rows) {
        if (row.childrenSize() == 1 && row.child(0).is("td[colspan=12]")) {
          unsupportedSection =
              row.child(0).hasClass("lienblanc_pt") && !isSupportedCalendarHeading(row.text());
        } else if (unsupportedSection
            && (division || row.childrenSize() >= 6)
            && hasMatchReference(row)) {
          return true;
        }
      }
      return false;
    }

    private static boolean hasMatchReference(Element row) {
      return row.childrenSize() > 0
          && row.child(0).is("td.lienquestion_pt")
          && !row.child(0).text().isBlank();
    }

    private Group group(String selected, boolean grouped) {
      Group explicit = groups.get(selected);
      Group initial = grouped ? null : groups.get(null);
      if (initial == null) {
        return explicit == null ? new Group() : explicit;
      }
      if (explicit == null) {
        return initial;
      }
      // A single-pool form already attributes leading tables before any explicit group marker.
      Group combined = new Group();
      combined.calendarPresent = initial.calendarPresent || explicit.calendarPresent;
      combined.unsupportedCalendarFormat =
          initial.unsupportedCalendarFormat || explicit.unsupportedCalendarFormat;
      combined.standings.addAll(initial.standings);
      combined.standings.addAll(explicit.standings);
      combined.matches.putAll(initial.matches);
      explicit.matches.forEach(
          (reference, documents) ->
              combined.matches.merge(reference, documents, DocumentReferences::merge));
      return combined;
    }
  }

  private static final class Group {
    private final List<StandingsTable> standings = new ArrayList<>();
    private final Map<String, DocumentReferences> matches = new LinkedHashMap<>();
    private final Set<String> matchdays = new LinkedHashSet<>();
    private boolean calendarPresent;
    private boolean ambiguousBoundary;
    private boolean unsupportedCalendarFormat;
  }

  /** Rejects a known unsupported calendar independently of official standings. */
  void requireSupportedCalendarFormat() {
    if (unsupportedCalendarFormat) {
      throw FfvbAcquisitionException.unsupportedCalendar();
    }
  }

  String organizerReference() {
    return scope.organizerReference();
  }

  /**
   * Resolves the provider-published export action.
   *
   * @return the published export action, still subject to the existing HTTP origin allowlist
   */
  URI exportUrl() {
    return URI.create(export.action());
  }

  /**
   * Preserves the native form values for the bounded export request.
   *
   * @return native published form values; no guessed pool inventory or transport instructions
   */
  List<NameValuePair> exportFields() {
    return export.fields().entrySet().stream()
        .<NameValuePair>map(field -> new BasicNameValuePair(field.getKey(), field.getValue()))
        .toList();
  }

  /**
   * Exposes match references attributed to the selected contextual group.
   *
   * @return actual published match references for the selected contextual group
   */
  Set<String> references() {
    return matches.keySet();
  }

  /** Independently accepted document proposals. Null leaves any retained reference intact. */
  record DocumentReferences(InformationSheet information, URI scoresheet) {
    private static final DocumentReferences NONE = new DocumentReferences(null, null);

    /** Repeated rows name the same match; the first qualified scoresheet wins. */
    private DocumentReferences merge(DocumentReferences later) {
      return scoresheet != null || later.information == null ? this : later;
    }
  }

  /**
   * Reads official document forms from the exact match rows already attributed to this pool or
   * group. FFVB can replace the information-sheet form with a scoresheet form after a result. The
   * qualified scoresheet form supplies the same identifiers for the information-sheet route.
   * Missing or unqualified forms supply no withdrawal and cannot invalidate the sporting row.
   *
   * @param reference qualified native match code in this group
   * @return separate optional information and scoresheet references
   */
  DocumentReferences documents(String reference) {
    return matches.getOrDefault(reference, DocumentReferences.NONE);
  }

  private static DocumentReferences documents(
      Element row, Map<String, String> exportFields, String reference) {
    boolean hasInformationForm = false;
    URI scoresheet = null;
    for (Element candidate : row.select("form[method=post][action]")) {
      if (!(candidate instanceof FormElement form)) {
        continue;
      }
      URI action = documentAction(form);
      if (action == null) {
        continue;
      }
      if (INFORMATION_PATH.equals(action.getRawPath())
          && action.getRawQuery() == null
          && matchesDocumentFields(requestFields(form), "wss_saison", exportFields, reference)) {
        hasInformationForm = true;
      } else if (scoresheet == null
          && SCORESHEET_PATH.equals(action.getRawPath())
          && form.formData().isEmpty()
          && matchesDocumentFields(
              new URIBuilder(action).getQueryParams(), "saison", exportFields, reference)) {
        // The relay replays this empty form as GET. Repeats address the same qualified match.
        scoresheet = action;
      }
    }
    if (!hasInformationForm && scoresheet == null) {
      return DocumentReferences.NONE;
    }
    return new DocumentReferences(
        new InformationSheet(
            exportFields.get("cal_saison"), exportFields.get("cal_codent"), reference),
        scoresheet);
  }

  /** Refuses a document form outside the qualified FFVB HTTPS origin before using its fields. */
  private static URI documentAction(FormElement form) {
    URI action;
    try {
      action = URI.create(form.absUrl("action"));
    } catch (IllegalArgumentException invalid) {
      return null;
    }
    return hasOfficialResultsOrigin(action) ? action : null;
  }

  static boolean hasOfficialResultsOrigin(URI url) {
    return "https".equalsIgnoreCase(url.getScheme())
        && RESULTS_HOST.equalsIgnoreCase(url.getHost())
        && (url.getPort() == -1 || url.getPort() == 443)
        && url.getRawUserInfo() == null
        && url.getRawFragment() == null;
  }

  /** Matches the three published identifiers once each, regardless of their order. */
  private static boolean matchesDocumentFields(
      List<NameValuePair> fields,
      String seasonField,
      Map<String, String> exportFields,
      String reference) {
    return fields.size() == 3
        && fields.contains(new BasicNameValuePair(seasonField, exportFields.get("cal_saison")))
        && fields.contains(new BasicNameValuePair("codent", exportFields.get("cal_codent")))
        && fields.contains(new BasicNameValuePair("codmatch", reference));
  }

  /**
   * Retains the actual references of every contextual group in this shared resource.
   *
   * @return published references without inferred code-prefix membership
   */
  Set<String> allReferences() {
    return allReferences;
  }

  /** A shared export cannot resolve a truncated row or a reference held by multiple groups. */
  Set<String> ambiguousReferences() {
    return ambiguousReferences;
  }

  /**
   * Distinguishes a recognized calendar from an arbitrary successful HTML response.
   *
   * @return whether a full calendar section was positively recognized
   */
  boolean calendarPresent() {
    return calendarPresent;
  }

  /**
   * Exposes only the official table attributed to this scope.
   *
   * @return the qualified official table, or null when publication was not established
   * @throws FfvbAcquisitionException if several tables compete for the same scope
   */
  List<List<String>> standings() {
    if (standings.size() > 1) {
      throw new FfvbAcquisitionException("Ambiguous FFVB standings context");
    }
    return standings.isEmpty() ? null : standings.getFirst().rows();
  }

  private record StandingsTable(List<List<String>> rows) {}

  /**
   * Distinguishes positive empty-pool evidence from missing publication context.
   *
   * @return positively attributed named pool with the provider's empty calendar container
   */
  boolean qualifiedEmpty() {
    return qualifiedEmpty;
  }

  /**
   * Reads direct cells without mixing nested unrelated tables.
   *
   * @param row one HTML row
   * @return direct cell text, excluding nested unrelated tables
   */
  private static List<String> cells(Element row) {
    return row.children().stream()
        .filter(cell -> cell.tagName().equals("td") || cell.tagName().equals("th"))
        .map(Element::text)
        .map(String::strip)
        .toList();
  }

  /** Shares the native submitted order and values between qualification and the export request. */
  private static ExportForm selectExport(Document page) {
    for (Element candidate : page.select(EXPORT_FORM)) {
      if (candidate instanceof FormElement form) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (Connection.KeyVal field : form.formData()) {
          if (fields.putIfAbsent(field.key(), field.value()) != null) {
            throw new IllegalStateException("Duplicate FFVB export form field");
          }
        }
        if ("E".equals(fields.get("typ_edition"))) {
          return new ExportForm(form.absUrl("action"), fields);
        }
      }
    }
    throw new FfvbAcquisitionException("Missing FFVB export context");
  }

  private record ExportForm(String action, Map<String, String> fields) {}

  private static List<NameValuePair> requestFields(FormElement form) {
    return form.formData().stream()
        .<NameValuePair>map(field -> new BasicNameValuePair(field.key(), field.value()))
        .toList();
  }

  /**
   * Uses the provider form representation for an absent optional reference.
   *
   * @param value optional contextual reference
   * @return provider form's native empty representation
   */
  private static String value(String value) {
    return value == null ? "" : value;
  }
}
