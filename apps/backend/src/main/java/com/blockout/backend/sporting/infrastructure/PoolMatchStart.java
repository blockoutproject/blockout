package com.blockout.backend.sporting.infrastructure;

import java.time.Instant;
import java.util.UUID;

/** A nearby match exists in the FFVB pool or LNV phase. The maximum covers only fast starts. */
interface PoolMatchStart {
  UUID getPoolId();

  Instant getLatestStart();
}
