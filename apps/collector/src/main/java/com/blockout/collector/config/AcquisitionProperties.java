package com.blockout.collector.config;

import com.blockout.collector.acquisition.application.FfvbPassageActivity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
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
 * @param ffvbOrdinaryRefreshPeriod optional override for the FFVB ordinary permit period
 * @param ffvbRefreshPeriod optional override for the FFVB peak permit period
 * @param permitTimeout maximum permit wait; zero requests immediate refusal when exhausted
 * @param ffvbPermitTimeout optional override for the wait at each FFVB permit gate
 * @param documentTeamAssociations verified auxiliary document labels; empty leaves them unavailable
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
    @DurationMin(inclusive = false) Duration ffvbOrdinaryRefreshPeriod,
    @DurationMin(inclusive = false) Duration ffvbRefreshPeriod,
    @NotNull @DurationMin Duration permitTimeout,
    @DurationMin Duration ffvbPermitTimeout,
    @NotNull List<@Valid DocumentTeamAssociation> documentTeamAssociations) {

  public int ordinaryConcurrency() {
    return concurrencyPerProvider == null ? 2 : concurrencyPerProvider;
  }

  /** Applies a configured connection ceiling up to the FFVB passage's maximum read width. */
  public int ffvbConnectionLimit() {
    int maximum = FfvbPassageActivity.MAX_CONCURRENT_READS;
    return concurrencyPerProvider == null ? maximum : Math.min(concurrencyPerProvider, maximum);
  }

  public Duration ordinaryRefreshPeriod() {
    return refreshPeriod == null ? Duration.ofSeconds(1) : refreshPeriod;
  }

  public Duration ffvbQuietRefreshPeriod() {
    return ffvbOrdinaryRefreshPeriod == null ? ordinaryRefreshPeriod() : ffvbOrdinaryRefreshPeriod;
  }

  public Duration ffvbPeakRefreshPeriod() {
    if (ffvbRefreshPeriod != null) {
      return ffvbRefreshPeriod;
    }
    return refreshPeriod == null ? Duration.ofMillis(200) : refreshPeriod;
  }

  public Duration ffvbPermitWait() {
    return ffvbPermitTimeout == null ? permitTimeout : ffvbPermitTimeout;
  }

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
      @NotBlank String xmlTeamLabel) {}
}
