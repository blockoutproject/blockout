package com.blockout.backend.collection.api;

import com.blockout.backend.collection.application.service.FfvbDispatch;
import com.blockout.backend.collection.application.service.ReadFfvbDemand;
import com.blockout.backend.generated.ingestion.api.FfvbDispatchApi;
import com.blockout.backend.generated.ingestion.model.FfvbDemandInternalResponse;
import com.blockout.backend.generated.ingestion.model.FfvbReservationInternalResponse;
import com.blockout.backend.generated.ingestion.model.ReportFfvbOutcomeInternalRequest;
import com.blockout.backend.generated.ingestion.model.ReserveFfvbInternalRequest;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class FfvbDispatchController implements FfvbDispatchApi {
  private final ReadFfvbDemand demand;
  private final FfvbDispatch dispatch;
  private final CollectionApiMapper mapper;

  @Override
  public ResponseEntity<FfvbDemandInternalResponse> getFfvbDemand(UUID incarnationId) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapper.toDto(demand.evaluate(incarnationId)));
  }

  @Override
  public ResponseEntity<FfvbReservationInternalResponse> reserveFfvbRequest(
      ReserveFfvbInternalRequest request) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapper.toDto(dispatch.reserve(mapper.toCommand(request))));
  }

  @Override
  public ResponseEntity<Void> reportFfvbOutcome(ReportFfvbOutcomeInternalRequest request) {
    dispatch.report(mapper.toCommand(request));
    return ResponseEntity.noContent().build();
  }
}
