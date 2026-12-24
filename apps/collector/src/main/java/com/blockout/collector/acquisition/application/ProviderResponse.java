package com.blockout.collector.acquisition.application;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.jspecify.annotations.Nullable;

/** Bounded decompressed provider content and its final URL after redirects. */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public final class ProviderResponse {
  private final byte[] body;
  private final URI url;
  private final @Nullable Instant receivedAt;

  public ProviderResponse(byte[] body, URI url) {
    this(body, url, null);
  }

  /** A transport that awaits an acknowledgement records receipt before that wait. */
  public Instant observedAt(Clock clock) {
    return receivedAt == null ? clock.instant() : receivedAt;
  }
}
