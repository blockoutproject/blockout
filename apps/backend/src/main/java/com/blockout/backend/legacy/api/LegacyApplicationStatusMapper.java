package com.blockout.backend.legacy.api;

import com.blockout.backend.access.domain.MaintenanceSettings;
import com.blockout.backend.config.MappingConfiguration;
import com.blockout.backend.generated.legacymobile.model.LegacyApplicationStatusResponse;
import com.blockout.backend.legacy.infrastructure.LegacyRetirementProperties;
import com.blockout.backend.shared.api.RequiredNullableMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.openapitools.jackson.nullable.JsonNullable;

/** Projects transition settings into the generated historical wire shape. */
@Mapper(
    config = MappingConfiguration.class,
    imports = JsonNullable.class,
    uses = RequiredNullableMapping.class)
public interface LegacyApplicationStatusMapper {
  /**
   * Projects the legacy activation independently of the global V2 maintenance decision.
   *
   * @param properties complete, validated legacy transition inputs
   * @param content prepared maintenance content, or null in update mode
   * @return the legacy representation with explicit nulls for unused required fields
   */
  @Mapping(target = "maintenance", source = "properties.maintenance")
  @Mapping(
      target = "message",
      expression = "java(JsonNullable.of(content == null ? null : content.message()))")
  @Mapping(
      target = "imageUrl",
      expression = "java(JsonNullable.of(content == null ? null : content.imageUrl()))")
  @Mapping(target = "lastUpdate", expression = "java(JsonNullable.of(null))")
  @Mapping(target = "forceUpdateMessage", ignore = true)
  @Mapping(target = "additionalProperties", ignore = true)
  LegacyApplicationStatusResponse toDto(
      LegacyRetirementProperties properties, MaintenanceSettings content);
}
