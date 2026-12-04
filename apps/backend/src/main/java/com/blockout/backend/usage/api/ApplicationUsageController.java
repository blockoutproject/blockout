package com.blockout.backend.usage.api;

import com.blockout.backend.generated.mobile.api.ApplicationUsageApi;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Accepts foreground reports counted by the standard HTTP observation. */
@RestController
public class ApplicationUsageController implements ApplicationUsageApi {
  /** {@inheritDoc} */
  @Override
  public ResponseEntity<Void> recordApplicationOpening() {
    return ResponseEntity.noContent().build();
  }
}
