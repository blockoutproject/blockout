package com.blockout.backend.shared.validation;

import java.net.URI;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** HTTP(S) syntax for published links. Hosts and remote access policies remain with each caller. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class HttpUrl {
  /** A retained stream can still identify its provider even when its port prevents publication. */
  public static boolean hasCredentialFreeHost(URI uri) {
    return uri != null
        && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
        && uri.getHost() != null
        && uri.getRawUserInfo() == null;
  }

  /** Java URI accepts numeric ports beyond the HTTP range and returns -1 for an absent port. */
  public static boolean isValid(URI uri) {
    return hasCredentialFreeHost(uri) && uri.getPort() <= 65535;
  }
}
