package com.blockout.backend.sporting.api;

import com.blockout.backend.generated.ingestion.api.SportingApi;
import com.blockout.backend.generated.ingestion.model.CalendarObservationInternalRequest;
import com.blockout.backend.generated.ingestion.model.CalendarOutcomeInternalResponse;
import com.blockout.backend.generated.ingestion.model.CatalogObservationInternalRequest;
import com.blockout.backend.generated.ingestion.model.CatalogOutcomeInternalResponse;
import com.blockout.backend.generated.ingestion.model.ClubDetailsInternalRequest;
import com.blockout.backend.generated.ingestion.model.ClubLocalityObservationInternalRequest;
import com.blockout.backend.generated.ingestion.model.MatchDetailObservationInternalRequest;
import com.blockout.backend.generated.ingestion.model.ObservationOutcomeInternalResponse;
import com.blockout.backend.generated.ingestion.model.StandingsObservationInternalRequest;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.SportingPresentation.Image;
import com.blockout.backend.sporting.ingestion.AcceptCalendar;
import com.blockout.backend.sporting.ingestion.SportingIngestion;
import com.blockout.backend.sporting.ingestion.SportingIngestion.SourceTarget;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Generated ingestion routes delegating to fenced owner acceptance transactions. */
@RestController
@RequiredArgsConstructor
public class SportingIngestionController implements SportingApi {
  private final SportingIngestion ingestion;
  private final AcceptCalendar calendars;
  private final SportingObservationMapper mapper;
  private final SportingObservationValidator validator;
  private final SportingPresentationValidator imageParts;
  private final SportingPresentationMapper presentationMapper;

  /** {@inheritDoc} */
  @Override
  public ResponseEntity<ObservationOutcomeInternalResponse> observeClubDetails(
      UUID clubId, ClubDetailsInternalRequest request) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapper.toDto(ingestion.club(clubId, presentationMapper.toObservation(request))));
  }

  /** {@inheritDoc} */
  @Override
  public ResponseEntity<ObservationOutcomeInternalResponse> observeClubLocality(
      UUID clubId, ClubLocalityObservationInternalRequest request) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapper.toDto(ingestion.locality(clubId, presentationMapper.toObservation(request))));
  }

  /** {@inheritDoc} */
  @Override
  public ResponseEntity<ObservationOutcomeInternalResponse> observeMatchDetail(
      UUID matchId, MatchDetailObservationInternalRequest request) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapper.toDto(ingestion.detail(mapper.toObservation(matchId, request))));
  }

  /** {@inheritDoc} */
  @Override
  public ResponseEntity<CalendarOutcomeInternalResponse> observePoolCalendar(
      UUID poolId, CalendarObservationInternalRequest request) {
    validator.calendar(request);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapper.toDto(calendars.accept(poolId, mapper.toObservation(request))));
  }

  /** {@inheritDoc} */
  @Override
  public ResponseEntity<ObservationOutcomeInternalResponse> observePoolStandings(
      UUID poolId, StandingsObservationInternalRequest request) {
    validator.standings(request);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapper.toDto(ingestion.standings(poolId, mapper.toObservation(request))));
  }

  /** {@inheritDoc} */
  @Override
  public ResponseEntity<ObservationOutcomeInternalResponse> observeProfessionalTeamLogo(
      UUID teamId,
      UUID cycleId,
      Long readOrdinal,
      OffsetDateTime observedAt,
      Resource body,
      OffsetDateTime providerPublishedAt) {
    MatchObservation.Context context =
        mapper.toContext(cycleId, readOrdinal, observedAt, providerPublishedAt);
    SourceTarget source = ingestion.requireSource(teamId, context);
    Image validated = imageParts.validateImage(body);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapper.toDto(ingestion.acceptSource(source, validated)));
  }

  /** {@inheritDoc} */
  @Override
  public ResponseEntity<CatalogOutcomeInternalResponse> observeSportingCatalog(
      UUID sourceBindingId, CatalogObservationInternalRequest request) {
    validator.catalog(request);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapper.toDto(ingestion.catalog(sourceBindingId, mapper.toObservation(request))));
  }
}
