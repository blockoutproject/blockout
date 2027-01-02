package com.blockout.backend.access.infrastructure;

import com.blockout.backend.access.application.AccessSettingsStore;
import com.blockout.backend.access.application.ReadAccessConfiguration.Snapshot;
import com.blockout.backend.access.domain.AccessSettingsUnavailableException;
import com.blockout.backend.access.domain.ApplicationVersionSettings;
import com.blockout.backend.access.domain.ApplicationVersionSettings.Platform;
import com.blockout.backend.access.domain.MaintenanceSettings;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Maps only valid current database state; initialization is exclusively migration-owned. */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class JpaAccessSettingsStore implements AccessSettingsStore {
  private final AccessSettingsRepository rows;

  /** {@inheritDoc} */
  @Override
  public MaintenanceSettings maintenance() {
    AccessSettingsEntity entity = row("maintenance");
    return maintenance(entity.getActive(), entity.getMessage(), entity.getImageUrl());
  }

  /** {@inheritDoc} */
  @Override
  public ApplicationVersionSettings versions() {
    AccessSettingsEntity entity = row("versions");
    return versions(
        entity.getIosMinimumVersion(),
        entity.getIosStoreUrl(),
        entity.getAndroidMinimumVersion(),
        entity.getAndroidStoreUrl(),
        entity.getMessage());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void saveMaintenance(MaintenanceSettings settings) {
    row("maintenance").maintenance(settings);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void saveVersions(ApplicationVersionSettings settings) {
    row("versions").versions(settings);
  }

  /** {@inheritDoc} */
  @Override
  public Snapshot readComplete() {
    AccessSettingsRows value = rows.complete().orElseThrow(AccessSettingsUnavailableException::new);
    return new Snapshot(
        maintenance(value.active(), value.maintenanceMessage(), value.imageUrl()),
        versions(
            value.iosMinimumVersion(),
            value.iosStoreUrl(),
            value.androidMinimumVersion(),
            value.androidStoreUrl(),
            value.updateMessage()));
  }

  /**
   * Resolves a required fixed row through the caller's current persistence context.
   *
   * @param id fixed settings group identity
   * @return the current managed settings row
   * @throws AccessSettingsUnavailableException if the required row is missing
   */
  private AccessSettingsEntity row(String id) {
    return rows.findById(id).orElseThrow(AccessSettingsUnavailableException::new);
  }

  /**
   * Validates the same stored maintenance facts from entity and complete snapshot reads.
   *
   * @param active required stored activation state
   * @param message optional prepared message
   * @param imageUrl optional prepared image
   * @return complete valid maintenance state
   * @throws AccessSettingsUnavailableException for invalid persisted state
   */
  private static MaintenanceSettings maintenance(Boolean active, String message, String imageUrl) {
    try {
      if (active == null) {
        throw new IllegalArgumentException("Missing active state");
      }
      return new MaintenanceSettings(active, message, imageUrl);
    } catch (IllegalArgumentException invalid) {
      throw new AccessSettingsUnavailableException(invalid);
    }
  }

  /**
   * Validates both platform settings consistently for entity and complete snapshot reads.
   *
   * @param iosMinimumVersion optional stored iOS minimum
   * @param iosStoreUrl optional stored iOS destination
   * @param androidMinimumVersion optional stored Android minimum
   * @param androidStoreUrl optional stored Android destination
   * @param message optional shared update message
   * @return complete valid versions state
   * @throws AccessSettingsUnavailableException for invalid persisted state
   */
  private static ApplicationVersionSettings versions(
      String iosMinimumVersion,
      String iosStoreUrl,
      String androidMinimumVersion,
      String androidStoreUrl,
      String message) {
    try {
      return new ApplicationVersionSettings(
          new Platform(iosMinimumVersion, iosStoreUrl),
          new Platform(androidMinimumVersion, androidStoreUrl),
          message);
    } catch (IllegalArgumentException invalid) {
      throw new AccessSettingsUnavailableException(invalid);
    }
  }
}
