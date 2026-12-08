package com.blockout.backend.legacy.infrastructure;

import jakarta.validation.constraints.Pattern;
import org.hibernate.validator.constraints.URL;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Read-only legacy transition inputs. The thresholds are independent of mutable V2 admission
 * settings. At retirement, release qualification verifies that the versions exclude every supported
 * V1 build and the URLs identify the existing apps.
 *
 * @param minVersionIos legacy iOS threshold for the current transition stage, or null before
 *     configuration
 * @param minVersionAndroid legacy Android threshold for the current transition stage, or null
 *     before configuration
 * @param storeUrlIos existing HTTPS App Store listing, or null before configuration
 * @param storeUrlAndroid existing HTTPS Google Play listing, or null before configuration
 * @param maintenance whether to publish the prepared maintenance content to installed V1 clients
 */
@Validated
@ConfigurationProperties("blockout.legacy")
public record LegacyRetirementProperties(
    @Pattern(regexp = RELEASE_VERSION) String minVersionIos,
    @Pattern(regexp = RELEASE_VERSION) String minVersionAndroid,
    @Pattern(regexp = "\\S+") @URL(protocol = "https", host = "apps.apple.com") String storeUrlIos,
    @Pattern(regexp = "\\S+") @URL(protocol = "https", host = "play.google.com")
        String storeUrlAndroid,
    boolean maintenance) {
  private static final String RELEASE_VERSION = "(?:0|[1-9][0-9]*)(?:\\.(?:0|[1-9][0-9]*)){2}";

  /**
   * Requires all retirement inputs before publishing any threshold; startup validates supplied
   * values.
   *
   * @return whether both platforms have an explicit version and store destination
   */
  public boolean isConfigured() {
    return minVersionIos != null
        && minVersionAndroid != null
        && storeUrlIos != null
        && storeUrlAndroid != null;
  }
}
