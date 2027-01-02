package com.blockout.backend.notifications.infrastructure;

import com.blockout.backend.config.MappingConfiguration;
import com.blockout.backend.notifications.domain.MatchAnnouncementFacts;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/** Detaches notification allowances without changing their lifecycle. */
@Mapper(config = MappingConfiguration.class)
interface NotificationPersistenceMapper {
  /**
   * Detaches persisted allowances without advancing their monotone lifecycle.
   *
   * @param source current retained allowance row
   * @return immutable domain facts
   */
  @Mapping(target = "consumeResult", ignore = true)
  MatchAnnouncementFacts toDomain(MatchAnnouncementEntity source);
}
