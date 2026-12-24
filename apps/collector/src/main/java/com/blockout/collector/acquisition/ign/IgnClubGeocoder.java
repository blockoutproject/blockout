package com.blockout.collector.acquisition.ign;

import com.blockout.collector.acquisition.application.ClubGeocoder;
import com.blockout.collector.acquisition.application.ProviderException;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.generated.ingestion.model.GeocodingOutcomeEnum;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.message.BasicHeader;
import org.apache.hc.core5.net.URIBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * IGN Géoplateforme club addresses with a municipality fallback, using native filters without score
 * rules.
 */
@Component
@ConditionalOnBooleanProperty("blockout.acquisition.ign-enabled")
public class IgnClubGeocoder implements ClubGeocoder {
  private static final URI SEARCH = URI.create("https://data.geopf.fr/geocodage/search");
  private static final List<Header> SEARCH_HEADERS =
      List.of(
          new BasicHeader("Cache-Control", "no-store"),
          new BasicHeader("Accept", "application/json"));
  private static final Set<Integer> ACCEPTED_STATUSES = Set.of(200, 400);
  private static final int RESULT_LIMIT = 50;
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private final ProviderHttpClient http;

  /**
   * Uses the existing IGN-only bounded budget; public search needs no credential.
   *
   * @param http shared IGN native HTTP client
   */
  public IgnClubGeocoder(@Qualifier("ignProviderClient") ProviderHttpClient http) {
    this.http = http;
  }

  /** {@inheritDoc} */
  @Override
  public SportingObservation.Locality read(
      String address, String municipality, String postalCode, String revision) {
    if (municipality == null || municipality.isBlank()) {
      throw invalid();
    }
    if (address != null && !address.isBlank()) {
      String fullAddress =
          address.strip() + " " + (postalCode == null ? "" : postalCode + " ") + municipality;
      SportingObservation.Locality point =
          search(fullAddress, municipality, postalCode, revision, false);
      if (point.outcome() == GeocodingOutcomeEnum.LOCATED) {
        return point;
      }
    }
    return search(municipality, municipality, postalCode, revision, true);
  }

  @Override
  public String reason(GeocodingOutcomeEnum outcome) {
    return "IGN location: " + outcome.getValue();
  }

  /**
   * Uses the native address index and filters for one phase, sharing the existing bounded budget.
   *
   * @param query address with current context, or municipality alone for fallback
   * @param municipality permitted current city filter
   * @param postalCode optional current postal filter
   * @param revision original F02 locality revision
   * @param municipal restrict the fallback to native municipality features
   * @return the qualified result for the requested address or municipality
   */
  private SportingObservation.Locality search(
      String query, String municipality, String postalCode, String revision, boolean municipal) {
    try {
      URIBuilder uri =
          new URIBuilder(SEARCH)
              .setParameter("q", query)
              .setParameter("city", municipality)
              .setParameter("index", "address")
              .setParameter("autocomplete", "0")
              .setParameter("limit", Integer.toString(RESULT_LIMIT));
      if (municipal) {
        uri.setParameter("type", "municipality");
      }
      if (postalCode != null) {
        uri.setParameter("postcode", postalCode);
      }
      ProviderHttpClient.StatusResponse response =
          http.readStatus(uri.build(), SEARCH_HEADERS, ACCEPTED_STATUSES);
      return parse(response.status(), response.body(), revision, municipal);
    } catch (URISyntaxException invalid) {
      throw invalid();
    }
  }

  /**
   * Qualifies native address features by their ID or municipalities by citycode; malformed content
   * stays technical. Neither postcode equality nor a provider score selects a candidate. Distinct
   * native identities remain ambiguous, including a bounded response at its result limit. A
   * municipal feature in an address response cannot stand in for a resolved street address. A
   * city-filter error may use singular or plural detail, but not both envelopes or additional
   * errors.
   *
   * @param status actual HTTP status
   * @param body complete bounded JSON bytes
   * @param revision original F02 locality revision, never recomputed from provider content
   * @param municipal whether only municipality features are expected
   * @return unique point, ordinary empty or ambiguity; no technical-failure observation is produced
   * @throws ProviderException when neither municipal data nor the city-filter error qualifies
   */
  static SportingObservation.Locality parse(
      int status, byte[] body, String revision, boolean municipal) {
    JsonNode response;
    try {
      response = JSON.readTree(body);
    } catch (JacksonException malformed) {
      throw new InvalidResponse(malformed);
    }
    if (response == null || !response.isObject()) {
      throw new InvalidResponse();
    }
    if (status == 400 && response.path("code").asInt() == 400) {
      JsonNode details = response.path("detail");
      if (details.isMissingNode()) {
        details = response.path("details");
      } else if (response.has("details")) {
        throw new InvalidResponse();
      }
      if (details.isArray()
          && details.size() == 1
          && details.get(0).asString().equals("city: No matching cities found")) {
        return new SportingObservation.Locality(revision, GeocodingOutcomeEnum.EMPTY, null, null);
      }
    }
    JsonNode features = response.path("features");
    if (status != 200
        || !response.path("type").asString().equals("FeatureCollection")
        || !features.isArray()) {
      throw new InvalidResponse();
    }
    Map<String, SportingObservation.Locality> candidates = new LinkedHashMap<>();
    boolean municipalCandidate = false;
    for (JsonNode feature : features) {
      JsonNode properties = feature.path("properties");
      JsonNode coordinates = feature.path("geometry").path("coordinates");
      String type = properties.path("type").asString();
      String code = properties.path("citycode").asString();
      if (!feature.path("type").asString().equals("Feature")
          || !(municipal
              ? type.equals("municipality")
              : Set.of("housenumber", "street", "locality", "municipality").contains(type))
          || code.isBlank()
          || !feature.path("geometry").path("type").asString().equals("Point")
          || !coordinates.isArray()
          || coordinates.size() != 2
          || !coordinates.get(0).isNumber()
          || !coordinates.get(1).isNumber()) {
        throw new InvalidResponse();
      }
      double longitude = coordinates.get(0).asDouble();
      double latitude = coordinates.get(1).asDouble();
      if (!Double.isFinite(latitude)
          || !Double.isFinite(longitude)
          || Math.abs(latitude) > 90
          || Math.abs(longitude) > 180) {
        throw new InvalidResponse();
      }
      SportingObservation.Locality point =
          new SportingObservation.Locality(
              revision, GeocodingOutcomeEnum.LOCATED, latitude, longitude);
      if (!municipal && type.equals("municipality")) {
        municipalCandidate = true;
        continue;
      }
      String identity = municipal ? code : properties.path("id").asString();
      if (identity.isBlank()) {
        throw new InvalidResponse();
      }
      SportingObservation.Locality previous = candidates.putIfAbsent(identity, point);
      if (previous != null && !previous.equals(point)) {
        throw new InvalidResponse();
      }
    }
    if (candidates.isEmpty()) {
      return new SportingObservation.Locality(revision, GeocodingOutcomeEnum.EMPTY, null, null);
    }
    if (!municipalCandidate && candidates.size() == 1 && features.size() < RESULT_LIMIT) {
      return candidates.values().iterator().next();
    }
    return new SportingObservation.Locality(revision, GeocodingOutcomeEnum.AMBIGUOUS, null, null);
  }

  private static IllegalArgumentException invalid() {
    return new IllegalArgumentException("Unqualified IGN geocoding response");
  }

  /** Only the fixed diagnostic crosses the acquisition boundary. */
  private static final class InvalidResponse extends ProviderException {
    private InvalidResponse() {
      this(null);
    }

    private InvalidResponse(JacksonException cause) {
      super("Invalid IGN geocoding response", cause, TECHNICAL);
    }
  }
}
