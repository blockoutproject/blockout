package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.AcquisitionFailure;
import com.blockout.collector.acquisition.application.ProviderException;
import java.net.URI;

/** Safe scope-level refusal. Original provider bodies are deliberately excluded. */
public final class FfvbAcquisitionException extends ProviderException {
  public FfvbAcquisitionException(String reason) {
    this(reason, null);
  }

  FfvbAcquisitionException(String message, Throwable cause) {
    this(message, cause, STRUCTURE);
  }

  private FfvbAcquisitionException(String message, Throwable cause, URI reasonType) {
    super(message, cause, reasonType);
  }

  static FfvbAcquisitionException unsupportedCalendar() {
    return new FfvbAcquisitionException(
        "Unsupported FFVB calendar format",
        null,
        URI.create("urn:blockout:acquisition:ffvb-unsupported-calendar-format"));
  }

  static FfvbAcquisitionException permitUnavailable() {
    return new FfvbAcquisitionException(
        "FFVB start unavailable within permit wait", null, TECHNICAL);
  }

  static FfvbAcquisitionException transport(RuntimeException failure) {
    return new FfvbAcquisitionException(AcquisitionFailure.reason(failure), failure, TECHNICAL);
  }
}
