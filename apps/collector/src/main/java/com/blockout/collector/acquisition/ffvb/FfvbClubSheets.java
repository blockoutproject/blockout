package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.ClubSheets;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation.Club;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.hc.core5.http.NameValuePair;
import org.apache.hc.core5.http.message.BasicNameValuePair;
import org.jsoup.Connection;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.FormElement;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnBooleanProperty("blockout.acquisition.ffvb-enabled")
public final class FfvbClubSheets implements ClubSheets {
  private static final String DIRECTORY = "/ffvbapp/adressier/";
  private static final URI LOOKUP =
      URI.create("https://www.ffvbbeach.org" + DIRECTORY + "recherche.php");
  private static final Pattern LOCALITY = Pattern.compile("([0-9]{5}|) (.*)", Pattern.DOTALL);
  private static final Set<String> LABELS =
      Set.of(
          "code club",
          "nom du club",
          "adresse",
          "ville",
          "code postal",
          "email",
          "téléphone",
          "site web");
  private final ProviderHttpClient http;

  public FfvbClubSheets(@Qualifier("ffvbProviderClient") ProviderHttpClient http) {
    this.http = http;
  }

  @Override
  public Club read(String reference) {
    return lookup(reference).get();
  }

  /** Return only the qualified form fields. The selector grants its POST on a separate turn. */
  Supplier<Club> lookup(String reference) {
    if (reference == null || reference.isBlank()) {
      throw invalid();
    }
    Document lookup = document(http.page(LOOKUP));
    List<Element> forms = lookup.select("form:has([name=id_club])");
    if (forms.size() != 1
        || !(forms.getFirst() instanceof FormElement form)
        || !"post".equalsIgnoreCase(form.attr("method"))
        || form.attr("action").isBlank()) {
      throw invalid();
    }
    URI action = FfvbPage.action(form);
    if (action == null
        || !action.normalize().getRawPath().startsWith(DIRECTORY)
        || FfvbPage.fields(action).containsKey("id_club")) {
      throw invalid();
    }
    List<NameValuePair> fields = new ArrayList<>();
    int identities = 0;
    for (Connection.KeyVal field : form.formData()) {
      boolean identity = field.key().equals("id_club");
      if (identity) {
        identities++;
      }
      fields.add(new BasicNameValuePair(field.key(), identity ? reference : field.value()));
    }
    if (identities != 1) {
      throw invalid();
    }
    return () -> sheet(reference, action, fields);
  }

  private Club sheet(String reference, URI action, List<NameValuePair> fields) {
    Document sheet = document(http.postPage(action, fields, StandardCharsets.UTF_8));
    Map<String, String> values = new HashMap<>();
    if (sheet.selectFirst("img[src$=clubs_pt.png]") != null) {
      readCards(sheet, reference, values);
    } else {
      readLabels(sheet, reference, values);
    }
    return new Club(
        values.get("nom du club"),
        proposal(values, "adresse"),
        proposal(values, "ville"),
        proposal(values, "code postal"),
        proposal(values, "email"),
        proposal(values, "téléphone"),
        proposal(values, "site web"));
  }

  private static Document document(ProviderResponse response) {
    URI url = response.url();
    if (!FfvbPage.hasOfficialResultsOrigin(url)
        || !url.normalize().getRawPath().startsWith(DIRECTORY)) {
      throw invalid();
    }
    return FfvbPage.parse(response.body(), url);
  }

  private static void readLabels(Document sheet, String reference, Map<String, String> values) {
    List<Element> tables =
        sheet.select(
            "table:not(:has(table)):has(tr > :first-child:matchesOwn((?i)^code club\\s*:?$))");
    if (tables.size() != 1) {
      throw invalid();
    }
    for (Element row : tables.getFirst().select("tr")) {
      if (row.childrenSize() != 2) {
        continue;
      }
      String key = row.child(0).text().replaceFirst("\\s*:$", "").toLowerCase(Locale.FRENCH);
      if (LABELS.contains(key)) {
        put(values, key, row.child(1).text());
      }
    }
    if (!reference.equals(values.get("code club"))
        || values.getOrDefault("nom du club", "").isBlank()) {
      throw invalid();
    }
  }

  /** Only the club's own cards supply details. Ignore league and personal sections. */
  private static void readCards(Document sheet, String reference, Map<String, String> values) {
    List<Element> headers = sheet.select("td[colspan=2]:has(img[src$=clubs_pt.png])");
    if (headers.size() != 1 || !headers.getFirst().text().startsWith(reference + " ")) {
      throw invalid();
    }
    values.put("nom du club", headers.getFirst().text().substring(reference.length()).strip());
    for (Element row : card(sheet, "Coordonnées")) {
      Element label = row.child(0);
      if (label.selectFirst("img[src$=ico_mail_rg.png]") != null) {
        put(values, "email", row.child(1).text());
      } else if (label.selectFirst("img[src$=ico_spo_www_rg.png]") != null) {
        put(values, "site web", row.child(1).text());
      } else if (label.text().equalsIgnoreCase("Portable")) {
        put(values, "téléphone", row.child(1).text());
      }
    }
    address(card(sheet, "Siège social"), values);
  }

  private static List<Element> card(Document page, String title) {
    List<Element> result = null;
    for (Element table : page.select("table")) {
      List<Element> rows =
          table.select("tr").stream().filter(row -> row.closest("table") == table).toList();
      if (rows.isEmpty() || !rows.getFirst().text().equalsIgnoreCase(title)) {
        continue;
      }
      if (result != null) {
        throw invalid();
      }
      result = rows.subList(1, rows.size());
      if (result.stream().anyMatch(row -> row.childrenSize() != 2)) {
        throw invalid();
      }
    }
    return result == null ? List.of() : result;
  }

  /** The native separator distinguishes a missing postcode from an omitted locality. */
  private static void address(List<Element> rows, Map<String, String> values) {
    boolean street = false;
    int end = rows.size();
    for (int i = 0; i < rows.size(); i++) {
      Element row = rows.get(i);
      if (row.selectFirst("img[src$=ico_dossier_rg.png]") != null) {
        if (i != 0) {
          return;
        }
        street = true;
        continue;
      }
      Matcher locality = LOCALITY.matcher(row.child(1).wholeText().replace('\u00a0', ' '));
      if (locality.matches()) {
        if (i != rows.size() - 1) {
          return;
        }
        values.put("code postal", locality.group(1));
        values.put("ville", locality.group(2).strip());
        end = i;
      }
    }
    if (street && (end < rows.size() || rows.size() == 1)) {
      values.put(
          "adresse",
          rows.subList(0, end).stream()
              .map(row -> row.child(1).text())
              .filter(line -> !line.isBlank())
              .collect(Collectors.joining(" ")));
    }
  }

  private static void put(Map<String, String> values, String key, String value) {
    String previous = values.putIfAbsent(key, value);
    if (previous != null && !previous.equals(value)) {
      throw invalid();
    }
  }

  private static JsonNullable<String> proposal(Map<String, String> values, String name) {
    String value = values.get(name);
    return value == null
        ? JsonNullable.undefined()
        : JsonNullable.of(value.isBlank() ? null : value);
  }

  private static FfvbAcquisitionException invalid() {
    return new FfvbAcquisitionException("Unqualified FFVB club lookup or sheet");
  }
}
