package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Authority for one preproduction qualification, bound only under the FFVB pilot profile.
 *
 * @param revision expected registration revision of this startup
 * @param starts durable start count before qualification
 * @param limit maximum additional physical starts across all FFVB requests
 * @param expiresAt exclusive cutoff for a new transfer
 * @param controlId active season control
 * @param pools approved pool identity at each level
 */
@Validated
@ConfigurationProperties(prefix = "blockout.ffvb-pilot", ignoreUnknownFields = false)
public record FfvbPilotProperties(
    @Positive long revision,
    @DefaultValue("-1") @PositiveOrZero long starts,
    @Positive int limit,
    @NotNull Instant expiresAt,
    @NotNull UUID controlId,
    @NotNull Map<CollectionSourceScopeEnum, UUID> pools) {
  public FfvbPilotProperties {
    if (pools != null) {
      pools = Map.copyOf(pools);
    }
  }
}
