package com.blockout.backend.collection.application.service;

import com.blockout.backend.sporting.application.model.AcquisitionWindow;
import java.time.Duration;
import java.time.Instant;

/** Time bounds for one provider’s read of accepted match starts. */
interface CompetitionSchedule {
  AcquisitionWindow window(Instant now);

  /** The admission grid reduces the distribution key modulo the number of ticks per interval. */
  record Opportunity(Duration interval, int distributionKey) {}
}
