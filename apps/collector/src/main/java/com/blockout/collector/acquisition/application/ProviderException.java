package com.blockout.collector.acquisition.application;

import java.net.URI;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** Only provider-owned, safe diagnostics may be retained alongside their acquisition category. */
public abstract class ProviderException extends RuntimeException {
  protected static final URI STRUCTURE = URI.create("urn:blockout:acquisition:structure");
  protected static final URI TECHNICAL = URI.create("urn:blockout:acquisition:technical");

  /** A local request budget refused this attempt before transport. */
  public static final class PermitUnavailable extends ProviderException {
    @Getter private final boolean exchangeStarted;

    public PermitUnavailable(@Nullable Throwable cause) {
      this(cause, false);
    }

    /** A permit refused on a redirect or retry cannot undo the initial exchange. */
    public PermitUnavailable(@Nullable Throwable cause, boolean exchangeStarted) {
      super("Provider request permit unavailable", cause, TECHNICAL);
      this.exchangeStarted = exchangeStarted;
    }
  }

  @Getter private final URI reasonType;

  protected ProviderException(String message, Throwable cause, URI reasonType) {
    super(message, cause);
    this.reasonType = reasonType;
  }
}
