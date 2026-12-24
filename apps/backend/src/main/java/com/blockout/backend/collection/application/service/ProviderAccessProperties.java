package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.Map;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "blockout.collection.access", ignoreUnknownFields = false)
public record ProviderAccessProperties(
    @NotEmpty
        Map<CollectionProviderEnum, @NotNull @DurationMin(inclusive = false) Duration>
            minimumSpacing) {
  Duration spacing(CollectionProviderEnum provider) {
    Duration spacing = minimumSpacing.get(provider);
    if (spacing == null) {
      throw CollectionConflictException.invalidContext();
    }
    return spacing;
  }
}
