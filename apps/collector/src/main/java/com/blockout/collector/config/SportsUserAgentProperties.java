package com.blockout.collector.config;

import jakarta.validation.constraints.AssertTrue;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

/**
 * HTTP identification for all reads by each sports client. Validate flags so a binding failure does
 * not echo the configured header.
 *
 * @param ffvb required FFVB identity
 * @param lnv optional LNV identity, empty keeps Apache's default
 */
@Validated
@ConfigurationProperties("blockout.acquisition.user-agent")
public record SportsUserAgentProperties(String ffvb, String lnv) {
  private static final Pattern HEADER = Pattern.compile("[!-~](?:[ -~]*[!-~])?");

  @AssertTrue(message = "FFVB user agent must be nonempty printable ASCII without outer spaces")
  public boolean isFfvbValid() {
    return ffvb != null && HEADER.matcher(ffvb).matches();
  }

  @AssertTrue(message = "LNV user agent must be empty or printable ASCII without outer spaces")
  public boolean isLnvValid() {
    return !StringUtils.hasLength(lnv) || HEADER.matcher(lnv).matches();
  }
}
