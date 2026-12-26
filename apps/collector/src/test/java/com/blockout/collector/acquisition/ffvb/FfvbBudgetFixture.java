package com.blockout.collector.acquisition.ffvb;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.Access;
import com.blockout.collector.acquisition.application.CollectionBackend.Reservation;
import com.blockout.collector.acquisition.application.CollectionBackend.ReserveExchange;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient.Attempt;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.ExchangePurposeEnum;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Controlled peers grant each synthetic hop immediately, with no delay between test requests. */
public final class FfvbBudgetFixture extends FfvbRequestBudget {
  private final CollectionBackend backend;
  private final ReserveExchange request =
      new ReserveExchange(
          UUID.randomUUID(),
          CollectionProviderEnum.FFVB,
          ExchangePurposeEnum.DIRECTORY,
          null,
          null,
          null,
          null,
          null,
          null);
  private final Access access = new Access(0, 0, 0, false, false, null, null, null, List.of());
  private boolean suspended;

  public FfvbBudgetFixture(Clock clock, MeterRegistry meters, CollectionBackend backend) {
    super(clock, meters, null);
    this.backend = backend;
    when(backend.reserve(any())).thenAnswer(_ -> new Reservation(UUID.randomUUID(), List.of()));
  }

  public static FfvbRequestBudget budget(MeterRegistry meters) {
    return budget(Clock.systemUTC(), meters);
  }

  public static FfvbRequestBudget budget(Clock clock, MeterRegistry meters) {
    return new FfvbBudgetFixture(clock, meters, mock(CollectionBackend.class));
  }

  @Override
  public ProviderResponse read(Attempt attempt, int maxRedirects) {
    if (suspended) {
      throw refused();
    }
    AtomicReference<ProviderResponse> response = new AtomicReference<>();
    FfvbExchange redirect = null;
    do {
      Turn turn = reserve(backend, access, request, redirect, UUID.randomUUID());
      turn.run(
          current -> {
            try {
              response.set(super.read(attempt, maxRedirects));
            } finally {
              suspended = current.suspended();
            }
          });
      redirect = turn.redirect();
    } while (redirect != null);
    return response.get();
  }
}
