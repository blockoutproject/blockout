package com.blockout.collector.acquisition.ffvb;

import static com.blockout.collector.acquisition.ffvb.FfvbScheduleFixture.candidate;
import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.collector.acquisition.application.CollectionBackend.Fact;
import com.blockout.collector.acquisition.application.CollectionBackend.Role;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("FFVB selection under sustained demand")
class FfvbLoadTest {
  private static final Instant START = Instant.parse("2026-10-25T14:00:00Z");
  private static final Instant END = START.plus(Duration.ofMinutes(30));
  private static final Duration WAVE = Duration.ofMinutes(4);

  private final FfvbSelection selector = new FfvbSelection(List.of());

  @ParameterizedTest(name = "{0} pools per HTML page")
  @CsvSource({"4, 260, 188, 32, 108", "1, 590, 497, 83, 1158"})
  @DisplayName("Two seasons share one allowance while scores change and tables trail by one wave")
  void countsMissedVersions(
      int width, int missedScores, int missedTables, int overduePools, int oldestDelaySeconds) {
    // Given
    UUID autumn = new UUID(1, 1);
    UUID spring = new UUID(1, 2);
    Map<UUID, List<Fact>> seasons =
        Map.of(autumn, season(autumn, 0, 52, width), spring, season(spring, 52, 100, width));
    Set<Version> scores = new HashSet<>();
    Set<Version> tables = new HashSet<>();
    List<Integer> menus = new ArrayList<>();

    // When
    int starts = 0;
    Instant now = START;
    while (now.isBefore(END)) {
      FfvbRead read = selector.next(choices(seasons, now), now, starts);
      assertThat(read).isNotNull();
      starts++;
      // The transport supplies these opportunities, including a refused ninth start.
      if (starts == 9) {
        now = now.plusSeconds(120);
        continue;
      }
      Instant received = now.plusSeconds(starts == 2 ? 15 : 1);
      List<Fact> facts = seasons.get(read.control);
      if (read.group.roles().getFirst().kind() == CollectionTargetKindEnum.DISCOVERY) {
        menus.add(starts);
        facts.removeIf(fact -> fact.target().kind() == CollectionTargetKindEnum.DISCOVERY);
      } else {
        long wave = Duration.between(START, now).dividedBy(WAVE);
        for (Role role : read.group.roles()) {
          if (role.kind() == CollectionTargetKindEnum.CALENDAR) {
            scores.add(new Version(role.scopeId(), wave));
          } else if (wave > 0) {
            tables.add(new Version(role.scopeId(), wave - 1));
          }
        }
        observe(facts, read, now, received);
      }
      Instant next = now.plusSeconds(14);
      now = received.isAfter(next) ? received : next;
    }

    // Then
    assertThat(starts).isEqualTo(121);
    assertThat(menus).containsExactly(5, 10);
    assertThat(scores).hasSize(118 * width);
    assertThat(tables).hasSize(111 * width);
    assertThat(scores.stream().map(Version::pool).distinct()).hasSize(100);
    assertThat(tables.stream().map(Version::pool).distinct()).hasSize(100);
    // Only seven score waves and six table waves have had five full minutes by the cutoff.
    assertThat(700 - scores.stream().filter(version -> version.wave() < 7).count())
        .isEqualTo(missedScores);
    assertThat(600 - tables.stream().filter(version -> version.wave() < 6).count())
        .isEqualTo(missedTables);
    List<FfvbRead> outstanding = choices(seasons, END);
    assertThat(outstanding).hasSize(overduePools / width);
    // Both checks must be due in their own right, even when one GET can serve them together.
    assertThat(outstanding)
        .flatExtracting(read -> read.group.roles())
        .hasSize(2 * overduePools)
        .noneMatch(Role::optional);
    Instant oldest =
        outstanding.stream()
            .flatMap(read -> read.group.needs().stream())
            .map(FfvbSchedule.Need::due)
            .min(Instant::compareTo)
            .orElseThrow();
    assertThat(Duration.between(oldest, END)).isEqualTo(Duration.ofSeconds(oldestDelaySeconds));
  }

  @ParameterizedTest(name = "older hourly need on the same page = {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("A confirmation overtakes 600 waiting pages by relative delay and yields on turn 15")
  void competesWithOlderWork(boolean alreadyWaiting) {
    // Given
    List<Fact> facts = new ArrayList<>();
    for (int scope = 1; scope <= 600; scope++) {
      facts.add(
          candidate(scope, CollectionTargetKindEnum.CALENDAR)
              .lastVerifiedStart(START.minus(Duration.ofMinutes(90)))
              .build());
    }
    Fact confirmation =
        candidate(601, CollectionTargetKindEnum.CALENDAR)
            .lastVerifiedStart(START.minus(alreadyWaiting ? Duration.ofMinutes(75) : WAVE))
            .finalChanges(List.of(START.minus(WAVE)))
            .build();
    facts.add(confirmation);

    // When
    List<FfvbRead> pages = choices(Map.of(new UUID(1, 1), facts), START);
    FfvbRead page =
        pages.stream()
            .filter(
                read ->
                    read.group.roles().getFirst().scopeId().equals(confirmation.target().scopeId()))
            .findFirst()
            .orElseThrow();

    // Then
    assertThat(pages).hasSize(601);
    assertThat(selector.next(pages, START.plusSeconds(112), 8)).isNotNull().isNotSameAs(page);
    assertThat(selector.next(pages, START.plusSeconds(140), 10)).isSameAs(page);
    assertThat(selector.next(pages, START.plusSeconds(196), 14)).isNotNull().isNotSameAs(page);
  }

  private static List<FfvbRead> choices(Map<UUID, List<Fact>> seasons, Instant now) {
    List<FfvbRead> choices = new ArrayList<>();
    seasons.forEach(
        (season, facts) -> {
          for (FfvbSchedule.Group group :
              FfvbSchedule.plan(facts, now, ignored -> START, Map.of(), null).groups()) {
            choices.add(new FfvbRead(season, group));
          }
        });
    return choices;
  }

  private static List<Fact> season(UUID binding, int from, int to, int width) {
    List<Fact> facts = new ArrayList<>();
    for (int i = from; i < to; i++) {
      for (CollectionTargetKindEnum kind :
          List.of(CollectionTargetKindEnum.CALENDAR, CollectionTargetKindEnum.STANDINGS)) {
        Fact seed = candidate(i + 1, kind).build();
        facts.add(
            seed.toBuilder()
                .target(seed.target().toBuilder().sourceBindingId(binding).build())
                .sharedReference(width == 1 ? null : "https://example.test/shared/" + i / width)
                .verified(true)
                .lastVerifiedStart(START.minusSeconds(1))
                .pendingStarts(
                    kind == CollectionTargetKindEnum.CALENDAR
                        ? List.of(START.minus(Duration.ofMinutes(45)))
                        : List.of())
                .build());
      }
    }
    // A different binding can be discovered without blocking these pools.
    facts.add(
        candidate(101 + from, CollectionTargetKindEnum.DISCOVERY)
            .firstEligibleAt(START.plusSeconds(from))
            .build());
    return facts;
  }

  /** Each selected page reveals a new score and a table still missing its latest change. */
  private static void observe(List<Fact> facts, FfvbRead read, Instant started, Instant received) {
    Set<FfvbRead.Key> served =
        read.group.roles().stream().map(FfvbRead.Key::new).collect(Collectors.toSet());
    facts.replaceAll(
        fact -> {
          if (!served.contains(new FfvbRead.Key(fact.target()))) {
            return fact;
          }
          Fact.FactBuilder next =
              fact.toBuilder()
                  .pendingStarts(List.of())
                  .readStartedAt(started)
                  .lastVerifiedStart(started);
          return fact.target().kind() == CollectionTargetKindEnum.CALENDAR
              ? next.finalChanges(List.of(received)).build()
              : next.doubtSince(received).build();
        });
  }

  private record Version(UUID pool, long wave) {}
}
