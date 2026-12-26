package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.SportingObservation.Pool;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jspecify.annotations.Nullable;

/** Native FFVB navigation and pool identities for one organizer and sporting year. */
@Accessors(fluent = true)
final class FfvbCatalog {
  private static final String RESULTS = "/ffvbapp/resu/";
  private static final Set<String> ACTIONS =
      Set.of(RESULTS + "saisie_resu.php", FfvbPage.EXPORT, FfvbPage.SCORESHEET);
  private static final Set<String> EXCLUDED =
      Set.of("LIGU", "LIGY", "LIMART", "LIMY", "LIRE", "AALNV");
  private static final Pattern OUT_OF_SCOPE =
      Pattern.compile(
          "COUPE|CDF|BEACH|TEST|\\bS2\\s*-\\s*(?:250|500|750|1000)\\b", Pattern.CASE_INSENSITIVE);

  record Link(URI url, String label, String organizer, String season) {}

  private record Key(String competition, String tour, String pool) {}

  private final Map<Key, Pool> pools = new LinkedHashMap<>();
  private final Set<Key> conflicts = new HashSet<>();
  private final Map<URI, String> sharedPacks = new HashMap<>();
  private final Map<URI, Pool> alternatives = new HashMap<>();
  private final Map<URI, FfvbComparison> comparisons = new HashMap<>();

  @Getter(AccessLevel.PACKAGE)
  private String organizer;

  @Getter(AccessLevel.PACKAGE)
  private String season;

  @Getter(AccessLevel.PACKAGE)
  private boolean menuFound;

  @Getter(AccessLevel.PACKAGE)
  private boolean pageComplete;

  FfvbCatalog(String organizer, String season) {
    this.organizer = organizer;
    this.season = season;
  }

  List<Pool> pools() {
    return List.copyOf(pools.values());
  }

  Map<URI, URI> sharedPages() {
    Map<URI, URI> pages = new HashMap<>();
    comparisons.forEach((individual, comparison) -> pages.put(individual, comparison.shared()));
    return pages;
  }

  FfvbComparison comparison(URI individual) {
    return comparisons.get(individual);
  }

  /** Refuse contradictions on both sides of a redirect, before interpreting any child. */
  void check(URI url) {
    if (!official(url)) {
      throw invalid();
    }
    Map<String, String> fields = FfvbPage.fields(url);
    check(value(fields.get("codent")), value(fields.get("saison")));
  }

  private void check(@Nullable String code, @Nullable String year) {
    if ((code != null && (EXCLUDED.contains(code) || organizer != null && !organizer.equals(code)))
        || (year != null && season != null && !season.equals(year))
        || organizer != null && EXCLUDED.contains(organizer)) {
      throw invalid();
    }
    if (organizer == null) {
      organizer = code;
    }
    if (season == null) {
      season = year;
    }
  }

  /** Follow only published navigation. Calendar links need the owning menu and pack. */
  List<Link> navigation(Document page) {
    pageComplete = true;
    Map<URI, String> links = new LinkedHashMap<>();
    for (Element link :
        page.select("frame[src], iframe[src], a[href], select:not([name=saison]) option[value]")) {
      String attribute = link.hasAttr("src") ? "src" : link.hasAttr("href") ? "href" : "value";
      String raw = link.attr(attribute).strip();
      if (raw.isEmpty() || raw.startsWith("#") || excluded(link)) {
        continue;
      }
      String absolute = link.absUrl(attribute);
      try {
        URI url = URI.create(absolute);
        if (!official(url) || FfvbPage.CALENDAR.equals(url.getRawPath())) {
          continue;
        }
        String code = FfvbPage.fields(url).get("codent");
        if (code == null || !EXCLUDED.contains(code)) {
          links.merge(url, link.text(), (first, next) -> first.equals(next) ? first : "");
        }
      } catch (IllegalArgumentException | FfvbAcquisitionException failure) {
        if (absolute.contains(RESULTS)) {
          pageComplete = false;
        }
      }
    }
    return links.entrySet().stream()
        .map(entry -> new Link(entry.getKey(), entry.getValue(), organizer, season))
        .toList();
  }

  private static boolean official(URI url) {
    if (!FfvbPage.hasOfficialResultsOrigin(url)) {
      return false;
    }
    String path = url.normalize().getRawPath();
    return path.startsWith(RESULTS)
        && (path.endsWith("/")
            || path.endsWith(".htm")
            || path.endsWith(".html")
            || path.endsWith(".php"))
        && !ACTIONS.contains(path);
  }

  /** A bound walk follows only shared calendars, never every individual competition. */
  List<Link> readMenu(Document page) {
    pageComplete = true;
    URI location = URI.create(page.location());
    if (FfvbPage.CALENDAR.equals(location.getRawPath())) {
      throw invalid();
    }
    String selectedOrganizer = selected(page, "codent");
    String selectedSeason = selected(page, "saison");
    check(selectedOrganizer, selectedSeason);
    Element menu = page.selectFirst("#menu");
    List<Element> links =
        menu == null
            ? page.select("select:has(option[value*=vbspo_calendrier.php]) option[value]")
            : menu.select(
                "li:has(> a:matchesOwn(^Compétitions$)) li:not(:has(ul)) > a, a[href*=vbspo_calendrier.php]");
    if (menu == null ? links.isEmpty() : !menu.text().contains("Compétitions")) {
      List<Link> navigation = navigation(page);
      if (navigation.isEmpty()) {
        throw invalid();
      }
      return navigation;
    }
    boolean publishedSeason = selectedSeason != null;
    boolean publishedOrganizer =
        selectedOrganizer != null || value(FfvbPage.fields(location).get("codent")) != null;
    boolean inferSeason = season == null;
    boolean inferOrganizer = organizer == null;
    boolean ambiguous = false;
    List<Link> shared = new ArrayList<>();
    for (Element link : links) {
      String attribute = menu == null ? "value" : "href";
      String raw = link.attr(attribute).strip();
      if (excluded(link) || raw.startsWith("#")) {
        continue;
      }
      if (raw.isEmpty()) {
        if (menu != null && !link.text().isBlank()) {
          pageComplete = false;
        }
        continue;
      }
      try {
        URI address = URI.create(link.absUrl(attribute));
        if (ACTIONS.contains(address.getRawPath())) {
          continue;
        }
        URI complete = FfvbPage.complete(address);
        Map<String, String> fields = FfvbPage.calendarFields(complete);
        String code = fields.get("codent");
        String year = fields.get("saison");
        if (EXCLUDED.contains(code)) {
          continue;
        }
        boolean wrongOrganizer = organizer != null && !organizer.equals(code);
        boolean wrongSeason = season != null && !season.equals(year);
        if (wrongOrganizer || wrongSeason) {
          // A current menu without an explicit selection cannot choose between sporting years.
          ambiguous |= inferOrganizer && wrongOrganizer || inferSeason && wrongSeason;
          pageComplete = false;
          continue;
        }
        String pool = value(fields.get("poule"));
        String tour = value(fields.get("tour"));
        String pack = pack(link);
        if (pool == null) {
          // A repeated URL is read only once, so check every published heading here.
          String heading = Objects.requireNonNullElse(pack, "");
          String previous = sharedPacks.putIfAbsent(complete, heading);
          if (previous != null && !previous.equals(heading)) {
            throw invalid();
          }
          shared.add(
              new Link(
                  complete, Objects.requireNonNullElse(pack, fields.get("division")), code, year));
        } else {
          if (pack == null || link.text().isBlank()) {
            throw invalid();
          }
          String competition = Objects.requireNonNullElse(value(fields.get("coddiv")), pack);
          add(
              new Pool(
                  pack,
                  competition,
                  pool,
                  tour,
                  tour == null ? null : pool,
                  complete,
                  complete,
                  link.text()));
        }
        organizer = code;
        season = year;
        publishedSeason = true;
        publishedOrganizer = true;
      } catch (IllegalArgumentException | FfvbAcquisitionException failure) {
        pageComplete = false;
      }
    }
    if (ambiguous || !publishedSeason || !publishedOrganizer) {
      throw invalid();
    }
    menuFound = true;
    return shared;
  }

  void readShared(Link link, FfvbCalendar calendar) {
    URI url = link.url();
    pageComplete = true;
    Map<String, String> fields = FfvbPage.fields(url);
    String division = value(fields.get("division"));
    String tour = value(fields.get("tour"));
    for (String group : calendar.groups()) {
      Pool pool =
          new Pool(
              link.label(), division, group, tour, tour == null ? null : group, url, url, group);
      add(pool);
      Pool retained = pools.get(new Key(division, tour, group));
      if (retained != null && pool.equals(alternatives.get(retained.calendarUrl()))) {
        URI individual = retained.calendarUrl();
        FfvbComparison comparison = calendar.comparison(individual, group);
        if (comparison.fixtures() != null || comparison.table() != null) {
          comparisons.put(individual, comparison);
        }
      }
    }
  }

  private void add(Pool pool) {
    Key key = new Key(pool.competitionReference(), pool.tourReference(), pool.poolReference());
    if (!conflicts.contains(key)) {
      Pool previous = pools.putIfAbsent(key, pool);
      if (previous == null || previous.equals(pool)) {
        return;
      }
      // The exact individual selection remains the consultation link for this same native group.
      boolean individual = isIndividual(pool);
      if (individual != isIndividual(previous)
          && pool.packReference().equals(previous.packReference())) {
        retainSharedPage(individual ? pool : previous, individual ? previous : pool);
        if (individual) {
          pools.put(key, pool);
        }
        return;
      }
      pools.remove(key);
      conflicts.add(key);
    }
    pageComplete = false;
  }

  /** A fallback heading can identify a pool, but cannot prove a second acquisition route. */
  private void retainSharedPage(Pool individual, Pool shared) {
    URI page = shared.calendarUrl();
    String division = shared.competitionReference();
    if (!individual.packReference().equals(sharedPacks.get(page))
        || !division.equals(FfvbPage.fields(individual.calendarUrl()).get("coddiv"))
        || !division.equals(FfvbPage.fields(page).getOrDefault("coddiv", division))) {
      return;
    }
    Pool previous = alternatives.putIfAbsent(individual.calendarUrl(), shared);
    if (previous != null && !previous.calendarUrl().equals(page)) {
      pageComplete = false;
    }
  }

  private static boolean isIndividual(Pool pool) {
    return pool.poolReference().equals(FfvbPage.fields(pool.calendarUrl()).get("poule"));
  }

  private static boolean excluded(Element link) {
    return OUT_OF_SCOPE.matcher(link.text() + " " + pack(link)).find();
  }

  /** Use the immediate published heading. Neither the matchday nor a code prefix names a pack. */
  private static String pack(Element link) {
    if (link.is("option")) {
      Element group = link.closest("optgroup");
      if (group != null) {
        return value(group.attr("label"));
      }
      Element select = link.closest("select");
      Element heading = select == null ? null : select.previousElementSibling();
      return heading != null && heading.is("span") ? value(heading.text()) : null;
    }
    Element list = link.closest("li > ul");
    Element heading = list == null ? null : list.parent().selectFirst("> a");
    return heading == null || heading.text().equals("Compétitions") ? null : value(heading.text());
  }

  private static @Nullable String selected(Document page, String name) {
    String selector =
        "select[name=%1$s] option[selected], input[name=%1$s]:not([disabled])".formatted(name);
    List<String> values =
        page.select(selector).stream()
            .map(Element::val)
            .filter(text -> !text.isBlank())
            .distinct()
            .limit(2)
            .toList();
    if (values.size() > 1) {
      throw invalid();
    }
    return values.isEmpty() ? null : values.getFirst();
  }

  private static @Nullable String value(@Nullable String text) {
    return text == null || text.isBlank() ? null : text;
  }

  static FfvbAcquisitionException invalid() {
    return new FfvbAcquisitionException("Unqualified FFVB catalogue context");
  }
}
