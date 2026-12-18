package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.sporting.application.model.AcquisitionWindow;
import java.time.Duration;
import java.time.Instant;

/** One provider supplies both the sporting time bounds and the phase of a qualified target. */
interface CompetitionSchedule {
  AcquisitionWindow window(Instant now);

  Opportunity opportunity(Target target, Instant now, boolean stablePool);

  /** The admission grid reduces the distribution key modulo the number of ticks per interval. */
  record Opportunity(Duration interval, int distributionKey) {}
}
