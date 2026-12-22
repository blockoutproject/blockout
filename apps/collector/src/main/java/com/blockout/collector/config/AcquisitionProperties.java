package com.blockout.collector.config;

import com.blockout.collector.acquisition.ffvb.FfvbPassageActivity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.List;
import org.hibernate.validator.constraints.URL;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Source boundaries and per-provider budgets for the single collector instance. Defaults belong to
 * application.yaml; the native transport consumes these limits without a second configuration
 * loader.
 *
 * @param ffvbOrigins exact allowed FFVB origins, including redirect destinations
 * @param lnvOrigins exact allowed LNV page and document-index origins
 * @param ignOrigins exact allowed municipal geocoding origins
 * @param timeout positive maximum wait for connection, pool lease and response
 * @param maxResponseBytes maximum complete decompressed response size; overflow must fail
 * @param maxRedirects maximum redirects, each still subject to the provider's origin boundary
 * @param concurrencyPerProvider optional shared connection ceiling
 * @param permitsPerPeriod provider request permits shared across seasons and families
 * @param refreshPeriod optional shared native permit refresh period
 * @param ffvbRefreshPeriod optional override for the FFVB peak permit period
 * @param permitTimeout maximum permit wait; zero requests immediate refusal when exhausted
 * @param ffvbBudget optional ordinary interval and permit wait for FFVB
 * @param lnvBudget optional interval and permit wait for LNV
 * @param ignBudget optional interval and permit wait for IGN
 * @param documentTeamAssociations verified auxiliary document labels; empty leaves them unavailable
 * @param ffvbProxy optional fixed forward proxy for all FFVB reads
 * @param lnvProxy optional fixed forward proxy for all LNV reads
 * @param ignProxy optional fixed forward proxy for all geocoding reads
 * @param ffvbStartsPerMinute optional rolling FFVB cap with gradual refill
 */
@Validated
@ConfigurationProperties("blockout.acquisition")
public record AcquisitionProperties(
    @NotEmpty List<@NotBlank @URL(regexp = "https?://[^/?#@\\s]+") String> ffvbOrigins,
    @NotEmpty List<@NotBlank @URL(regexp = "https?://[^/?#@\\s]+") String> lnvOrigins,
    @NotEmpty List<@NotBlank @URL(regexp = "https?://[^/?#@\\s]+") String> ignOrigins,
    @NotNull @DurationMin(inclusive = false) Duration timeout,
    @Positive int maxResponseBytes,
    @PositiveOrZero int maxRedirects,
    @Positive Integer concurrencyPerProvider,
    @Positive int permitsPerPeriod,
    @DurationMin(inclusive = false) Duration refreshPeriod,
    @DurationMin(inclusive = false) Duration ffvbRefreshPeriod,
    @NotNull @DurationMin Duration permitTimeout,
    @Valid PermitSettings ffvbBudget,
    @Valid PermitSettings lnvBudget,
    @Valid PermitSettings ignBudget,
    @NotNull List<@Valid DocumentTeamAssociation> documentTeamAssociations,
    String ffvbProxy,
    String lnvProxy,
    String ignProxy,
    @Positive Integer ffvbStartsPerMinute) {

  // Validate a derived boolean so a binding failure never echoes an invalid proxy address.
  @AssertTrue(message = "FFVB proxy must be an HTTP host with an explicit port")
  public boolean isFfvbProxyValid() {
    return validProxy(ffvbProxy);
  }

  @AssertTrue(message = "LNV proxy must be an HTTP host with an explicit port")
  public boolean isLnvProxyValid() {
    return validProxy(lnvProxy);
  }

  @AssertTrue(message = "IGN proxy must be an HTTP host with an explicit port")
  public boolean isIgnProxyValid() {
    return validProxy(ignProxy);
  }

  private static boolean validProxy(String proxy) {
    if (proxy == null || proxy.isEmpty()) {
      return true;
    }
    try {
      URI endpoint = new URI(proxy);
      return "http".equalsIgnoreCase(endpoint.getScheme())
          && endpoint.getHost() != null
          && endpoint.getPort() > 0
          && endpoint.getPort() <= 65535
          && endpoint.getRawUserInfo() == null
          && endpoint.getRawPath().isEmpty()
          && endpoint.getRawQuery() == null
          && endpoint.getRawFragment() == null;
    } catch (URISyntaxException invalid) {
      return false;
    }
  }

  public int ordinaryConcurrency() {
    return concurrencyPerProvider == null ? 2 : concurrencyPerProvider;
  }

  /** Applies a configured connection ceiling up to the FFVB passage's maximum read width. */
  public int ffvbConnectionLimit() {
    int maximum =
        ffvbStartsPerMinute == null
            ? FfvbPassageActivity.MAX_CONCURRENT_READS
            : FfvbPassageActivity.BURST_READS;
    return concurrencyPerProvider == null ? maximum : Math.min(concurrencyPerProvider, maximum);
  }

  public Duration ordinaryRefreshPeriod() {
    return refreshPeriod == null ? Duration.ofSeconds(1) : refreshPeriod;
  }

  public Duration ffvbPeakRefreshPeriod() {
    if (ffvbRefreshPeriod != null) {
      return ffvbRefreshPeriod;
    }
    return refreshPeriod == null ? Duration.ofMillis(200) : refreshPeriod;
  }

  /** Resolves each omitted provider setting from the common budget. */
  public PermitSettings resolvePermitSettings(PermitSettings override) {
    Duration sharedPeriod = ordinaryRefreshPeriod();
    if (override == null) {
      return new PermitSettings(sharedPeriod, permitTimeout);
    }
    return new PermitSettings(
        override.refreshPeriod() == null ? sharedPeriod : override.refreshPeriod(),
        override.permitTimeout() == null ? permitTimeout : override.permitTimeout());
  }

  /** Per-provider pacing and maximum wait for a permit. */
  public record PermitSettings(
      @DurationMin(inclusive = false) Duration refreshPeriod,
      @DurationMin Duration permitTimeout) {}

  /**
   * Verified provider association used only to identify auxiliary professional information sheets.
   * It does not establish sporting identity or supply an unqualified historical reference.
   *
   * @param seasonStartYear owning sporting season's start year
   * @param championshipReference native championship identity within that season
   * @param nativeTeamReference exact DataProject team identity within the championship
   * @param xmlTeamLabel verified exact label in the applicable LNV document index
   */
  public record DocumentTeamAssociation(
      @Min(1900) long seasonStartYear,
      @NotBlank String championshipReference,
      @NotBlank String nativeTeamReference,
      @NotBlank String xmlTeamLabel) {
    /** A team label is verified only for its full sporting season and championship. */
    public boolean appliesTo(String season, String championship) {
      return championshipReference.equals(championship)
          && (seasonStartYear + "/" + (seasonStartYear + 1)).equals(season);
    }
  }
}
