package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectionBackend.ScopeFailure;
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
  private final FfvbSelection selector = new FfvbSelection(List.of());
  private final FfvbRead active = visit("a", FfvbRead.Role.ACTIVE, 4, 8);
  private final FfvbRead background = visit("b", FfvbRead.Role.MONITORING, 60, 30);

  @Test
  @DisplayName("A menu must not fetch a page again while its CSV is pending")
  void defersOnlyTheDuplicate() {
    // Given
    FfvbRead menu = visit("menu", FfvbRead.Role.DISCOVERY, 360, 90);
    menu.traversal = mock(Traversal.class);
    when(menu.traversal.url()).thenReturn(FfvbPage.complete(URI.create(active.group.reference())));
    active.supplement = export(active.group.needs().getFirst().target());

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
            new Group(
                background.group.reference(), List.of(), List.of(served, pending), Set.of(), null));

    // When
    page.supplement = export(pending.target());

    // Then
    assertThat(page.priority(NOW, true)).isEqualTo(background.priority(NOW, true));
    assertThat(page.priority(NOW, false)).isEqualTo(background.priority(NOW, false));
  }

  @Test
  @DisplayName("An admitted calendar outliving its points window still gets a background export")
  void keepsOutstandingCalendar() {
    // Given
    Need due = active.group.needs().getFirst();
    Target calendar = due.target();
    Target table = calendar.toBuilder().kind(CollectionTargetKindEnum.STANDINGS).build();
    Need served = new Need(table, due.due(), due.period(), due.role(), false);
    FfvbRead page =
        new FfvbRead(active.control, new Group("page", List.of(), List.of(served), Set.of(), null));
    page.periodicGetStartedAt = NOW.minusSeconds(14);
    page.supplement = export(calendar);
    FfvbRead menu = visit("menu", FfvbRead.Role.DISCOVERY, 360, 90);
    menu.traversal = mock(Traversal.class);
    when(menu.traversal.url()).thenReturn(FfvbPage.complete(URI.create(page.group.reference())));

    // When / Then
    assertThat(selector.next(List.of(page, active), NOW, 3)).isSameAs(active);
    assertThat(selector.next(List.of(page, active, menu), NOW, 4)).isSameAs(page);
    assertThat(selector.next(List.of(page, background), NOW, 4)).isSameAs(background);
    assertThat(page.priority(NOW.plusSeconds(28), true).due()).isEqualTo(page.periodicGetStartedAt);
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
    int failures = 0;
    for (int wait : List.of(1, 5, 15, 15)) {
      FfvbSelection replacement =
          new FfvbSelection(List.of(new ScopeFailure(active.scopeKey(), ++failures, NOW)));
      Instant eligible = NOW.plus(Duration.ofMinutes(wait));
      assertThat(replacement.next(choices, eligible.minusMillis(1), 5)).isSameAs(background);
      assertThat(replacement.next(choices, eligible, 5)).isSameAs(active);
    }
  }

  @Test
  @DisplayName("An idle poll wakes for a due retry only if that page is still needed")
  void wakesForRetry() {
    // Given
    FfvbSelection replacement =
        new FfvbSelection(List.of(new ScopeFailure(active.scopeKey(), 1, NOW)));
    Instant poll = NOW.plusSeconds(74);

    // When / Then
    assertThat(replacement.wake(List.of(active), NOW, poll)).isEqualTo(NOW.plusSeconds(60));
    assertThat(replacement.wake(List.of(background), NOW, poll)).isEqualTo(poll);
    assertThat(replacement.wake(List.of(active), NOW, NOW.plusSeconds(14)))
        .isEqualTo(NOW.plusSeconds(14));
  }

  private static FfvbPassage.PendingExport export(Target calendar) {
    return new FfvbPassage.PendingExport(Set.of(new FfvbRead.Key(calendar)), () -> {}, () -> {});
  }

  private static FfvbRead visit(String link, FfvbRead.Role type, int minutes, int overdue) {
    Target target =
        Target.builder().kind(CollectionTargetKindEnum.CALENDAR).scopeId(UUID.randomUUID()).build();
    Need need =
        new Need(target, NOW.minusSeconds(60L * overdue), Duration.ofMinutes(minutes), type, false);
    return new FfvbRead(
        UUID.randomUUID(), new Group(link, List.of(), List.of(need), Set.of(), null));
  }
}
