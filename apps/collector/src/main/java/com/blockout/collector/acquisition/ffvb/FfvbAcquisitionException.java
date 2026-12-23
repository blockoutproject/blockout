package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.ProviderException;
import java.net.URI;

/** Only fixed diagnostics may cross the provider boundary. */
final class FfvbAcquisitionException extends ProviderException {
  FfvbAcquisitionException(String reason) {
    this(reason, STRUCTURE);
  }

  private FfvbAcquisitionException(String reason, URI type) {
    super(reason, null, type);
  }

  static FfvbAcquisitionException unsupportedCalendar() {
    return new FfvbAcquisitionException(
        "Unsupported FFVB calendar format",
        URI.create("urn:blockout:acquisition:ffvb-unsupported-calendar-format"));
  }
}
