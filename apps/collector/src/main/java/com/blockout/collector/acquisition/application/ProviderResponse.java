package com.blockout.collector.acquisition.application;

import java.net.URI;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/** Bounded decompressed provider content and its final URL after redirects. */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public final class ProviderResponse {
  private final byte[] body;
  private final URI url;
}
