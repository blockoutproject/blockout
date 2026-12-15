package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.FfvbAcquisitionException;
import com.blockout.collector.acquisition.application.ProviderQuery;
import com.blockout.collector.acquisition.application.SportingObservation;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.Connection;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.FormElement;
import org.springframework.stereotype.Component;

/**
 * Interprets published seasonal FFVB navigation without inferred inventories or code partitions.
 */
@Component
public class FfvbDiscovery {
  private static final Set<String> EXCLUDED =
      Set.of("LIGU", "LIGY", "LIMART", "LIMY", "LIRE", "AALNV");
  private static final String CALENDAR_SCRIPT = "vbspo_calendrier.php";
  private static final String RESULT_SUBMISSION_PATH = "/ffvbapp/resu/saisie_resu.php";
  private static final Pattern RESULTS_LINK =
      Pattern.compile(
          "^[a-z][a-z0-9+.-]*://(?:[^/?#]*@)?" + Pattern.quote(FfvbPage.RESULTS_HOST) + "(?=[:/])",
          Pattern.CASE_INSENSITIVE);
  private static final Pattern BEACH_SERIES_TIER =
      Pattern.compile("\\bS2\\s*-\\s*(?:250|500|750|1000)\\b");

  /** Accumulates one binding's menu and round pages, keeping disputed identities excluded. */
  static final class Catalog {
    private record Key(String competition, String tour, String pool) {}

    private final Map<Key, SportingObservation.Pool> pools = new LinkedHashMap<>();
    private final Set<Key> conflicts = new HashSet<>();
    private boolean seasonal;
    private String pageFailure;

    private void add(SportingObservation.Pool pool) {
      Key key = new Key(pool.competitionReference(), pool.tourReference(), pool.poolReference());
      if (!conflicts.contains(key)) {
        SportingObservation.Pool previous = pools.putIfAbsent(key, pool);
        if (previous == null || previous.equals(pool)) {
          return;
        }
        conflicts.add(key);
        pools.remove(key);
      }
      incomplete("Conflicting FFVB pool references");
    }

    private void incomplete(String cause) {
      if (pageFailure == null) {
        pageFailure = cause;
      }
    }

    boolean seasonal() {
      return seasonal;
    }

    boolean pageComplete() {
      return pageFailure == null;
    }

    String pageFailure() {
      return pageFailure;
    }

    List<SportingObservation.Pool> pools() {
      return List.copyOf(pools.values());
    }
  }

  /** Interprets an ordinary entry page in isolation. */
  Catalog parse(Document page, String season, String organizer) {
    requireContext(URI.create(page.location()), season, organizer);
    Catalog catalog = new Catalog();
    read(page, season, organizer, catalog);
    return catalog;
  }

  /**
   * Adds a menu or shared round to the catalog. Only a navigation page can lead to another menu. A
   * recognized menu can lead only to its own qualified shared rounds.
   */
  List<URI> read(Document page, String season, String organizer, Catalog catalog) {
    // A redirect covers its final URI only when this response was fully interpreted.
    catalog.pageFailure = null;
    boolean seasonProven = false;
    for (Element control :
        page.select("select[name=saison] option[selected], input[name=saison]")) {
      String selected = optional(control.attr("value"));
      if (selected != null) {
        if (!season.equals(selected)) {
          throw invalid();
        }
        seasonProven = true;
      }
    }
    if (page.selectFirst(FfvbPage.EXPORT_FORM) instanceof FormElement form) {
      round(page, form, URI.create(page.location()), season, organizer, catalog);
      return List.of();
    }
    Element menu = page.selectFirst("#menu");
    List<Element> links =
        menu == null ? page.select("select option[value]") : menu.select("a[href]");
    boolean recognized =
        menu != null && menu.text().contains("Compétitions")
            || links.stream()
                .anyMatch(
                    link -> link.attr("value").contains(CALENDAR_SCRIPT) && pack(link) != null);
    if (!recognized) {
      List<URI> navigation =
          publishedNavigation(page).stream()
              .filter(NavigationLink::isNavigation)
              .map(NavigationLink::target)
              .toList();
      if (navigation.isEmpty()) {
        throw invalid();
      }
      return navigation;
    }
    List<URI> rounds = new ArrayList<>();
    for (Element link : links) {
      String attribute = link.hasAttr("href") ? "href" : "value";
      String value = link.attr(attribute);
      if (!value.contains(CALENDAR_SCRIPT)) {
        continue;
      }
      String pack = pack(link);
      if (excludedCompetition(pack + " " + link.text())) {
        continue;
      }
      try {
        URI calendar = URI.create(link.absUrl(attribute));
        if (!FfvbPage.hasOfficialResultsOrigin(calendar)
            || !hasResultsPath(calendar)
            || !calendar.getPath().endsWith("/" + CALENDAR_SCRIPT)) {
          catalog.incomplete("Unsupported FFVB calendar URL");
          continue;
        }
        Map<String, String> fields = query(calendar);
        if (excludedOrganizer(fields.get("codent"))) {
          continue;
        }
        if (!matchesSeasonAndOrganizer(fields, season, organizer)) {
          catalog.incomplete("FFVB calendar link does not match the season and organizer");
          continue;
        }
        if (sharedRound(fields)) {
          rounds.add(FfvbPage.completeCalendarUrl(calendar));
          seasonProven = true;
          continue;
        }
        String pool = optional(fields.get("poule"));
        if (pool == null) {
          catalog.incomplete("FFVB calendar link has no pool or shared round");
          continue;
        }
        seasonProven = true;
        if (pack == null || pack.isBlank() || link.text().isBlank()) {
          catalog.incomplete("FFVB calendar link lacks a pack or pool name");
          continue;
        }
        String tour = optional(fields.get("tour"));
        String competition = Objects.requireNonNullElse(optional(fields.get("coddiv")), pack);
        String group = tour == null ? null : pool;
        URI full = FfvbPage.completeCalendarUrl(calendar);
        catalog.add(
            new SportingObservation.Pool(
                pack, competition, pool, tour, group, full, full, link.text()));
      } catch (IllegalArgumentException | URISyntaxException | FfvbAcquisitionException failure) {
        catalog.incomplete("Invalid FFVB calendar URL");
      }
    }
    if (!seasonProven) {
      throw invalid();
    }
    catalog.seasonal = true;
    return rounds;
  }

  /**
   * Refuses a contradictory root or redirect before traversing any of its links.
   *
   * @param url actual source URL
   * @param season expected sporting year
   * @param organizer expected supported organizer
   */
  public void requireContext(URI url, String season, String organizer) {
    if (optional(organizer) == null || excludedOrganizer(organizer)) {
      throw invalid();
    }
    Map<String, String> fields = query(url);
    if ((optional(fields.get("saison")) != null && !season.equals(fields.get("saison")))
        || (fields.containsKey("codent") && !organizer.equals(fields.get("codent")))) {
      throw invalid();
    }
  }

  /** Uses submitted form controls and published group markers, never match-code prefixes. */
  private void round(
      Document page, FormElement form, URI url, String season, String organizer, Catalog catalog) {
    Map<String, String> fields = new LinkedHashMap<>();
    for (Connection.KeyVal field : form.formData()) {
      String previous = fields.putIfAbsent(field.key(), field.value());
      if (previous != null && !previous.equals(field.value())) {
        throw invalid();
      }
    }
    Map<String, String> context = query(url);
    String division = fields.get("cal_coddiv");
    String tour = fields.get("cal_codtour");
    if (!"".equals(fields.get("cal_codpoule"))
        || division == null
        || division.isBlank()
        || tour == null
        || tour.isBlank()
        || !season.equals(fields.get("cal_saison"))
        || !organizer.equals(fields.get("cal_codent"))
        || !division.equals(context.get("division"))
        || !tour.equals(context.get("tour"))) {
      throw invalid();
    }
    URI calendar;
    try {
      calendar = FfvbPage.completeCalendarUrl(url);
    } catch (URISyntaxException failure) {
      throw invalid();
    }
    List<SportingObservation.Pool> pools =
        page.select("table input[name=poule]").stream()
            .map(input -> input.attr("value"))
            .filter(value -> !value.isBlank())
            .distinct()
            .map(
                group ->
                    new SportingObservation.Pool(
                        division, division, group, tour, group, calendar, calendar, group))
            .toList();
    if (pools.isEmpty()) {
      catalog.incomplete("FFVB shared round has no published group references");
    }
    pools.forEach(catalog::add);
  }

  private boolean matchesSeasonAndOrganizer(
      Map<String, String> fields, String season, String organizer) {
    return season.equals(fields.get("saison")) && organizer.equals(fields.get("codent"));
  }

  private boolean excludedOrganizer(String organizer) {
    return organizer != null && EXCLUDED.contains(organizer);
  }

  private boolean sharedRound(Map<String, String> fields) {
    return optional(fields.get("division")) != null && optional(fields.get("tour")) != null;
  }

  /** One navigation target with its published context and visible labels on the same page. */
  public record NavigationLink(
      URI target, String organizerReference, String seasonLabel, List<String> labels) {
    boolean isNavigation() {
      return !target.getPath().endsWith("/" + CALENDAR_SCRIPT);
    }
  }

  /**
   * Resolves published frames, selectors and menus against the document base. Keep the published
   * context for source discovery. Transport rejection of a branch can leave the catalogue
   * incomplete.
   */
  public List<NavigationLink> publishedNavigation(Document page) {
    List<Element> links =
        page.select("frame[src], iframe[src], a[href], select:not([name=saison]) option[value]");
    Map<String, List<String>> labels = new LinkedHashMap<>();
    for (Element link : links) {
      String attribute = "value";
      if (link.hasAttr("src")) {
        attribute = "src";
      } else if (link.hasAttr("href")) {
        attribute = "href";
      }
      // Fragment-only references stay in the document already being read.
      if (link.attr(attribute).stripLeading().startsWith("#")) {
        continue;
      }
      String absoluteUrl = link.absUrl(attribute);
      if (RESULTS_LINK.matcher(absoluteUrl).find()
          && !excludedCompetition(pack(link) + " " + link.text())) {
        labels.computeIfAbsent(absoluteUrl, url -> new ArrayList<>()).add(link.text());
      }
    }
    List<NavigationLink> result = new ArrayList<>();
    for (Map.Entry<String, List<String>> link : labels.entrySet()) {
      try {
        URI target = URI.create(link.getKey());
        if (!FfvbPage.RESULTS_HOST.equalsIgnoreCase(target.getHost())
            || !hasResultsPath(target)
            || RESULT_SUBMISSION_PATH.equals(target.getPath())) {
          continue;
        }
        Map<String, String> context = query(target);
        if (!excludedOrganizer(context.get("codent"))) {
          result.add(
              new NavigationLink(
                  target,
                  optional(context.get("codent")),
                  optional(context.get("saison")),
                  List.copyOf(link.getValue())));
        }
      } catch (IllegalArgumentException | FfvbAcquisitionException failure) {
        // The catalog parser reports invalid calendar links alongside their qualified siblings.
        if (!link.getKey().contains(CALENDAR_SCRIPT)) {
          throw invalid();
        }
      }
    }
    return List.copyOf(result);
  }

  private boolean hasResultsPath(URI target) {
    String path = target.getPath();
    return path != null && path.startsWith("/ffvbapp/resu/");
  }

  /**
   * Retains the native parent menu label rather than inferring a pack from a pool-code prefix.
   *
   * @param link published leaf
   * @return native parent heading, or null when none is published
   */
  private String pack(Element link) {
    if (link.tagName().equals("option")) {
      Element group = link.closest("optgroup");
      if (group != null && !group.attr("label").isBlank()) {
        return group.attr("label");
      }
      Element select = link.closest("select");
      Element heading = select == null ? null : select.previousElementSibling();
      if (heading != null && heading.tagName().equals("span") && !heading.text().isBlank()) {
        return heading.text();
      }
    }
    Element parent = link.parent();
    while (parent != null) {
      Element grandparent = parent.parent();
      if (parent.tagName().equals("ul")
          && grandparent != null
          && grandparent.tagName().equals("li")) {
        Element heading =
            grandparent.children().stream()
                .filter(child -> child.tagName().equals("a"))
                .findFirst()
                .orElse(null);
        if (heading != null && !heading.text().equals("Compétitions")) {
          return heading.text();
        }
      }
      parent = grandparent;
    }
    return null;
  }

  /**
   * Recognizes explicitly excluded competition labels without guessing sporting classification.
   *
   * @param label published context
   * @return whether the native label establishes an unrelated competition
   */
  private boolean excludedCompetition(String label) {
    String normalized = label.toUpperCase(Locale.ROOT);
    return normalized.contains("COUPE")
        || normalized.contains("CDF")
        || normalized.contains("BEACH")
        || normalized.contains("TEST")
        || BEACH_SERIES_TIER.matcher(normalized).find();
  }

  /**
   * Reads native URL fields, refusing contradictory duplicates.
   *
   * @param uri published URI
   * @return exact query values
   */
  private Map<String, String> query(URI uri) {
    return ProviderQuery.fields(uri, this::invalid);
  }

  /**
   * Preserves absent optional native context.
   *
   * @param value native field
   * @return null only for unpublished context
   */
  private String optional(String value) {
    return value == null || value.isBlank() ? null : value;
  }

  /**
   * Builds a fixed structural diagnostic without source payloads.
   *
   * @return a fixed safe structural diagnostic with no provider payload
   */
  private FfvbAcquisitionException invalid() {
    return new FfvbAcquisitionException("Unqualified FFVB discovery context");
  }
}
