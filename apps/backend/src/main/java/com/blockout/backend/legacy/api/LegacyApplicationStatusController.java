package com.blockout.backend.legacy.api;

import com.blockout.backend.access.application.MaintenanceAdmission;
import com.blockout.backend.access.domain.AccessSettingsUnavailableException;
import com.blockout.backend.access.domain.MaintenanceSettings;
import com.blockout.backend.generated.legacymobile.api.LegacyApplicationAccessApi;
import com.blockout.backend.generated.legacymobile.model.LegacyApplicationStatusResponse;
import com.blockout.backend.legacy.infrastructure.LegacyRetirementProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Serves the public status read used by installed V1 clients. */
@RestController
@RequiredArgsConstructor
@EnableConfigurationProperties(LegacyRetirementProperties.class)
public class LegacyApplicationStatusController implements LegacyApplicationAccessApi {
  private final LegacyRetirementProperties properties;
  private final MaintenanceAdmission maintenanceAdmission;
  private final LegacyApplicationStatusMapper mapper;

  /** {@inheritDoc} */
  @Override
  public ResponseEntity<LegacyApplicationStatusResponse> getLegacyApplicationStatus() {
    if (!properties.isConfigured()) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
    }
    try {
      MaintenanceSettings maintenance =
          properties.maintenance() ? maintenanceAdmission.currentMaintenance() : null;
      return ResponseEntity.ok()
          .cacheControl(CacheControl.noStore())
          .body(mapper.toDto(properties, maintenance));
    } catch (AccessSettingsUnavailableException unavailable) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, null, unavailable);
    }
  }
}
