package com.blockout.collector.config;

import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import jakarta.validation.constraints.NotNull;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Deployment exclusions for this collector incarnation, independent of stored season controls. */
@Validated
@ConfigurationProperties("blockout.acquisition.schedule")
public record AcquisitionScheduleProperties(
    @NotNull Set<@NotNull CollectionProviderEnum> disabledProviders) {}
