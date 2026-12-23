package com.blockout.collector.config;

import jakarta.validation.constraints.AssertTrue;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

/**
 * Optional LNV identification. An empty value keeps Apache's default. Validate the derived flag so
 * a binding failure never echoes the header.
 */
@Validated
@ConfigurationProperties("blockout.acquisition.user-agent")
public record SportsUserAgentProperties(String lnv) {
  private static final Pattern HEADER = Pattern.compile("[!-~](?:[ -~]*[!-~])?");

  @AssertTrue(message = "LNV user agent must be empty or printable ASCII without outer spaces")
  public boolean isLnvValid() {
    return !StringUtils.hasLength(lnv) || HEADER.matcher(lnv).matches();
  }
}
