package com.blockout.backend.collection.application.service;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Time an admission in its existing transaction, including an additional group of roles. */
@Slf4j
final class AdmissionTiming implements AutoCloseable {
  private final MeterRegistry meters;
  private String family = "unknown";
  private Timer.Sample guard;
  private Timer.Sample preparation;
  private Timer.Sample selection;

  AdmissionTiming(MeterRegistry meters) {
    this.meters = meters;
    guard = Timer.start(meters);
  }

  void family(String value) {
    family = value;
  }

  /** Serving a role already in the snapshot is not a second admission. */
  void alreadyAdmitted() {
    guard = null;
  }

  void recordSuccess() {
    record(guard, "guard_acquisition", true);
    guard = null;
  }

  void prepare() {
    recordSuccess();
    preparation = Timer.start(meters);
  }

  void selecting() {
    selection = Timer.start(meters);
  }

  void selected() {
    record(selection, "target_selection", true);
    selection = null;
  }

  @Override
  public void close() {
    if (guard != null) {
      record(guard, "guard_acquisition", false);
    }
    if (selection != null) {
      record(selection, "target_selection", false);
    }
    if (preparation != null) {
      timeTransactionCompletion();
    }
  }

  private void timeTransactionCompletion() {
    Timer.Sample completion = Timer.start(meters);
    // Hibernate can defer snapshot inserts until the admission transaction commits.
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCompletion(int status) {
            boolean committed = status == STATUS_COMMITTED;
            record(preparation, "target_preparation", committed);
            record(completion, "transaction_completion", committed);
          }
        });
  }

  private void record(Timer.Sample sample, String phase, boolean success) {
    try {
      sample.stop(
          meters.timer(
              "collection.admission.duration",
              "phase",
              phase,
              "family",
              family,
              "outcome",
              success ? "success" : "failed"));
    } catch (RuntimeException failure) {
      log.atWarn()
          .addKeyValue("operation", "collection_admission_timing")
          .addKeyValue("phase", phase)
          .addKeyValue("outcome", "unavailable")
          .addKeyValue("error.type", failure.getClass().getName())
          .log("Collection admission timing is unavailable");
    }
  }
}
