package com.blockout.backend.collection.api;

import com.blockout.backend.collection.application.service.CollectionExchanges;
import com.blockout.backend.collection.application.service.CollectionFacts;
import com.blockout.backend.generated.ingestion.api.CollectionExchangesApi;
import com.blockout.backend.generated.ingestion.model.CollectionAccessInternalResponse;
import com.blockout.backend.generated.ingestion.model.CollectionFactsInternalResponse;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionReservationInternalResponse;
import com.blockout.backend.generated.ingestion.model.ReportCollectionExchangeInternalRequest;
import com.blockout.backend.generated.ingestion.model.ReserveCollectionExchangeInternalRequest;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** The collector reads facts first. Only the exact confirmed reservation authorizes a send. */
@RestController
@RequiredArgsConstructor
public class CollectionExchangeController implements CollectionExchangesApi {
  private final CollectionFacts facts;
  private final CollectionExchanges exchanges;
  private final CollectionApiMapper mapper;

  @Override
  public ResponseEntity<CollectionAccessInternalResponse> getCollectionAccess(
      UUID incarnationId, CollectionProviderEnum provider) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapper.toDto(exchanges.access(incarnationId, provider)));
  }

  @Override
  public ResponseEntity<CollectionFactsInternalResponse> getCollectionFacts(
      UUID incarnationId,
      UUID controlId,
      Long revision,
      OffsetDateTime readFrom,
      OffsetDateTime readThrough,
      OffsetDateTime missingPointsAfter,
      OffsetDateTime missingPointsThrough,
      UUID afterId) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(
            mapper.toDto(
                facts.page(
                    incarnationId,
                    controlId,
                    revision,
                    afterId,
                    readFrom.toInstant(),
                    readThrough.toInstant(),
                    missingPointsAfter.toInstant(),
                    missingPointsThrough.toInstant())));
  }

  @Override
  public ResponseEntity<CollectionReservationInternalResponse> reserveCollectionExchange(
      ReserveCollectionExchangeInternalRequest request) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapper.toDto(exchanges.reserve(mapper.toCommand(request))));
  }

  @Override
  public ResponseEntity<Void> reportCollectionExchange(
      ReportCollectionExchangeInternalRequest request) {
    exchanges.report(
        request.getIncarnationId(),
        request.getProvider(),
        mapper.toReport(request),
        request.getRedirected(),
        request.getUnusedOptionalScopes());
    return ResponseEntity.noContent().build();
  }
}
