package com.blockout.collector.acquisition.infrastructure.backend;

import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.SportingBackend;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.generated.ingestion.api.SportingApi;
import jakarta.validation.Validator;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Generated sporting operations with native OAuth, response validation and no write replay. */
@Component
@RequiredArgsConstructor
public class SportingObservationClient implements SportingBackend {
  private final SportingApi api;
  private final SportingObservationMapper mapper;
  private final Validator validator;

  /** Check required response fields before mapping can turn a missing count into zero. */
  private <T> T confirmed(Supplier<T> request) {
    T reply = BackendExchange.once(request);
    if (reply == null || !validator.validate(reply).isEmpty()) {
      throw new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null);
    }
    return reply;
  }

  /** {@inheritDoc} */
  @Override
  public SportingObservation.CatalogOutcome catalog(
      UUID id, SportingObservation.Context context, SportingObservation.Catalog observation) {
    return mapper.toView(
        confirmed(() -> api.observeSportingCatalog(id, mapper.toDto(context, observation))));
  }

  /** {@inheritDoc} */
  @Override
  public SportingObservation.CalendarOutcome calendar(
      UUID id, SportingObservation.Context context, SportingObservation.Calendar observation) {
    return mapper.toView(
        confirmed(() -> api.observePoolCalendar(id, mapper.toDto(context, observation))));
  }

  /** {@inheritDoc} */
  @Override
  public SportingObservation.Outcome detail(
      UUID id, SportingObservation.Context context, SportingObservation.Facts observation) {
    return mapper.toView(
        confirmed(() -> api.observeMatchDetail(id, mapper.toDto(context, observation))));
  }

  /** {@inheritDoc} */
  @Override
  public SportingObservation.Outcome standings(
      UUID id, SportingObservation.Context context, SportingObservation.Standings observation) {
    return mapper.toView(
        confirmed(() -> api.observePoolStandings(id, mapper.toDto(context, observation))));
  }

  /** {@inheritDoc} */
  @Override
  public SportingObservation.Outcome club(
      UUID id, SportingObservation.Context context, SportingObservation.Club observation) {
    return mapper.toView(
        confirmed(() -> api.observeClubDetails(id, mapper.toDto(context, observation))));
  }

  /** {@inheritDoc} */
  @Override
  public SportingObservation.Outcome locality(
      UUID id, SportingObservation.Context context, SportingObservation.Locality observation) {
    return mapper.toView(
        confirmed(() -> api.observeClubLocality(id, mapper.toDto(context, observation))));
  }
}
