package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.ProviderQuery;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.Charset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.apache.hc.core5.http.NameValuePair;
import org.apache.hc.core5.http.message.BasicNameValuePair;
import org.apache.hc.core5.net.URIBuilder;
import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.FormElement;
import org.jspecify.annotations.Nullable;

/** Official page context shared by discovery and admitted competition reads. */
final class FfvbPage {
  static final Charset CHARSET = Charset.forName("windows-1252");
  static final String CALENDAR = "/ffvbapp/resu/vbspo_calendrier.php";
  static final String SCORESHEET = "/ffvbapp/resu/ffvolley_fdme.php";
  static final String EXPORT = "/ffvbapp/resu/vbspo_calendrier_export.php";
  private static final Set<String> CALENDAR_FIELDS =
      Set.of(
          "saison",
          "codent",
          "poule",
          "division",
          "tour",
          "coddiv",
          "calend",
          "equipe",
          "rech_equipe");

  private FfvbPage() {}

  static Document parse(byte[] body, URI url) {
    return Jsoup.parse(new String(body, CHARSET), url.toString());
  }

  static boolean hasOfficialResultsOrigin(URI url) {
    return "https".equalsIgnoreCase(url.getScheme())
        && "www.ffvbbeach.org".equalsIgnoreCase(url.getHost())
        && (url.getPort() == -1 || url.getPort() == 443)
        && url.getRawUserInfo() == null
        && url.getRawFragment() == null;
  }

  static Map<String, String> fields(URI url) {
    return ProviderQuery.fields(url, FfvbPage::invalid);
  }

  static URI complete(URI url) {
    try {
      return new URIBuilder(url).setParameter("calend", "COMPLET").build();
    } catch (URISyntaxException invalid) {
      throw invalid();
    }
  }

  static Map<String, String> calendarFields(URI url) {
    Map<String, String> query = fields(url);
    if (!CALENDAR_FIELDS.containsAll(query.keySet())
        || query.containsValue(null)
        || !hasOfficialResultsOrigin(url)
        || !CALENDAR.equals(url.getRawPath())
        || !"COMPLET".equals(query.get("calend"))
        || query.getOrDefault("saison", "").isBlank()
        || query.getOrDefault("codent", "").isBlank()
        || query.getOrDefault("poule", "").isBlank() == query.getOrDefault("division", "").isBlank()
        || !"".equals(query.getOrDefault("equipe", ""))
        || !"".equals(query.getOrDefault("rech_equipe", ""))) {
      throw invalid();
    }
    return query;
  }

  static Map<String, String> requireContext(Document document, URI url) {
    Map<String, String> query = calendarFields(url);
    // A menu control can contradict the URL. Export fields qualify only their own POST.
    for (String name : List.of("saison", "codent")) {
      for (Element option : document.select("select[name=" + name + "] option[selected]")) {
        if (!query.get(name).equals(option.val())) {
          throw invalid();
        }
      }
    }
    return query;
  }

  static void requireSelection(Map<String, String> query, Target target) {
    String tour = target.tourReference();
    String competition = query.getOrDefault("coddiv", "");
    String pool = query.getOrDefault("poule", "");
    if (!Objects.equals(target.seasonLabel(), query.get("saison"))
        || !Objects.equals(target.organizerReference(), query.get("codent"))
        || !Objects.equals(Objects.requireNonNullElse(tour, ""), query.getOrDefault("tour", ""))
        || !competition.isBlank() && !competition.equals(target.competitionReference())
        || !pool.isEmpty() && !pool.equals(target.poolReference())
        || pool.isEmpty()
            && tour != null
            && !Objects.equals(query.get("division"), target.competitionReference())
        || !query.equals(fields(complete(target.url())))) {
      throw invalid();
    }
  }

  /** Only the exact results form on the verified page authorizes a supplemental POST. */
  static ExportForm export(Document document, URI url) {
    Map<String, String> query = fields(url);
    if (!query.getOrDefault("poule", "").isEmpty() && !query.getOrDefault("tour", "").isEmpty()) {
      throw invalid();
    }
    Map<String, String> expected =
        Map.of(
            "cal_saison",
            query.get("saison"),
            "cal_codent",
            query.get("codent"),
            "cal_codpoule",
            query.getOrDefault("poule", ""),
            "cal_coddiv",
            query.getOrDefault("division", ""),
            "cal_codtour",
            query.getOrDefault("tour", ""),
            "typ_edition",
            "E",
            "type",
            "RES",
            "rech_equipe",
            "");
    ExportForm selected = null;
    for (Element element : document.select("form[method=post][action]")) {
      if (!(element instanceof FormElement form)) {
        continue;
      }
      URI action = action(form);
      if (action == null || !EXPORT.equals(action.getRawPath()) || action.getRawQuery() != null) {
        continue;
      }
      Map<String, String> values = new LinkedHashMap<>();
      for (Connection.KeyVal field : form.formData()) {
        if (values.putIfAbsent(field.key(), field.value()) != null) {
          throw invalid();
        }
      }
      if (!values.equals(expected)) {
        continue;
      }
      ExportForm candidate =
          new ExportForm(
              action,
              values.entrySet().stream()
                  .<NameValuePair>map(
                      field -> new BasicNameValuePair(field.getKey(), field.getValue()))
                  .toList());
      if (selected != null && !selected.equals(candidate)) {
        throw invalid();
      }
      selected = candidate;
    }
    if (selected == null) {
      throw new FfvbAcquisitionException("No matching FFVB results form");
    }
    return selected;
  }

  static @Nullable URI action(FormElement form) {
    try {
      URI action = URI.create(form.absUrl("action"));
      return hasOfficialResultsOrigin(action) ? action : null;
    } catch (IllegalArgumentException malformed) {
      return null;
    }
  }

  record ExportForm(URI action, List<NameValuePair> fields) {}

  private static FfvbAcquisitionException invalid() {
    return new FfvbAcquisitionException("Contradictory FFVB publication context");
  }
}
