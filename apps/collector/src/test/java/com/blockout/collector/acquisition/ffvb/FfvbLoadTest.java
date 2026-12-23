package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Synthetic departure pressure only. Transfer and integration times are excluded. */
@DisplayName("FFVB sustained demand across two seasons")
class FfvbLoadTest {
  private static final Duration WAVE = Duration.ofMinutes(4);

  private static final Duration WINDOW = Duration.ofMinutes(5);
  private static final Duration CUTOFF = Duration.ofMinutes(30);

  private record Sample(String level, Instant due, long delayMillis) {}

  @ParameterizedTest(name = "100 pools on {0} pages")
  @ValueSource(ints = {25, 100})
  @DisplayName("Repeated scores and late standings share one rolling budget through a 429")
  void measuresOutstandingWork(int pages) {
    // Given
    FfvbPace pace = new FfvbPace(1, Duration.ofMillis(3350), Duration.ofMillis(200), 18);
    int width = 100 / pages;
    Map<URI, Target> work = new HashMap<>();
    for (int first = 0; first < 100; first += width) {
      Target page = target(first, true, Instant.EPOCH);
      work.put(page.url(), page);
    }
    for (int i = 0; i < 32; i++) {
      Target menu = target(i, false, Instant.EPOCH.plus(WAVE.multipliedBy(i / 4)));
      work.put(menu.url(), menu);
    }
    Map<URI, Instant> awaitingCsv = new HashMap<>();
    List<Sample> scores = new ArrayList<>();
    List<Sample> tables = new ArrayList<>();
    int starts = 0;
    int menus = 0;
    int exports = 0;

    // When
    long nanos = 0;
    while ((nanos += pace.delayNanos(nanos, true)) < CUTOFF.toNanos()) {
      Instant now = Instant.EPOCH.plusNanos(nanos);
      boolean fifth = (starts + 1) % 5 == 0;
      FfvbRead.Priority chosen =
          work.values().stream()
              .filter(target -> !target.dueAt().isAfter(now))
              .map(target -> new FfvbRead(target.url(), List.of(target), () -> true, () -> {}))
              .map(read -> read.priority(now, fifth))
              .reduce((a, b) -> a.precedes(b, fifth) ? a : b)
              .orElse(null);
      if (chosen == null) {
        nanos = (nanos / WAVE.toNanos() + 1) * WAVE.toNanos();
        continue;
      }
      pace.started(nanos);
      if (++starts == 90) {
        pace.pause(nanos, Duration.ofSeconds(120));
        continue;
      }
      Target page = work.get(chosen.url());
      if (!page.active()) {
        menus++;
        work.remove(page.url());
        continue;
      }
      // One HTML snapshot covers every elapsed wave. Its export inherits the same priority.
      Instant html = awaitingCsv.remove(page.url());
      boolean csv = html != null;
      if (!csv) {
        html = now;
        awaitingCsv.put(page.url(), html);
      }
      Instant due = page.dueAt();
      while (!due.isAfter(html)) {
        // Tables first appear at minute four. Every score requires identity from the export.
        if (csv || due.isAfter(Instant.EPOCH)) {
          (csv ? scores : tables)
              .add(
                  new Sample(
                      page.organizerReference(), due, Duration.between(due, now).toMillis()));
        }
        due = due.plus(WAVE);
      }
      if (csv) {
        exports++;
        work.put(page.url(), page.toBuilder().dueAt(due).build());
      }
    }

    // Then
    int calendars = exports + awaitingCsv.size();
    assertThat(menus).isEqualTo(32);
    assertThat(starts).isEqualTo(calendars + exports + menus + 1).isLessThanOrEqualTo(438);
    assertThat(scores.size() * width).isEqualTo(pages == 25 ? 752 : 616);
    assertThat(tables.size() * width).isEqualTo(pages == 25 ? 652 : 520);
    System.out.printf(
        "FFVB model pages=%d total=%d html=%d csv=%d menus=%d refused=1%n",
        pages, starts, calendars, exports, menus);
    assertThat(reportWithinFiveMinutes("scores", scores, width, 8))
        .isGreaterThanOrEqualTo(pages == 25 ? 692 : 227);
    assertThat(reportWithinFiveMinutes("tables", tables, width, 7))
        .isGreaterThanOrEqualTo(pages == 25 ? 592 : 192);
  }

  private Target target(int first, boolean active, Instant due) {
    String season = (first / 4) % 2 == 0 ? "2025/2026" : "2026/2027";
    CollectionTargetKindEnum kind =
        active ? CollectionTargetKindEnum.CALENDAR : CollectionTargetKindEnum.DISCOVERY;
    return Target.builder()
        .url(URI.create("https://example.org/" + season + "/" + kind + "/" + first))
        .organizerReference(first < 32 ? "NAT" : first < 64 ? "REG" : "DEP")
        .seasonLabel(season)
        .kind(kind)
        .active(active)
        .dueAt(due)
        .intervalMinutes(active ? 4 : 360)
        .build();
  }

  private long reportWithinFiveMinutes(String role, List<Sample> samples, int width, int waves) {
    long total = 0;
    for (String level : List.of("NAT", "REG", "DEP")) {
      long[] delays =
          samples.stream()
              .filter(s -> s.level().equals(level))
              .mapToLong(Sample::delayMillis)
              .sorted()
              .toArray();
      int reached = delays.length * width;
      int expected = waves * (level.equals("DEP") ? 36 : 32);
      assertThat(reached).isBetween(1, expected);
      // The final wave at minute 28 still has three minutes left at the cutoff.
      int mature = expected - expected / waves;
      long within =
          samples.stream()
                  .filter(sample -> sample.level().equals(level))
                  .filter(sample -> !sample.due().plus(WINDOW).isAfter(Instant.EPOCH.plus(CUTOFF)))
                  .filter(sample -> sample.delayMillis() <= WINDOW.toMillis())
                  .count()
              * width;
      assertThat(within).isLessThanOrEqualTo(mature);
      total += within;
      System.out.printf(
          "FFVB model %s %s reached=%d outstanding=%d within5=%d/%d p50=%dms p95=%dms%n",
          role,
          level,
          reached,
          expected - reached,
          within,
          mature,
          delays[(delays.length - 1) / 2],
          delays[(int) Math.ceil(delays.length * 0.95) - 1]);
    }
    return total;
  }
}
