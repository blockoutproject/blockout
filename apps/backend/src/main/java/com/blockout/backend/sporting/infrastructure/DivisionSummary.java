package com.blockout.backend.sporting.infrastructure;

import java.util.UUID;

/** Division metadata selected for public and administrative reads without loading image bytes. */
interface DivisionSummary {
  UUID getId();

  String getName();

  String getColor();

  String getGradientStart();

  String getGradientMiddle();

  String getGradientEnd();

  SportingLogo getLogo();

  boolean isActive();
}
