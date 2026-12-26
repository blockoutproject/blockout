package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.Access;
import com.blockout.collector.acquisition.application.CollectionBackend.Reservation;
import com.blockout.collector.acquisition.application.CollectionBackend.ReserveExchange;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.ExchangeHoldEnum;
import com.blockout.collector.generated.ingestion.model.ExchangeOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.ExchangePurposeEnum;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("FFVB physical exchanges under backend authority")
class FfvbRequestBudgetTest {
  private static final Instant NOW = Instant.parse("2026-10-24T16:00:00Z");
  private final CollectionBackend backend = mock(CollectionBackend.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final FfvbRequestBudget budget =
      new FfvbRequestBudget(Clock.fixed(NOW, ZoneOffset.UTC), meters, null);
  private final Access access = new Access(14000, 4, 0, false, false, null, null, null, List.of());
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

  @Test
  @DisplayName(
      "An unconfirmed reservation cannot start a send or release somebody else's reservation")
  void refusesUncertainGrant() {
    budget.observe(access, NOW);
    when(backend.reserve(request)).thenThrow(new IllegalStateException());
    assertThatThrownBy(() -> budget.reserve(backend, access, request, null, UUID.randomUUID()))
        .isInstanceOf(IllegalStateException.class);
    verify(backend, never()).report(any());
    assertThat(
            meters
                .get("collection.ffvb.access.suspended")
                .tag("reason", "reserved")
                .gauge()
                .value())
        .isNaN();
    assertThat(meters.get("collection.ffvb.access.next.start.time").gauge().value()).isNaN();
    assertThatThrownBy(() -> budget.beforeStart(() -> {})).isInstanceOf(PermitUnavailable.class);
  }

  @Test
  @DisplayName("A proven non-send preserves the fifth turn across unrelated work")
  void reportsNonSend() {
    Reservation reservation = new Reservation(UUID.randomUUID(), List.of());
    when(backend.reserve(request)).thenReturn(reservation);
    FfvbRequestBudget.Turn turn = budget.reserve(backend, access, request, null, UUID.randomUUID());
    turn.run(current -> assertThat(current.reservation()).isEqualTo(reservation));
    assertThatThrownBy(() -> turn.run(_ -> fail("a spent grant cannot be reused")))
        .isInstanceOf(PermitUnavailable.class);
    verify(backend)
        .report(
            argThat(
                r ->
                    r.reservationId().equals(reservation.reservationId())
                        && r.startedAt() == null
                        && r.outcome() == ExchangeOutcomeEnum.NOT_SENT));
  }

  @Test
  @DisplayName("A future access time dominates any idle credit and a blocked provider has no slot")
  void respectsSharedAccess() {
    Access later =
        new Access(14000, 0, 0, false, false, NOW.plusSeconds(18), null, null, List.of());
    assertThat(budget.delay(later)).isEqualTo(Duration.ofSeconds(18));
    Access held =
        new Access(14000, 0, 0, false, false, null, ExchangeHoldEnum.REVIEW, null, List.of());
    assertThatThrownBy(() -> budget.reserve(backend, held, request, null, UUID.randomUUID()))
        .isInstanceOf(PermitUnavailable.class);
    verifyNoInteractions(backend);
  }
}
