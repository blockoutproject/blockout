package com.blockout.collector.acquisition.lnv;

import com.blockout.collector.acquisition.application.ProviderReadAttempt;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.acquisition.lnv.LnvPage.SeasonDates;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.openapitools.jackson.nullable.JsonNullable;

/** Shares a decoded phase's roster and season evidence across its admitted calendar groups. */
final class LnvCalendarParser {
  private static final Pattern MATCH = Pattern.compile("MatchStatistics\\.aspx\\?[^'\";\\s]+");
  private static final Pattern IMAGE = Pattern.compile("url\\([\"']?([^\"')]+)");
  private final Document page;
  private final URI url;
  private final Elements seasonGroups;
  private final ProviderReadAttempt<String> headingSeason;
  private final SeasonDates seasonDates;
  private final Map<String, RosterTeam> roster;

  LnvCalendarParser(Document page, URI url, ProviderReadAttempt<String> headingSeason) {
    this.page = page;
    this.url = url;
    this.headingSeason = headingSeason;
    seasonGroups =
        new Elements(
            LnvPage.phaseGroups(page).stream()
                .filter(group -> LnvPage.phaseGroupTitle(group) != null)
                .toList());
    seasonDates = LnvPage.seasonDates(seasonGroups);
    roster = readRoster(page);
  }

  /** Interpreted calendar and published group title for document qualification. */
  record Read(SportingObservation.Calendar calendar, String groupTitle) {}

  /** Native roster identity and its published image reference. */
  private record RosterTeam(String id, URI logo) {}

  /**
   * Interprets only an admitted group; malformed local rows never become absence evidence.
   *
   * @param competition expected native championship
   * @param phase expected published phase
   * @param group expected native group container
   * @param expectedSeason admitted season to check against the native phase publication
   * @return usable matches, local failures and the admitted group title
   * @throws LnvAcquisitionException when the response conflicts with the admitted season or group
   */
  Read parse(String competition, String phase, String group, String expectedSeason) {
    Map<String, String> query = LnvPage.query(url);
    if (!competition.equals(query.get("ID")) || !phase.equals(query.get("PID"))) {
      throw LnvPage.invalid();
    }
    Element container = LnvPage.group(page, group);
    if (container == null) {
      throw LnvPage.invalid();
    }
    Elements titles = container.select("[id$=lbl_title]");
    if (titles.isEmpty()) {
      throw LnvPage.invalid();
    }
    Elements rows = container.select("[id$=_MatchRow]");
    if (rows.isEmpty() && !container.text().toLowerCase(Locale.FRENCH).contains("aucun match")) {
      throw LnvPage.invalid();
    }
    String requiredSeason = LnvPage.requireHeadingSeason(headingSeason.value(), expectedSeason);
    seasonDates.requireSeason(requiredSeason);
    // An admitted group can lack the view class. Its dates still count for that group alone.
    if (!seasonGroups.contains(container)) {
      LnvPage.seasonDates(new Elements(container))
          .requireSeason(requiredSeason == null ? seasonDates.season() : requiredSeason);
    }

    Map<String, SportingObservation.Match> matches = new LinkedHashMap<>();
    List<SportingObservation.Failure> failures = new ArrayList<>();
    Set<String> contradictory = new LinkedHashSet<>();
    for (int index = 0; index < rows.size(); index++) {
      Element row = rows.get(index);
      String reference = null;
      try {
        URI detail = detail(row, url);
        Map<String, String> context = LnvPage.query(detail);
        String matchId = context.get("mID");
        if (matchId == null || matchId.isBlank()) {
          throw LnvPage.invalid();
        }
        reference = matchId;
        if (!competition.equals(context.get("ID"))
            || !phase.equals(context.get("PID"))
            || !group.equals(context.get("CID"))) {
          throw LnvPage.invalid();
        }
        SportingObservation.Team home = team(row, "Home");
        SportingObservation.Team away = team(row, "Guest");
        String rendered = text(row, "_LB_DataOra");
        Element flag = row.parent().selectFirst("[id$=_HF_LocalMatchTimeVisible]");
        boolean qualifiedClock = flag != null && flag.attr("value").equalsIgnoreCase("true");
        // The native false flag can render a local clock even with offset zero. Preserve its date,
        // omit the unqualified clock, and let an independently qualified detail read supply
        // it.
        String schedule = qualifiedClock ? rendered : LnvPage.renderedDate(rendered);
        SportingObservation.Facts time = SportingObservation.Facts.builder().build();
        try {
          time = LnvPage.time(schedule, LnvPage.CALENDAR_DATE_FORMAT);
        } catch (LnvAcquisitionException invalidTime) {
          failures.add(
              new SportingObservation.Failure(
                  reference, URI.create("urn:blockout:acquisition:invalid-schedule")));
        }
        JsonNullable<SportingObservation.Result> result = null;
        try {
          result =
              LnvPage.result(
                  text(row, "_LB_SetCasa"),
                  text(row, "_LB_SetOspiti"),
                  row.text().toLowerCase(Locale.FRENCH).contains("en cours"));
        } catch (LnvAcquisitionException invalidResult) {
          failures.add(
              new SportingObservation.Failure(
                  reference, URI.create("urn:blockout:acquisition:invalid-result")));
        }
        SportingObservation.Facts facts =
            SportingObservation.Facts.builder()
                .localDate(time.localDate())
                .localTime(rendered.equals(schedule) ? time.localTime() : null)
                .timeZone(time.timeZone())
                .result(result)
                .referees(referees(row))
                .venueName(
                    text(row, "_LB_Palasport").isBlank()
                        ? null
                        : JsonNullable.of(text(row, "_LB_Palasport")))
                .build();
        SportingObservation.Match match =
            new SportingObservation.Match(reference, home, away, facts, detail);
        SportingObservation.Match previous = matches.putIfAbsent(reference, match);
        if (previous != null && !previous.equals(match)) {
          contradictory.add(reference);
          failures.add(
              new SportingObservation.Failure(
                  reference, URI.create("urn:blockout:acquisition:contradictory-match")));
        }
      } catch (RuntimeException invalid) {
        if (reference != null) {
          contradictory.add(reference);
        }
        failures.add(
            new SportingObservation.Failure(
                reference == null ? "row-" + (index + 1) : reference,
                URI.create("urn:blockout:acquisition:invalid-match")));
      }
    }
    contradictory.forEach(matches::remove);
    return new Read(
        new SportingObservation.Calendar(
            failures.isEmpty(), List.copyOf(matches.values()), List.of(), failures),
        titles.text());
  }

  /**
   * Establishes identity from explicit TeamID fields, corroborated by their published logo name.
   *
   * @param page official championship roster
   * @return unambiguous native roster associations
   */
  private Map<String, RosterTeam> readRoster(Document page) {
    Map<String, RosterTeam> result = new LinkedHashMap<>();
    Set<String> ambiguous = new LinkedHashSet<>();
    for (Element team : page.select("[id$=_DIV_Team]")) {
      Element id = team.selectFirst("[id$=_HF_TeamID]");
      Element image = team.selectFirst("img[src]");
      if (id == null || id.attr("value").isBlank() || image == null) {
        continue;
      }
      try {
        URI logo = URI.create(image.absUrl("src"));
        String path = logo.getPath();
        if (path == null) {
          continue;
        }
        // A foreign logo with the same filename still makes the roster identity ambiguous.
        String file = logoFile(path);
        RosterTeam item = new RosterTeam(id.attr("value"), logo);
        RosterTeam previous = result.putIfAbsent(file, item);
        if (previous != null && !previous.equals(item)) {
          ambiguous.add(file);
        }
      } catch (IllegalArgumentException invalidImage) {
        // This roster entry cannot identify a participant; unrelated matches remain usable.
      }
    }
    ambiguous.forEach(result::remove);
    return result;
  }

  private static String logoFile(String path) {
    return path.substring(path.lastIndexOf('/') + 1);
  }

  private static boolean isTeamLogo(URI logo) {
    return "images.dataproject.com".equalsIgnoreCase(logo.getHost())
        && logo.getPath().startsWith("/lnv/TeamLogo/");
  }

  /**
   * Keeps only explicitly printed referees; absent fields are not a withdrawal.
   *
   * @param row native match row
   * @return published names or an omitted proposal
   */
  private JsonNullable<List<String>> referees(Element row) {
    List<String> names =
        List.of(text(row, "_LB_Arbitro1"), text(row, "_LB_Arbitro2")).stream()
            .filter(name -> !name.isBlank())
            .distinct()
            .toList();
    return names.isEmpty() ? null : JsonNullable.of(names);
  }

  /**
   * Resolves a participant through its published logo and explicit roster TeamID, never its label.
   *
   * @param row one native match
   * @param side Home or Guest native field suffix
   * @return clubless professional participant
   */
  private SportingObservation.Team team(Element row, String side) {
    Element logo = row.selectFirst("[id$=_Logo_" + side + "]");
    if (logo == null) {
      throw LnvPage.invalid();
    }
    Matcher matcher = IMAGE.matcher(logo.attr("style"));
    if (!matcher.find()) {
      throw LnvPage.invalid();
    }
    URI uri = URI.create(matcher.group(1));
    if (!isTeamLogo(uri)) {
      throw LnvPage.invalid();
    }
    RosterTeam identity = roster.get(logoFile(uri.getPath()));
    if (identity == null || !isTeamLogo(identity.logo())) {
      throw LnvPage.invalid();
    }
    String label = text(row, side.equals("Home") ? "_Label2" : "_Label4");
    if (label.isBlank()) {
      label = text(row, "_LBL_" + side + "TeamName");
    }
    if (label.isBlank()) {
      throw LnvPage.invalid();
    }
    return new SportingObservation.Team(label, identity.id(), null, null);
  }

  /**
   * Resolves HTML anchors through jsoup and extracts the provider's literal onclick URL without
   * executing JavaScript. Foreign anchors cannot be rewritten into local match references.
   *
   * @param row native match row
   * @param base current calendar URL
   * @return uniquely published detail context
   */
  private URI detail(Element row, URI base) {
    Set<URI> references = new LinkedHashSet<>();
    for (Element element : row.select("[onclick], a[href]")) {
      if (element.hasAttr("href")) {
        URI target = URI.create(element.absUrl("href"));
        if (target.getPath() != null && target.getPath().endsWith("/MatchStatistics.aspx")) {
          references.add(target);
        }
      } else {
        Matcher match = MATCH.matcher(element.attr("onclick"));
        if (match.find()) {
          references.add(base.resolve(match.group()));
        }
      }
    }
    if (references.size() != 1) {
      throw LnvPage.invalid();
    }
    URI detail = references.iterator().next();
    if (!base.getHost().equalsIgnoreCase(detail.getHost())) {
      throw LnvPage.invalid();
    }
    return detail;
  }

  /**
   * Reads one optional native text field without substituting another representation.
   *
   * @param row native context
   * @param suffix exact field suffix
   * @return visible text or absence
   */
  private String text(Element row, String suffix) {
    Element value = row.selectFirst("[id$=" + suffix + "]");
    return value == null ? "" : value.text().strip();
  }
}
