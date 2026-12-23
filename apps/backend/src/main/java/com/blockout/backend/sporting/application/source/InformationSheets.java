package com.blockout.backend.sporting.application.source;

import com.blockout.backend.sporting.application.model.MatchObservation.InformationSheet;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** The shared information form identifies the document authority independently of the calendar. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class InformationSheets {
  /** An established LNV XML association survives rescheduling until an explicit withdrawal. */
  public static boolean accepts(InformationSheet retained, InformationSheet proposed) {
    return retained == null
        || proposed == null
        || !"AALNV".equals(retained.organizerReference())
        || retained.equals(proposed);
  }
}
