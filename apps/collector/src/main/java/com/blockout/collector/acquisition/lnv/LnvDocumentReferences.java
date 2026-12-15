package com.blockout.collector.acquisition.lnv;

import com.blockout.collector.acquisition.application.LnvAcquisition.DocumentTab;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.config.AcquisitionProperties.DocumentTeamAssociation;
import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.hc.core5.http.NameValuePair;
import org.apache.hc.core5.http.message.BasicNameValuePair;
import org.jsoup.Connection;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.FormElement;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Narrow auxiliary document interpretation; XML never supplies sporting identity or facts. */
@Component
public class LnvDocumentReferences {
  /**
   * Selects only the three approved auxiliary indexes from the actual championship heading.
   *
   * @param title published native championship heading
   * @return documented XML competition code, or null without qualified scope
   */
  public String competitionCode(String title) {
    String text = title.toLowerCase(Locale.ROOT);
    if (text.contains("alterna volstar") || text.contains("ligue a masculine")) {
      return "LAM";
    }
    if (text.contains("saforelle volstar") || text.contains("ligue a féminine")) {
      return "LAF";
    }
    if (text.contains("volstar masculine 2") || text.contains("ligue b masculine")) {
      return "LBM";
    }
    return null;
  }

  private static final Pattern TAB =
      Pattern.compile(
          "\\$create\\(Telerik\\.Web\\.UI\\.RadTabStrip,\\s*(\\{.*?\\}),\\s*null,\\s*null,\\s*\\$get\\(\"([^\"]+)\"\\)\\)");
  private static final Pattern EVENT =
      Pattern.compile("__doPostBack\\('([^']+)'\\s*,\\s*'arguments'\\)");
  private static final JsonMapper JSON = JsonMapper.builder().build();

  /** Exact ordinary form request; submitted state stays ephemeral and never reaches diagnostics. */
  public record Form(URI action, List<NameValuePair> fields) {
    /**
     * Detaches the source's submitted fields for one request.
     *
     * @param action qualified source form action
     * @param fields native submitted controls with the selected postback state
     */
    public Form {
      fields = List.copyOf(fields);
    }
  }

  /**
   * Resolves the published document tab and postback state, preserving jsoup's submitted form
   * controls and HTML action resolution without executing scripts. An ordinary tab postback has no
   * clicked submit button; unrelated image-navigation buttons must not override its event.
   *
   * @param document decoded match page
   * @param page qualified response URL independently of the HTML base
   * @param tab document to identify by its exact native label
   * @return source form, or null when that document tab is not published
   */
  public Form form(Document document, URI page, DocumentTab tab) {
    String label =
        switch (tab) {
          case SCORESHEET -> "Scoresheet";
          case DATA_VOLLEY -> "DataVolley";
        };
    for (Element script : document.select("script")) {
      Matcher controls = TAB.matcher(script.data());
      while (controls.find()) {
        Element strip = document.getElementById(controls.group(2));
        if (strip == null) {
          continue;
        }
        List<Element> tabs = strip.select("li.rtsLI");
        int selected = -1;
        for (int index = 0; index < tabs.size(); index++) {
          if (label.equals(tabs.get(index).text())) {
            selected = index;
          }
        }
        if (selected < 0) {
          continue;
        }
        JsonNode configuration = JSON.readTree(controls.group(1));
        JsonNode data = configuration.path("tabData");
        if (!data.isArray() || data.size() != tabs.size()) {
          throw LnvPage.invalid();
        }
        String index =
            data.get(selected).has("index")
                ? data.get(selected).get("index").asText()
                : Integer.toString(selected);
        Matcher event = EVENT.matcher(configuration.path("_postBackReference").asText());
        if (!index.matches("[0-9]+") || !event.matches()) {
          throw LnvPage.invalid();
        }
        if (!(strip.closest("form") instanceof FormElement form)
            || !form.attr("method").equalsIgnoreCase("post")) {
          throw LnvPage.invalid();
        }
        // Exclude unused buttons with their descendants without changing the shared page.
        FormElement postback = new FormElement(form.tag(), form.baseUri(), null);
        for (Element element : form.elements()) {
          if (element.closest("input[type=submit], input[type=image], input[type=reset], button")
              == null) {
            postback.addElement(element);
          }
        }
        List<NameValuePair> fields = new ArrayList<>();
        String state = configuration.path("clientStateFieldID").asText();
        Element previous = document.getElementById(state);
        String stateName = previous == null ? state : previous.attr("name");
        if (stateName.isBlank()) {
          throw LnvPage.invalid();
        }
        for (Connection.KeyVal field : postback.formData()) {
          String name = field.key();
          if (name.equals("__EVENTTARGET")
              || name.equals("__EVENTARGUMENT")
              || name.equals(stateName)) {
            continue;
          }
          fields.add(new BasicNameValuePair(name, field.value()));
        }
        fields.add(new BasicNameValuePair("__EVENTTARGET", event.group(1)));
        fields.add(
            new BasicNameValuePair(
                "__EVENTARGUMENT", JSON.writeValueAsString(Map.of("type", 0, "index", index))));
        JsonNode retainedState =
            previous != null && !previous.attr("value").isBlank()
                ? JSON.readTree(previous.attr("value"))
                : JSON.createObjectNode();
        if (!(retainedState instanceof ObjectNode clientState)) {
          throw LnvPage.invalid();
        }
        clientState.putArray("selectedIndexes").add(index);
        fields.add(new BasicNameValuePair(stateName, JSON.writeValueAsString(clientState)));
        URI action = form.attr("action").isBlank() ? page : URI.create(form.absUrl("action"));
        if (!page.getHost().equalsIgnoreCase(action.getHost())
            || !LnvPage.query(page).get("mID").equals(LnvPage.query(action).get("mID"))) {
          throw LnvPage.invalid();
        }
        return new Form(action, fields);
      }
    }
    return null;
  }

  /**
   * Associates a document code only through verified scoped identities and unique exact evidence.
   *
   * @param index native XML DOM parsed once from the complete bounded passage read, never mutated
   * @param year qualified sporting start year
   * @param championship native LNV championship
   * @param code designated XML championship label
   * @param home native home TeamID
   * @param away native away TeamID
   * @param date independently observed sporting date
   * @param associations explicitly verified configuration
   * @return qualified information sheet, or null without a safe association
   * @throws LnvAcquisitionException when an associable match has no matching XML championship
   */
  SportingObservation.InformationSheet informationSheet(
      Document index,
      long year,
      String championship,
      String code,
      String home,
      String away,
      LocalDate date,
      List<DocumentTeamAssociation> associations) {
    String homeLabel = label(year, championship, home, associations);
    String awayLabel = label(year, championship, away, associations);
    if (date == null || homeLabel == null || awayLabel == null) {
      return null;
    }
    Element competition = index.selectFirst("Competition[CodeCompetition=" + code + "]");
    if (competition == null) {
      throw LnvPage.invalid();
    }
    List<Element> matches =
        competition.select("Match").stream()
            .filter(
                match ->
                    homeLabel.equals(match.select("EquipeDomicile").text())
                        && awayLabel.equals(match.select("EquipeExterieur").text())
                        && date.format(DateTimeFormatter.ofPattern("dd-MM-uuuu"))
                            .equals(match.select("Date").text()))
            .toList();
    if (matches.size() != 1) {
      return null;
    }
    String reference = matches.getFirst().select("CodeMatch").text();
    if (reference.isBlank()) {
      return null;
    }
    return new SportingObservation.InformationSheet(year + "/" + (year + 1), "AALNV", reference);
  }

  /**
   * Reads a published PDF link from an ordinary form response without fetching the PDF body.
   *
   * @param page decoded response to the source's published document form request
   * @return one unambiguous PDF reference, otherwise unavailable
   */
  public URI publishedPdf(Document page) {
    List<URI> links =
        page.select("iframe[src], embed[src], object[data], a[href]").stream()
            .map(
                element -> {
                  String attribute = "href";
                  if (element.hasAttr("src")) {
                    attribute = "src";
                  } else if (element.hasAttr("data")) {
                    attribute = "data";
                  }
                  return element.absUrl(attribute);
                })
            .filter(value -> value.toLowerCase(Locale.ROOT).contains(".pdf"))
            .map(URI::create)
            .distinct()
            .toList();
    return links.size() == 1 ? links.getFirst() : null;
  }

  /**
   * Recognizes the provider's explicit missing-file notice after a qualified document postback. It
   * supplies no withdrawal or replacement for a previously accepted reference.
   *
   * @param page decoded document-tab response
   * @return true only for the native container and its explicit unavailable-file label
   */
  public boolean unavailableFile(Document page) {
    Element notice =
        page.selectFirst(
            "[id$=_DIVNoDataAvailableScoresheet] [id$=_LBL_DataNotAvailableScoresheet]");
    return notice != null && notice.text().equals("Fichier non disponible");
  }

  /**
   * Requires one exact association; conflicting configuration remains unavailable.
   *
   * @param year sporting year
   * @param championship native championship
   * @param team native TeamID
   * @param associations verified configuration
   * @return unique XML label or absence
   */
  private String label(
      long year, String championship, String team, List<DocumentTeamAssociation> associations) {
    List<String> labels =
        associations.stream()
            .filter(
                item ->
                    item.seasonStartYear() == year
                        && item.championshipReference().equals(championship)
                        && item.nativeTeamReference().equals(team))
            .map(DocumentTeamAssociation::xmlTeamLabel)
            .distinct()
            .toList();
    return labels.size() == 1 ? labels.getFirst() : null;
  }
}
