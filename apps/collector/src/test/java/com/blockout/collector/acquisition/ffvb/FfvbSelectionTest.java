package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Group;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Need;
import com.blockout.collector.acquisition.ffvb.FfvbSourceDiscovery.Traversal;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("FFVB next start with a pending export")
class FfvbSelectionTest {
  private static final Instant NOW = Instant.parse("2026-10-24T16:00:00Z");
  private final FfvbSelection selector = new FfvbSelection();
  private final FfvbRead active = visit("a", FfvbRead.Role.ACTIVE, 4, 8);
  private final FfvbRead background = visit("b", FfvbRead.Role.MONITORING, 60, 30);

  @Test
  @DisplayName("A menu must not fetch a page again while its CSV is pending")
  void defersOnlyTheDuplicate() {
    // Given
    FfvbRead menu = visit("menu", FfvbRead.Role.DISCOVERY, 360, 90);
    menu.traversal = mock(Traversal.class);
    when(menu.traversal.url()).thenReturn(FfvbPage.complete(URI.create(active.group.reference())));
    active.supplement = () -> {};

    // When / Then
    assertThat(selector.next(List.of(active, menu, background), NOW, 4)).isSameAs(background);
    assertThat(selector.next(List.of(active, menu), NOW, 4)).isSameAs(active);
    assertThat(selector.next(List.of(menu, background), NOW, 4)).isSameAs(menu);
  }

  @Test
  @DisplayName("A pending CSV loses the urgency of an active neighbor served by the shared GET")
  void keepsOnlyPendingUrgency() {
    // Given
    Need served = active.group.needs().getFirst();
    Need pending = background.group.needs().getFirst();
    FfvbRead page =
        new FfvbRead(
            active.control,
            new Group(background.key(), List.of(), List.of(served, pending), Set.of()));

    // When
    page.supplement =
        new FfvbPassage.PendingExport(
            Set.of(new FfvbRead.Key(pending.target())), () -> {}, () -> {});

    // Then
    assertThat(page.priority(NOW, true)).isEqualTo(background.priority(NOW, true));
    assertThat(page.priority(NOW, false)).isEqualTo(background.priority(NOW, false));
  }

  @Test
  @DisplayName("The export after a fourth active GET yields to the oldest background need")
  void yieldsBeforeExport() {
    active.previous = UUID.randomUUID();
    List<FfvbRead> choices = List.of(active, background);
    assertThat(selector.next(choices, NOW, 4)).isSameAs(background);
    assertThat(selector.next(choices, NOW, 5)).isSameAs(active);
    assertThat(selector.next(List.of(active), NOW, 4)).isSameAs(active);
  }

  @Test
  @DisplayName("One failed page waits one, five then fifteen minutes without blocking a neighbor")
  void isolatesFailures() {
    List<FfvbRead> choices = List.of(active, background);
    Instant at = NOW;
    for (int wait : List.of(1, 5, 15, 15)) {
      selector.failed(active.key(), at);
      at = at.plus(Duration.ofMinutes(wait));
      assertThat(selector.next(choices, at.minusMillis(1), 5)).isSameAs(background);
      assertThat(selector.next(choices, at, 5)).isSameAs(active);
    }
    selector.accepted(active.key());
    selector.failed(active.key(), at);
    assertThat(selector.next(choices, at.plusSeconds(60), 5)).isSameAs(active);
  }

  @Test
  @DisplayName("An idle poll wakes for a due retry only if that page is still needed")
  void wakesForRetry() {
    // Given
    selector.failed(active.key(), NOW);
    Instant poll = NOW.plusSeconds(74);

    // When / Then
    assertThat(selector.wake(List.of(active), NOW, poll)).isEqualTo(NOW.plusSeconds(60));
    assertThat(selector.wake(List.of(background), NOW, poll)).isEqualTo(poll);
    assertThat(selector.wake(List.of(active), NOW, NOW.plusSeconds(14)))
        .isEqualTo(NOW.plusSeconds(14));
  }

  private static FfvbRead visit(String link, FfvbRead.Role type, int minutes, int overdue) {
    Target target =
        Target.builder().kind(CollectionTargetKindEnum.CALENDAR).scopeId(UUID.randomUUID()).build();
    Need need =
        new Need(target, NOW.minusSeconds(60L * overdue), Duration.ofMinutes(minutes), type, false);
    return new FfvbRead(UUID.randomUUID(), new Group(link, List.of(), List.of(need), Set.of()));
  }
}
