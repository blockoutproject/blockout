package com.blockout.backend.collection.api;

import com.blockout.backend.collection.application.model.CollectionResult;
import com.blockout.backend.collection.application.model.CollectionState;
import com.blockout.backend.collection.application.model.RecordCollectionResult;
import com.blockout.backend.collection.application.service.FfvbAccess;
import com.blockout.backend.collection.application.service.FfvbCollectionPolicy;
import com.blockout.backend.collection.application.service.FfvbDeadline;
import com.blockout.backend.collection.application.service.FfvbDispatch;
import com.blockout.backend.collection.application.service.FfvbRoleGrants;
import com.blockout.backend.collection.application.service.FfvbSelection;
import com.blockout.backend.collection.application.service.ObserveCollectionSource;
import com.blockout.backend.collection.application.service.ReadFfvbDemand;
import com.blockout.backend.config.MappingConfiguration;
import com.blockout.backend.generated.ingestion.model.CollectionControlInternalResponse;
import com.blockout.backend.generated.ingestion.model.CollectionCycleInternalResponse;
import com.blockout.backend.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetInternalResponse;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetPageInternalResponse;
import com.blockout.backend.generated.ingestion.model.CollectionWorkInternalResponse;
import com.blockout.backend.generated.ingestion.model.CollectorRuntimeInternalResponse;
import com.blockout.backend.generated.ingestion.model.FfvbAccessInternalResponse;
import com.blockout.backend.generated.ingestion.model.FfvbControlInternalResponse;
import com.blockout.backend.generated.ingestion.model.FfvbDeadlineInternalResponse;
import com.blockout.backend.generated.ingestion.model.FfvbDemandInternalResponse;
import com.blockout.backend.generated.ingestion.model.FfvbGrantInternalResponse;
import com.blockout.backend.generated.ingestion.model.FfvbNeedInternalResponse;
import com.blockout.backend.generated.ingestion.model.FfvbReservationInternalResponse;
import com.blockout.backend.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.ObserveSeasonSourceInternalRequest;
import com.blockout.backend.generated.ingestion.model.RecordCollectionResultInternalRequest;
import com.blockout.backend.generated.ingestion.model.ReportFfvbOutcomeInternalRequest;
import com.blockout.backend.generated.ingestion.model.ReserveFfvbInternalRequest;
import com.blockout.backend.generated.ingestion.model.SeasonSourceInternalResponse;
import com.blockout.backend.generated.ingestion.model.SourceValidationInternalResponse;
import com.blockout.backend.generated.ingestion.model.SourceValidationWorkInternalResponse;
import com.blockout.backend.generated.ingestion.model.StartCollectionCycleInternalRequest;
import com.blockout.backend.generated.ingestion.model.SubmitSourceValidationInternalRequest;
import com.blockout.backend.generated.mobile.model.CollectionResultPageResponse;
import com.blockout.backend.generated.mobile.model.CollectionResultResponse;
import com.blockout.backend.generated.mobile.model.CollectionResultSourceResponse;
import com.blockout.backend.generated.mobile.model.CollectionResultSummaryResponse;
import com.blockout.backend.generated.mobile.model.CollectionSeasonResponse;
import com.blockout.backend.generated.mobile.model.SourceBindingResponse;
import com.blockout.backend.generated.mobile.model.SourceCatalogReadResponse;
import com.blockout.backend.generated.mobile.model.SourceCataloguePackResponse;
import com.blockout.backend.generated.mobile.model.SourceCataloguePhaseResponse;
import com.blockout.backend.generated.mobile.model.SourceCataloguePoolResponse;
import com.blockout.backend.generated.mobile.model.SourceCatalogueResponse;
import com.blockout.backend.shared.api.RequiredNullableMapping;
import com.blockout.backend.shared.mapping.TemporalMapping;
import com.blockout.backend.shared.mapping.UriMapping;
import com.blockout.backend.sporting.application.model.SportingViews;
import java.util.Arrays;
import java.util.Objects;
import org.mapstruct.BeanMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.NullValueCheckStrategy;
import org.openapitools.jackson.nullable.JsonNullable;

/**
 * Maps current application state to generated contracts without loading owners or mutating state.
 */
@Mapper(
    config = MappingConfiguration.class,
    uses = {RequiredNullableMapping.class, TemporalMapping.class, UriMapping.class})
public interface CollectionApiMapper {
  /**
   * Wraps selected controls in their existing order.
   *
   * @param source current authorized controls
   * @return the generated collection envelope
   */
  default com.blockout.backend.generated.mobile.model.CollectionControlListResponse toControlsDto(
      java.util.List<CollectionState.ControlView> source) {
    return new com.blockout.backend.generated.mobile.model.CollectionControlListResponse(
        source.stream().map(this::toDto).toList());
  }

  /**
   * Wraps the current preparation seasons in their selected order.
   *
   * @param source authorized season views
   * @return the generated collection envelope
   */
  default com.blockout.backend.generated.mobile.model.CollectionSeasonListResponse toSeasonsDto(
      java.util.List<SportingViews.CollectionSeasonView> source) {
    return new com.blockout.backend.generated.mobile.model.CollectionSeasonListResponse(
        source.stream().map(this::toDto).toList());
  }

  /**
   * Wraps the selected sources without changing their evidence.
   *
   * @param source authorized source views
   * @return the generated collection envelope
   */
  default com.blockout.backend.generated.mobile.model.SourceBindingListResponse toSourcesDto(
      java.util.List<CollectionState.SourceCatalog> source) {
    return new com.blockout.backend.generated.mobile.model.SourceBindingListResponse(
        source.stream().map(this::toDto).toList());
  }

  /**
   * Projects intent and confirmed execution without inventing freshness.
   *
   * @param source application control projection
   * @return generated operator response with required absent evidence represented by null
   */
  @BeanMapping(nullValueCheckStrategy = NullValueCheckStrategy.ON_IMPLICIT_CONVERSION)
  @Mapping(target = ".", source = "control")
  @Mapping(target = "pendingRequestId", source = "control.requestId")
  @Mapping(target = "additionalProperties", ignore = true)
  com.blockout.backend.generated.mobile.model.CollectionControlResponse toDto(
      CollectionState.ControlView source);

  /**
   * Projects one retained control cycle, including explicit or inferred interruption.
   *
   * @param source retained current cycle
   * @return summary with the terminal time when known
   */
  @Mapping(target = "additionalProperties", ignore = true)
  com.blockout.backend.generated.mobile.model.CollectionCycleSummaryResponse toSummary(
      CollectionState.Cycle source);

  /**
   * Carries qualified source-entry evidence to its application owner.
   *
   * @param source strict generated discovery proposal
   * @return immutable application command
   */
  ObserveCollectionSource.Proposal toCommand(ObserveSeasonSourceInternalRequest source);

  /**
   * Returns existing owner identities without claiming activation.
   *
   * @param source resolved canonical season and binding
   * @return generated discovery acknowledgement
   */
  @Mapping(target = "additionalProperties", ignore = true)
  SeasonSourceInternalResponse toDto(ObserveCollectionSource.Resolved source);

  /**
   * Projects preparation state from its canonical sporting owner.
   *
   * @param source season preparation view
   * @return current lifecycle
   */
  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(target = "state", source = "collectionState")
  CollectionSeasonResponse toDto(SportingViews.CollectionSeasonView source);

  /**
   * Projects source evidence, preserving every required nullable property.
   *
   * @param view current binding with independent catalogue evidence
   * @return catalogue response preserving the legacy binding fields
   */
  @BeanMapping(nullValueCheckStrategy = NullValueCheckStrategy.ON_IMPLICIT_CONVERSION)
  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(target = ".", source = "source")
  @Mapping(target = "label", expression = "java(view.source().label())")
  @Mapping(target = "validation", source = "source.validationState")
  SourceBindingResponse toDto(CollectionState.SourceCatalog view);

  /** Includes the accepted catalogue while preserving the binding's required nullable fields. */
  default SourceCatalogueResponse toDto(CollectionState.SourceCatalogue view) {
    return toCatalogueDto(toDto(view.binding()), view.entries());
  }

  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(target = ".", source = "binding")
  @Mapping(target = ".", source = "entries")
  SourceCatalogueResponse toCatalogueDto(
      SourceBindingResponse binding, SportingViews.SourceCatalogueEntries entries);

  @Mapping(target = "additionalProperties", ignore = true)
  SourceCataloguePackResponse toDto(SportingViews.CataloguePack source);

  @Mapping(target = "additionalProperties", ignore = true)
  SourceCataloguePoolResponse toDto(SportingViews.CataloguePool source);

  @Mapping(target = "additionalProperties", ignore = true)
  SourceCataloguePhaseResponse toDto(SportingViews.CataloguePhase source);

  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(target = "observedAt", source = "lastReadAt")
  @Mapping(target = "lastCompleteAt", source = "lastCompleteReadAt")
  @Mapping(target = "reason", source = "evidence", qualifiedByName = "factualReason")
  SourceCatalogReadResponse toDto(CollectionState.CatalogRead view);

  /**
   * Converts terminal evidence at the generated ingestion boundary.
   *
   * @param source validated transport input
   * @return application evidence without transport DTO ownership
   */
  CollectionState.SourceValidation toCommand(SubmitSourceValidationInternalRequest source);

  /**
   * Acknowledges the current accepted qualification with its resulting collector revision.
   *
   * @param source accepted source
   * @return minimal ingestion acknowledgement
   */
  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(target = "sourceBindingId", source = "id")
  @Mapping(target = "state", source = "validationState")
  SourceValidationInternalResponse toValidationDto(CollectionState.Source source);

  /**
   * Converts independently reported phase evidence to the application command.
   *
   * @param source validated result submission
   * @return independent application evidence
   */
  RecordCollectionResult toCommand(RecordCollectionResultInternalRequest source);

  CollectionOutcomeEnum toOutcome(
      com.blockout.backend.generated.mobile.model.CollectionOutcomeEnum source);

  CollectionStageEnum toStage(
      com.blockout.backend.generated.mobile.model.CollectionStageEnum source);

  @Mapping(target = "additionalProperties", ignore = true)
  CollectionResultPageResponse toDto(CollectionState.ResultPage source);

  @Mapping(target = "additionalProperties", ignore = true)
  CollectionResultSourceResponse toDto(CollectionState.ResultSource source);

  @Mapping(target = "additionalProperties", ignore = true)
  CollectionResultSummaryResponse toDto(CollectionState.ResultSummary source);

  /**
   * Keeps required nullable timestamps present in the operational response.
   *
   * @param source stable scope evidence
   * @return safe operational view without raw provider data
   */
  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(target = ".", source = "result")
  @Mapping(target = "scopeLabel", defaultValue = "Périmètre inconnu")
  @Mapping(target = "reason", source = "result", qualifiedByName = "factualReason")
  @Mapping(
      target = "lastSuccessAt",
      source = "result.lastSuccessAt",
      nullValueCheckStrategy = NullValueCheckStrategy.ON_IMPLICIT_CONVERSION)
  CollectionResultResponse toDto(CollectionState.ResultRow source);

  /** Retained collector reasons may consist of a bare result code or an exception class. */
  @Named("factualReason")
  default String factualReason(CollectionResult result) {
    String text = Objects.toString(result.reason(), "").strip();
    if (text.isEmpty()
        || text.equals(Objects.toString(result.reasonType(), ""))
        || text.matches("urn:blockout:[a-z0-9:-]+")
        || text.matches("[a-zA-Z0-9_$]+(?:Exception|Error)")
        || Arrays.stream(CollectionOutcomeEnum.values())
            .anyMatch(outcome -> text.equals(outcome.getValue()))
        || Arrays.stream(ObservationOutcomeEnum.values())
            .anyMatch(outcome -> text.equals(outcome.getValue()))) {
      return null;
    }
    return text;
  }

  /**
   * Retains the conditional admission purpose.
   *
   * @param source validated wire admission
   * @return application command retaining its conditional purpose
   */
  CollectionState.StartCycle toCommand(StartCollectionCycleInternalRequest source);

  /**
   * Preserves explicit absence before registration.
   *
   * @param source current environment registration
   * @return required explicit null before first registration
   */
  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(
      target = "incarnationId",
      source = "incarnationId",
      nullValueCheckStrategy = NullValueCheckStrategy.ON_IMPLICIT_CONVERSION)
  CollectorRuntimeInternalResponse toDto(CollectionState.Runtime source);

  /**
   * Exposes only the admitted purpose.
   *
   * @param source current retained cycle
   * @return generated admitted context with purpose-specific omissions
   */
  @Mapping(target = "additionalProperties", ignore = true)
  CollectionCycleInternalResponse toDto(CollectionState.Cycle source);

  /**
   * Projects the exact validation expectation.
   *
   * @param source exact candidate snapshot
   * @return source expectation without a collection mode
   */
  @Mapping(target = "additionalProperties", ignore = true)
  SourceValidationWorkInternalResponse toDto(CollectionState.Candidate source);

  /**
   * Projects current work without claiming it.
   *
   * @param source current scheduling context
   * @return generated current controls and validation requests
   */
  @Mapping(target = "additionalProperties", ignore = true)
  CollectionWorkInternalResponse toDto(CollectionState.Work source);

  /**
   * Projects one independent scheduling control.
   *
   * @param source current independent family
   * @return generated scheduling projection
   */
  @Mapping(target = "additionalProperties", ignore = true)
  CollectionControlInternalResponse toDto(CollectionState.ControlWork source);

  /**
   * Preserves bounded page order and current locality.
   *
   * @param source bounded snapshot page
   * @return generated page retaining current locality enrichment
   */
  @Mapping(target = "additionalProperties", ignore = true)
  CollectionTargetPageInternalResponse toDto(CollectionState.TargetPage source);

  /**
   * Adds permitted locality only to a geocoding target.
   *
   * @param source frozen context and current permitted locality
   * @return generated target with an explicit nullable municipality only for geocoding
   */
  @Mapping(target = ".", source = "target")
  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(target = "municipality", source = "source", qualifiedByName = "municipality")
  @Mapping(
      target = "pointsFollowUp",
      expression = "java(source.target().pointsFollowUp() ? Boolean.TRUE : null)")
  CollectionTargetInternalResponse toDto(CollectionState.ServedTarget source);

  /**
   * Separates required geocoding null from non-geocoding omission.
   *
   * @param source selected target
   * @return required current municipal value for geocoding, otherwise an omitted field
   */
  @Named("municipality")
  default JsonNullable<String> municipality(CollectionState.ServedTarget source) {
    return source.target().kind() == CollectionTargetKindEnum.GEOCODING
        ? JsonNullable.of(source.municipality())
        : JsonNullable.undefined();
  }

  FfvbSelection toCommand(ReserveFfvbInternalRequest source);

  FfvbDispatch.Report toCommand(ReportFfvbOutcomeInternalRequest source);

  @Mapping(target = "additionalProperties", ignore = true)
  FfvbDemandInternalResponse toDto(ReadFfvbDemand.Evaluation evaluation);

  @Mapping(target = "additionalProperties", ignore = true)
  FfvbAccessInternalResponse toDto(FfvbAccess.Status status);

  @Mapping(target = "additionalProperties", ignore = true)
  FfvbControlInternalResponse toDto(ReadFfvbDemand.Group group);

  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(target = "alternativeUrl", source = "target.aliasUrl")
  FfvbNeedInternalResponse toDto(FfvbCollectionPolicy.Demand demand);

  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(target = "intervalMinutes", expression = "java(deadline.intervalMinutes())")
  @Mapping(target = "active", expression = "java(deadline.active())")
  FfvbDeadlineInternalResponse toDto(FfvbDeadline deadline);

  @Mapping(target = "additionalProperties", ignore = true)
  FfvbReservationInternalResponse toDto(FfvbDispatch.Reservation reservation);

  @Mapping(target = "additionalProperties", ignore = true)
  FfvbGrantInternalResponse toDto(FfvbRoleGrants.Grant grant);

  default CollectionTargetInternalResponse toFfvbTarget(CollectionState.Target target) {
    return toDto(new CollectionState.ServedTarget(target, null, null, null, null));
  }
}
