package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.ClubSheets;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.hc.core5.http.NameValuePair;
import org.apache.hc.core5.http.message.BasicNameValuePair;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.FormElement;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

/** Reads a single encountered FFVB club through the currently published lookup form. */
@Component
@ConditionalOnBooleanProperty("blockout.acquisition.ffvb-enabled")
public class FfvbClubSheets implements ClubSheets {
  private static final URI LOOKUP =
      URI.create("https://www.ffvbbeach.org/ffvbapp/adressier/recherche.php");
  private static final String LABEL_SEPARATOR_WHITESPACE = " \t\n\u000B\f\r";
  private static final Pattern POSTAL_LOCALITY =
      Pattern.compile("([0-9]{5}|) (.*)", Pattern.DOTALL);
  private final ProviderHttpClient http;

  /**
   * Shares the FFVB request budget with competition acquisition.
   *
   * @param http existing bounded FFVB transport, including origin/redirect checks
   */
  public FfvbClubSheets(@Qualifier("ffvbProviderClient") ProviderHttpClient http) {
    this.http = http;
  }

  /** {@inheritDoc} */
  @Override
  public SportingObservation.Club read(String reference) {
    if (reference == null || reference.isBlank()) {
      throw invalid();
    }
    ProviderResponse response = http.page(LOOKUP);
    Document document = FfvbPage.document(response.body(), response.url());
    List<FormElement> forms =
        document.select("form").stream()
            .filter(FormElement.class::isInstance)
            .map(FormElement.class::cast)
            .filter(
                form ->
                    form.elements().stream()
                        .anyMatch(input -> input.attr("name").equals("id_club")))
            .toList();
    if (forms.size() != 1) {
      throw invalid();
    }
    FormElement form = forms.getFirst();
    if (!"post".equalsIgnoreCase(form.attr("method")) || !form.hasAttr("action")) {
      throw invalid();
    }
    List<NameValuePair> fields =
        form.formData().stream()
            .map(
                field ->
                    (NameValuePair)
                        new BasicNameValuePair(
                            field.key(), field.key().equals("id_club") ? reference : field.value()))
            .toList();
    if (fields.stream().filter(field -> field.getName().equals("id_club")).count() != 1) {
      throw invalid();
    }
    return parse(
        http.post(URI.create(form.absUrl("action")), fields, StandardCharsets.UTF_8), reference);
  }

  /**
   * Interprets attributable labeled fields or published club cards without inventing a logo feed.
   * Invalid nonblank field proposals reach F02's field validator; absent labels stay unknown and
   * explicit empty cells withdraw only that source value.
   *
   * @param body complete Windows-1252 sheet, held only for this interpretation
   * @param reference exact expected encountered identity
   * @return qualified source proposals without an inferred withdrawal
   * @throws FfvbAcquisitionException when labels or identity cannot establish an attributable sheet
   */
  static SportingObservation.Club parse(byte[] body, String reference) {
    Document page = Jsoup.parse(new String(body, FfvbPage.CHARSET));
    if (!page.select("img[src$=clubs_pt.png]").isEmpty()) {
      return publishedSheet(page, reference);
    }
    Map<String, String> fields = new LinkedHashMap<>();
    for (Element row : page.select("tr")) {
      List<Element> cells = row.children().stream().filter(cell -> cell.is("td,th")).toList();
      if (cells.size() != 2 || !cells.getFirst().select("table").isEmpty()) {
        continue;
      }
      String label = cells.getFirst().text().strip();
      // Only ASCII spacing belongs to the trailing-colon delimiter in the normalized label.
      if (label.endsWith(":")) {
        int labelEnd = label.length() - 1;
        while (labelEnd > 0
            && LABEL_SEPARATOR_WHITESPACE.indexOf(label.charAt(labelEnd - 1)) >= 0) {
          labelEnd--;
        }
        label = label.substring(0, labelEnd);
      }
      label = label.toLowerCase(Locale.FRENCH);
      if (!Set.of(
              "code club",
              "nom du club",
              "adresse",
              "ville",
              "code postal",
              "email",
              "téléphone",
              "site web")
          .contains(label)) {
        continue;
      }
      String value = cells.getLast().text().strip();
      if (fields.putIfAbsent(label, value) != null && !fields.get(label).equals(value)) {
        throw invalid();
      }
    }
    if (!reference.equals(fields.get("code club"))
        || !fields.containsKey("nom du club")
        || fields.get("nom du club").isBlank()) {
      throw invalid();
    }
    return observation(fields);
  }

  /**
   * Reads the published identity header and club-only cards. League, committee and named-person
   * sections supply no club contact proposals. The observed postal row has a five-digit or empty
   * postcode, its native space separator and a city; this is source-format recognition, not F02
   * postcode validation. Only one unmarked postal row at the end qualifies the complete address
   * block. Without it, only an independently identified street row is usable; ambiguous or
   * inseparable components stay unknown. Empty components preserve their native separator.
   *
   * @param page ephemeral parsed club sheet
   * @param reference exact encountered identity, including leading zeros
   * @return normalized club proposals from recognized cards only
   */
  private static SportingObservation.Club publishedSheet(Document page, String reference) {
    List<Element> headers = page.select("td[colspan=2]:has(img[src$=clubs_pt.png])");
    if (headers.size() != 1) {
      throw invalid();
    }
    String heading = headers.getFirst().text();
    if (!heading.startsWith(reference + " ")) {
      throw invalid();
    }
    String name = heading.substring(reference.length()).strip();
    if (name.isEmpty()) {
      throw invalid();
    }
    Map<String, String> fields = new LinkedHashMap<>();
    fields.put("nom du club", name);
    Element contacts = card(page, "Coordonnées");
    if (contacts != null) {
      for (Element row : rows(contacts).stream().skip(1).toList()) {
        List<Element> cells = row.children().stream().filter(cell -> cell.is("td,th")).toList();
        if (cells.size() != 2) {
          throw invalid();
        }
        Element label = cells.getFirst();
        String key = null;
        if (!label.select("img[src$=ico_mail_rg.png]").isEmpty()) {
          key = "email";
        } else if (!label.select("img[src$=ico_spo_www_rg.png]").isEmpty()) {
          key = "site web";
        } else if (label.text().equalsIgnoreCase("Portable")) {
          key = "téléphone";
        }
        if (key != null && fields.putIfAbsent(key, cells.getLast().text().strip()) != null) {
          throw invalid();
        }
      }
    }
    Element address = card(page, "Siège social");
    if (address != null) {
      List<Element> rows = rows(address);
      List<Element> values =
          rows.stream()
              .skip(1)
              .map(
                  row -> {
                    List<Element> cells =
                        row.children().stream().filter(cell -> cell.is("td")).toList();
                    if (cells.size() != 2) {
                      throw invalid();
                    }
                    return cells.getLast();
                  })
              .toList();
      List<Element> localities =
          values.stream()
              .filter(value -> value.parent().select("img[src$=ico_dossier_rg.png]").isEmpty())
              .filter(
                  value ->
                      POSTAL_LOCALITY.matcher(value.wholeText().replace('\u00a0', ' ')).matches())
              .toList();
      Element locality =
          localities.size() == 1 && localities.getFirst() == values.getLast()
              ? localities.getFirst()
              : null;
      if (locality != null) {
        Matcher components = POSTAL_LOCALITY.matcher(locality.wholeText().replace('\u00a0', ' '));
        if (!components.matches()) {
          throw invalid();
        }
        fields.put("code postal", components.group(1).strip());
        fields.put("ville", components.group(2).strip());
      }
      List<Element> streets =
          values.stream()
              .filter(value -> !value.parent().select("img[src$=ico_dossier_rg.png]").isEmpty())
              .toList();
      if (streets.size() == 1
          && streets.getFirst() == values.getFirst()
          && (locality != null || values.size() == 1)) {
        int streetEnd = locality == null ? values.size() : values.size() - 1;
        fields.put(
            "adresse",
            String.join(
                " ",
                values.subList(0, streetEnd).stream()
                    .map(value -> value.text().strip())
                    .filter(line -> !line.isEmpty())
                    .toList()));
      }
    }
    return observation(fields);
  }

  /**
   * Finds one explicitly titled card, excluding enclosing tables with nested content.
   *
   * @param page current sheet
   * @param title published card heading
   * @return the recognized card, or null when that source section is omitted
   */
  private static Element card(Document page, String title) {
    List<Element> cards =
        page.select("table").stream()
            .filter(table -> !rows(table).isEmpty())
            .filter(table -> rows(table).getFirst().text().equalsIgnoreCase(title))
            .toList();
    if (cards.size() > 1) {
      throw invalid();
    }
    return cards.isEmpty() ? null : cards.getFirst();
  }

  /**
   * Keeps only a table's own rows so unrelated nested sections cannot supply field values.
   *
   * @param table owning native card
   * @return direct rows in publication order
   */
  private static List<Element> rows(Element table) {
    return table.select("tr").stream().filter(row -> row.closest("table") == table).toList();
  }

  /**
   * Maps recognized fields while leaving validation and current privacy restrictions with F02.
   *
   * @param fields attributable source proposals, without unrelated person/league sections
   * @return independent absent, empty or nonblank proposals
   */
  private static SportingObservation.Club observation(Map<String, String> fields) {
    return SportingObservation.Club.builder()
        .sourceName(fields.get("nom du club"))
        .address(proposal(fields, "adresse"))
        .city(proposal(fields, "ville"))
        .postalCode(proposal(fields, "code postal"))
        .email(proposal(fields, "email"))
        .phone(proposal(fields, "téléphone"))
        .website(proposal(fields, "site web"))
        .build();
  }

  /**
   * Preserves omission versus explicit source absence independently for each recognized field.
   *
   * @param fields qualified labeled sheet values
   * @param label exact supported native label
   * @return absent wrapper for unknown, present null for empty, otherwise the unvalidated proposal
   */
  private static JsonNullable<String> proposal(Map<String, String> fields, String label) {
    if (!fields.containsKey(label)) {
      return JsonNullable.undefined();
    }
    String value = fields.get(label);
    return JsonNullable.of(value.isBlank() ? null : value);
  }

  /** Creates a fixed safe diagnostic without any club contacts or provider payload. */
  private static FfvbAcquisitionException invalid() {
    return new FfvbAcquisitionException("Unqualified FFVB club sheet or lookup form");
  }
}
