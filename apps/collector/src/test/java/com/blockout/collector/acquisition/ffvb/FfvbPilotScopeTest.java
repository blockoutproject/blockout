package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.blockout.collector.acquisition.application.CollectionBackend.Fact;
import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Role;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Group;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Plan;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Single FFVB qualification")
class FfvbPilotScopeTest {
  private static final Instant NOW = Instant.EPOCH;
  private static final UUID NATIONAL = new UUID(1, 1);
  private static final UUID REGIONAL = new UUID(1, 2);
  private static final UUID DEPARTMENTAL = new UUID(1, 3);
  private static final UUID NEIGHBOUR = new UUID(1, 4);
  private final FfvbPilotScope pilot =
      new FfvbPilotScope(
          Map.of(
              CollectionSourceScopeEnum.NATIONAL, NATIONAL,
              CollectionSourceScopeEnum.REGIONAL, REGIONAL,
              CollectionSourceScopeEnum.DEPARTMENTAL, DEPARTMENTAL));
  private final List<Fact> facts = new ArrayList<>();
  private final Fact national = source(CollectionSourceScopeEnum.NATIONAL, NATIONAL);
  private final Fact regional = source(CollectionSourceScopeEnum.REGIONAL, REGIONAL);
  private final Fact departmental = source(CollectionSourceScopeEnum.DEPARTMENTAL, DEPARTMENTAL);

  @Test
  @DisplayName(
      "Excludes other work and lets an outstanding walk continue before any individual GET")
  void restrictsDiscovery() {
    // Given
    source(CollectionSourceScopeEnum.REGIONAL, NEIGHBOUR);

    // When
    Plan initial = pilot.select(facts, full());
    confirm(national, NATIONAL);
    facts.set(facts.indexOf(regional), regional.toBuilder().committed(true).build());
    Plan next = pilot.select(facts, full());

    // Then
    assertThat(initial.selection())
        .extracting(Role::scopeId)
        .containsExactlyInAnyOrder(
            national.target().scopeId(),
            regional.target().scopeId(),
            departmental.target().scopeId());
    assertThat(next.selection())
        .extracting(Role::scopeId)
        .containsExactly(departmental.target().scopeId());
    assertThat(next.groups())
        .singleElement()
        .satisfies(group -> assertThat(group.roles()).isEqualTo(next.selection()));
  }

  @Test
  @DisplayName("Regroups only the six due roles on individual links with their original priorities")
  void preservesNeeds() {
    // Given
    addPool(national, NEIGHBOUR);
    confirmAll();
    Fact table = role(NATIONAL, CollectionTargetKindEnum.STANDINGS);
    facts.set(facts.indexOf(table), table.toBuilder().doubtSince(NOW.minusSeconds(800)).build());
    Plan full = full();
    assertThat(full.selection()).extracting(Role::reference).contains(table.sharedReference());

    // When
    Plan selected = pilot.select(facts, full);

    // Then
    assertThat(selected.selection()).hasSize(6).noneMatch(Role::optional);
    assertThat(selected.groups())
        .hasSize(3)
        .allSatisfy(
            group -> {
              assertThat(group.roles())
                  .extracting(Role::kind)
                  .containsExactlyInAnyOrder(
                      CollectionTargetKindEnum.CALENDAR, CollectionTargetKindEnum.STANDINGS);
              assertThat(group.roles())
                  .allMatch(role -> role.reference().equals(group.reference()));
              assertThat(group.needs())
                  .allMatch(need -> need.target().url().toString().equals(group.reference()));
            });
    assertThat(selected.needs())
        .containsExactlyElementsOf(
            full.needs().stream()
                .filter(need -> !NEIGHBOUR.equals(need.target().scopeId()))
                .toList());
  }

  @Test
  @DisplayName(
      "A pending export retains its original pair and a new deadline never renews a served page")
  void completesOnce() {
    // Given
    confirmAll();
    Plan pages = pilot.select(facts, full());
    Group pending = pages.groups().getFirst();
    Fact calendar = role(pending.roles().getFirst().scopeId(), CollectionTargetKindEnum.CALENDAR);
    facts.set(facts.indexOf(calendar), calendar.toBuilder().committed(true).build());
    Fact table = role(calendar.target().scopeId(), CollectionTargetKindEnum.STANDINGS);
    facts.set(facts.indexOf(table), verified(table));

    // When
    pilot.served(pages.groups().get(1));
    Plan next = pilot.select(facts, full());

    // Then
    assertThat(next.groups()).containsExactly(pages.groups().getLast());
    pilot.served(next.groups().getFirst());
    assertThat(pilot.done()).isFalse();
    assertThat(pilot.select(facts, full()).selection()).isEmpty();
    pilot.served(pending);
    assertThat(pilot.done()).isTrue();
    assertThat(pilot.select(facts, full()).groups()).isEmpty();
    assertThatIllegalStateException().isThrownBy(() -> pilot.served(pending));
  }

  @Test
  @DisplayName("A reconciled catalogue must contain its own witness")
  void rejectsAbsentPool() {
    // Given
    pilot.select(facts, full());

    // When / Then
    assertThatIllegalStateException()
        .isThrownBy(() -> pilot.catalogue(national.target().scopeId(), Set.of(REGIONAL)));
  }

  @Test
  @DisplayName("Three callbacks cannot replace the current verified discovery starts")
  void requiresDiscoveryEvidence() {
    // Given
    confirmAll();
    // A failed attempt can suppress the menu until the next half hour, releasing old pools.
    Fact failed =
        regional.toBuilder().readStartedAt(NOW).lastVerifiedStart(NOW.minusSeconds(60)).build();
    facts.set(facts.indexOf(verified(regional)), failed);
    assertThat(full().selection()).hasSize(6);

    // When / Then
    assertThatIllegalStateException().isThrownBy(() -> pilot.select(facts, full()));
  }

  @Test
  @DisplayName("A newly due discovery blocks remaining pages")
  void rejectsRediscovery() {
    // Given
    confirmAll();
    pilot.select(facts, full());
    Plan due =
        FfvbSchedule.plan(
            facts, NOW, ignored -> NOW, Map.of(national.target().scopeId(), NOW), null);

    // When / Then
    assertThatIllegalStateException().isThrownBy(() -> pilot.select(facts, due));
  }

  @Test
  @DisplayName("Changing only the spelling of an approved individual link still invalidates it")
  void pinsIndividualLinks() {
    // Given
    confirmAll();
    URI link = role(NATIONAL, CollectionTargetKindEnum.CALENDAR).target().url();
    URI changed = URI.create(link.toString().replace("https:", "HTTPS:"));
    assertThat(changed).isEqualTo(link);
    assertThat(changed.toString()).isNotEqualTo(link.toString());
    replaceLink(NATIONAL, changed);

    // When / Then
    assertThatIllegalStateException().isThrownBy(() -> pilot.select(facts, full()));
  }

  @Test
  @DisplayName("A division alone is insufficient even when both roles point to it")
  void rejectsDivision() {
    // Given
    replaceLink(
        NATIONAL, URI.create(role(NATIONAL, CollectionTargetKindEnum.CALENDAR).sharedReference()));

    // When / Then
    assertThatIllegalStateException().isThrownBy(() -> pilot.select(facts, full()));
  }

  @Test
  @DisplayName("A qualified binding at a different level cannot replace the designated source")
  void rejectsWrongLevel() {
    // Given
    facts.set(
        facts.indexOf(regional),
        regional.toBuilder().level(CollectionSourceScopeEnum.NATIONAL).build());

    // When / Then
    assertThatIllegalStateException().isThrownBy(() -> pilot.select(facts, full()));
  }

  @Test
  @DisplayName("A fresh table cannot become an optional role at the start of sporting work")
  void refusesOptionalTable() {
    // Given
    confirmAll();
    Fact table = role(REGIONAL, CollectionTargetKindEnum.STANDINGS);
    facts.set(facts.indexOf(table), verified(table));

    // When / Then
    assertThatIllegalStateException().isThrownBy(() -> pilot.select(facts, full()));
  }

  @Test
  @DisplayName("A neighbour holding a shared alternative still blocks the individual page")
  void preservesBlockedReferences() {
    // Given
    addPool(national, NEIGHBOUR);
    confirmAll();
    Fact held = role(NEIGHBOUR, CollectionTargetKindEnum.CALENDAR);
    facts.set(facts.indexOf(held), held.toBuilder().committed(true).build());

    // When / Then
    assertThatIllegalStateException().isThrownBy(() -> pilot.select(facts, full()));
  }

  @Test
  @DisplayName("Only the outstanding calendar can continue under its original read order")
  void checksGrantedRoles() {
    // Given
    confirmAll();
    Group group = pilot.select(facts, full()).groups().getFirst();
    FfvbRead visit = new FfvbRead(UUID.randomUUID(), group);
    UUID pool = group.roles().getFirst().scopeId();
    UUID cycle = UUID.randomUUID();
    Target target = role(pool, CollectionTargetKindEnum.CALENDAR).target();
    Grant calendar = new Grant(cycle, 1, 2, target, false);
    Grant table =
        new Grant(cycle, 1, 2, role(pool, CollectionTargetKindEnum.STANDINGS).target(), false);
    Grant changed = new Grant(cycle, 1, 3, target, false);

    // When / Then
    FfvbPilotScope.checkGrants(visit, List.of(calendar, table));
    assertThatIllegalStateException()
        .isThrownBy(() -> FfvbPilotScope.checkGrants(visit, List.of(calendar)));
    assertThatIllegalStateException()
        .isThrownBy(() -> FfvbPilotScope.checkGrants(visit, List.of(changed, table)));
    visit.initial = List.of(calendar);
    FfvbPilotScope.checkGrants(visit, visit.initial);
    assertThatIllegalStateException()
        .isThrownBy(() -> FfvbPilotScope.checkGrants(visit, List.of(changed)));
  }

  private Plan full() {
    return FfvbSchedule.plan(facts, NOW, ignored -> NOW, Map.of(), null);
  }

  private void confirmAll() {
    pilot.select(facts, full());
    confirm(national, NATIONAL);
    confirm(regional, REGIONAL);
    confirm(departmental, DEPARTMENTAL);
  }

  private void confirm(Fact menu, UUID pool) {
    pilot.catalogue(
        menu.target().scopeId(), Set.of(pool, new UUID(2, pool.getLeastSignificantBits())));
    facts.set(facts.indexOf(menu), verified(menu));
  }

  private static Fact verified(Fact fact) {
    return fact.toBuilder().verified(true).readStartedAt(NOW).lastVerifiedStart(NOW).build();
  }

  private void replaceLink(UUID pool, URI link) {
    facts.replaceAll(
        fact ->
            pool.equals(fact.target().poolId())
                ? fact.toBuilder().target(fact.target().toBuilder().url(link).build()).build()
                : fact);
  }

  private Fact role(UUID pool, CollectionTargetKindEnum kind) {
    return facts.stream()
        .filter(fact -> pool.equals(fact.target().poolId()) && fact.target().kind() == kind)
        .findFirst()
        .orElseThrow();
  }

  private Fact source(CollectionSourceScopeEnum level, UUID pool) {
    UUID binding = new UUID(0, 100 + pool.getLeastSignificantBits());
    Target root =
        Target.builder()
            .scopeId(binding)
            .sourceBindingId(binding)
            .kind(CollectionTargetKindEnum.DISCOVERY)
            .provider(CollectionProviderEnum.FFVB)
            .seasonLabel("2026/2027")
            .organizerReference("O" + pool.getLeastSignificantBits())
            .url(URI.create("menu/" + binding))
            .build();
    Fact menu =
        Fact.builder()
            .target(root)
            .level(level)
            .pendingStarts(List.of())
            .finalChanges(List.of())
            .build();
    facts.add(menu);
    addPool(menu, pool);
    return menu;
  }

  private void addPool(Fact menu, UUID pool) {
    String division =
        FfvbCalendarFixture.publication(menu.target().organizerReference()).toString();
    String code = "P" + pool.getLeastSignificantBits();
    URI link = URI.create(division.replace("division=DIV", "poule=" + code + "&coddiv=DIV"));
    for (CollectionTargetKindEnum kind :
        List.of(CollectionTargetKindEnum.CALENDAR, CollectionTargetKindEnum.STANDINGS)) {
      Target target =
          menu.target().toBuilder()
              .scopeId(pool)
              .poolId(pool)
              .poolReference(code)
              .competitionReference("DIV")
              .kind(kind)
              .url(link)
              .build();
      facts.add(menu.toBuilder().target(target).sharedReference(division).build());
    }
  }
}
