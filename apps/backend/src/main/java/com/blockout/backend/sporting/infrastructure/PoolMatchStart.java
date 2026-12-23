package com.blockout.backend.sporting.infrastructure;

import java.time.Instant;
import java.util.UUID;

/** A pending FFVB start, a null marker for presence alone, or the latest active LNV start. */
interface PoolMatchStart {
  UUID getPoolId();

  Instant getKickoff();
}
