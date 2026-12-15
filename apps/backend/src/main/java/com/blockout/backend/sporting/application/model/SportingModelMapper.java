package com.blockout.backend.sporting.application.model;

import com.blockout.backend.config.MappingConfiguration;
import java.util.UUID;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/** Mechanical adaptation between owned sporting values after the use case decides associations. */
@Mapper(config = MappingConfiguration.class)
public interface SportingModelMapper {
  /**
   * Copies official row content with its separately decided participant association.
   *
   * @param source published row without identity-creation authority
   * @param teamId uniquely established participant, or null
   * @return detached row retaining the original statistical values
   */
  StandingsView.Row toRow(StandingsObservation.Row source, UUID teamId);

  /**
   * Retains official row content while replacing only its permitted public association.
   *
   * @param source retained official row
   * @param teamId currently viewable participant, or null
   * @return row with no other content change
   */
  @Mapping(target = "teamId", source = "teamId")
  StandingsView.Row toRow(StandingsView.Row source, UUID teamId);
}
