package com.blockout.collector.config;

import jakarta.validation.constraints.AssertTrue;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

/**
 * Sports client identification. An empty LNV value keeps Apache's default. Validate the derived
 * flag so a binding failure never echoes the header.
 */
@Validated
@ConfigurationProperties("blockout.acquisition.user-agent")
public record SportsUserAgentProperties(String ffvb, String lnv) {
  private static final Pattern HEADER = Pattern.compile("[!-~](?:[ -~]*[!-~])?");

  @AssertTrue(message = "FFVB user agent must be printable ASCII without outer spaces")
  public boolean isFfvbValid() {
    return ffvb != null && HEADER.matcher(ffvb).matches();
  }

  @AssertTrue(message = "LNV user agent must be empty or printable ASCII without outer spaces")
  public boolean isLnvValid() {
    return !StringUtils.hasLength(lnv) || HEADER.matcher(lnv).matches();
  }
}
