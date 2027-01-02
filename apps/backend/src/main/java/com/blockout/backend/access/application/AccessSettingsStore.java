package com.blockout.backend.access.application;

import com.blockout.backend.access.domain.ApplicationVersionSettings;
import com.blockout.backend.access.domain.MaintenanceSettings;

/**
 * Settings persistence; writes participate in the caller's transaction with native JPA versions.
 */
public interface AccessSettingsStore {
  /** Returns complete stored maintenance, failing unavailable for a missing or invalid row. */
  MaintenanceSettings maintenance();

  /** Returns complete stored versions, failing unavailable for a missing or invalid row. */
  ApplicationVersionSettings versions();

  /** Applies a validated maintenance change in the caller's transaction. */
  void saveMaintenance(MaintenanceSettings settings);

  /** Applies both validated platforms together in the caller's transaction. */
  void saveVersions(ApplicationVersionSettings settings);

  /**
   * Reads both fixed rows with one SQL statement snapshot; missing/invalid data stays unavailable.
   */
  ReadAccessConfiguration.Snapshot readComplete();
}
