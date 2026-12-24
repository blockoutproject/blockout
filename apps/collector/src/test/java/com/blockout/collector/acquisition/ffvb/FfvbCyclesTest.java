package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectPassage;
import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.ControlWork;
import com.blockout.collector.acquisition.application.CollectionBackend.Cycle;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectionBackend.TargetPage;
import com.blockout.collector.acquisition.application.CollectorLifecycle;
import com.blockout.collector.acquisition.application.CollectorLifecycle.AdmittedCycle;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("FFVB frozen publication groups")
class FfvbCyclesTest {
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("A manual passage waits only for its own menu before grouping the remaining pools")
  void groupsAcrossPages(boolean complete) {
    // Given
    CollectorLifecycle lifecycle = mock(CollectorLifecycle.class);
    CollectionBackend backend = mock(CollectionBackend.class);
    FfvbCycles cycles =
        new FfvbCycles(lifecycle, backend, mock(CollectPassage.class), Clock.systemUTC());
    ControlWork control =
        new ControlWork(
            UUID.randomUUID(),
            CollectionFamilyEnum.FFVB,
            UUID.randomUUID(),
            1,
            true,
            null,
            UUID.randomUUID(),
            CollectionModeEnum.MANUAL,
            null,
            null);
    AdmittedCycle admitted = mock(AdmittedCycle.class);
    Cycle cycle =
        new Cycle(
            UUID.randomUUID(),
            UUID.randomUUID(),
            control.id(),
            null,
            1,
            CollectionModeEnum.MANUAL,
            null,
            null);
    when(admitted.getCycle()).thenReturn(cycle);
    when(lifecycle.begin(control.id(), null, 1, control.requestId(), null)).thenReturn(admitted);
    UUID firstPool = UUID.randomUUID();
    Target first =
        Target.builder()
            .scopeId(firstPool)
            .poolId(firstPool)
            .sourceBindingId(UUID.randomUUID())
            .url(URI.create("https://source.example.invalid/schedule"))
            .kind(CollectionTargetKindEnum.CALENDAR)
            .build();
    Target table = first.toBuilder().kind(CollectionTargetKindEnum.STANDINGS).build();
    UUID otherPool = UUID.randomUUID();
    Target other = first.toBuilder().scopeId(otherPool).poolId(otherPool).build();
    Target unrelated =
        first.toBuilder().sourceBindingId(UUID.randomUUID()).scopeId(UUID.randomUUID()).build();
    Target menu =
        first.toBuilder()
            .scopeId(first.sourceBindingId())
            .kind(CollectionTargetKindEnum.DISCOVERY)
            .url(URI.create("https://example.org/menu"))
            .build();
    when(backend.targets(cycle.id(), 0))
        .thenReturn(new TargetPage(List.of(first, unrelated), 0, true));
    when(backend.targets(cycle.id(), 1))
        .thenReturn(new TargetPage(List.of(table, other, menu), 1, false));

    // When
    List<FfvbRead> visits = cycles.frozen(control, Instant.EPOCH);

    // Then
    assertThat(visits).hasSize(2);
    FfvbRead discovery =
        visits.stream()
            .filter(read -> read.group.needs().getFirst().target() == menu)
            .findFirst()
            .orElseThrow();
    assertThat(visits)
        .flatExtracting(read -> read.group.needs())
        .extracting(FfvbSchedule.Need::target)
        .containsExactlyInAnyOrder(menu, unrelated);
    List<FfvbRead> released =
        cycles.afterMenu(discovery, cycle.id(), complete ? Set.of(first.scopeId()) : null);
    assertThat(released).hasSize(1);
    FfvbSchedule.Group page = released.getFirst().group;
    assertThat(page.needs())
        .extracting(FfvbSchedule.Need::target)
        .containsExactlyElementsOf(complete ? List.of(first, table) : List.of(first, table, other));
    assertThat(page.roles())
        .hasSize(complete ? 2 : 3)
        .allMatch(role -> first.url().toString().equals(role.reference()) && !role.optional());
  }

  @Test
  @DisplayName("An empty snapshot closes after its admission, never at the earlier polling time")
  void closesAfterAdmission() {
    // Given
    CollectorLifecycle lifecycle = mock(CollectorLifecycle.class);
    CollectionBackend backend = mock(CollectionBackend.class);
    Instant admittedAt = Instant.EPOCH.plusSeconds(5);
    FfvbCycles cycles =
        new FfvbCycles(
            lifecycle,
            backend,
            mock(CollectPassage.class),
            Clock.fixed(admittedAt, ZoneOffset.UTC));
    ControlWork control =
        new ControlWork(
            UUID.randomUUID(),
            CollectionFamilyEnum.CLUB_SHEETS,
            null,
            1,
            true,
            null,
            null,
            null,
            null,
            null);
    AdmittedCycle admitted = mock(AdmittedCycle.class);
    Cycle cycle =
        new Cycle(
            UUID.randomUUID(),
            UUID.randomUUID(),
            control.id(),
            null,
            1,
            CollectionModeEnum.PERIODIC,
            null,
            null);
    when(admitted.getCycle()).thenReturn(cycle);
    when(lifecycle.begin(control.id(), null, 1, null, null)).thenReturn(admitted);
    when(backend.targets(cycle.id(), 0)).thenReturn(new TargetPage(List.of(), 0, false));

    // When / Then
    assertThat(cycles.frozen(control, Instant.EPOCH)).isEmpty();
    org.mockito.Mockito.verify(lifecycle).complete(admitted, admittedAt);
    org.mockito.Mockito.verify(lifecycle).release(cycle.id());
  }
}
