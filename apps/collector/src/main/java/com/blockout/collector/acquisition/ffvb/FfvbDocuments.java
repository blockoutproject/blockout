package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.SportingObservation.InformationSheet;
import java.net.URI;
import java.util.List;
import org.apache.hc.core5.http.NameValuePair;
import org.apache.hc.core5.http.message.BasicNameValuePair;
import org.apache.hc.core5.net.URIBuilder;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.FormElement;

/** Qualifies only forms published on the attributed row. Neither document is fetched here. */
record FfvbDocuments(InformationSheet information, URI scoresheet) {
  static FfvbDocuments read(Element row, String season, String organizer, String reference) {
    boolean information = false;
    URI scoresheet = null;
    for (Element candidate : row.select("form[method=post][action]")) {
      if (!(candidate instanceof FormElement form)) {
        continue;
      }
      URI action = FfvbPage.action(form);
      if (action == null) {
        continue;
      }
      if ("/ffvbapp/adressier/fiche_match_ffvb.php".equals(action.getRawPath())
          && action.getRawQuery() == null) {
        information |=
            qualified(
                form.formData().stream()
                    .map(field -> new BasicNameValuePair(field.key(), field.value()))
                    .toList(),
                "wss_saison",
                season,
                organizer,
                reference);
      } else if (FfvbPage.SCORESHEET.equals(action.getRawPath())
          && scoresheet == null
          && form.formData().isEmpty()
          && qualified(
              new URIBuilder(action).getQueryParams(), "saison", season, organizer, reference)) {
        scoresheet = action;
      }
    }
    // FFVB can replace the information form with the scoresheet after a result.
    return new FfvbDocuments(
        information || scoresheet != null
            ? new InformationSheet(season, organizer, reference)
            : null,
        scoresheet);
  }

  private static boolean qualified(
      List<? extends NameValuePair> fields,
      String seasonField,
      String season,
      String organizer,
      String reference) {
    return fields.size() == 3
        && fields.contains(new BasicNameValuePair(seasonField, season))
        && fields.contains(new BasicNameValuePair("codent", organizer))
        && fields.contains(new BasicNameValuePair("codmatch", reference));
  }
}
