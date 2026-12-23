package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@DisplayName("FFVB physical request pacing")
class FfvbPaceTest {
  private static final Duration PEAK = Duration.ofMillis(200);

  @Test
  @DisplayName("Changing pace retains the last starts from both ordinary and active passages")
  void retainsStartsAcrossTransitions() {
    // Given
    FfvbPace pace = new FfvbPace(2, Duration.ofSeconds(1), PEAK, null);
    pace.started(0);
    pace.started(ms(50));

    // When / Then
    assertThat(pace.delayNanos(ms(100), true)).isEqualTo(ms(100));
    assertThat(pace.delayNanos(ms(200), true)).isZero();
    pace.started(ms(200));
    assertThat(pace.delayNanos(ms(250), false)).isEqualTo(ms(800));
  }

  @Test
  @DisplayName("A shorter ordinary override still respects the peak cap")
  void capsOrdinaryStarts() {
    // Given
    FfvbPace pace = new FfvbPace(1, Duration.ofMillis(50), PEAK, null);
    pace.started(0);

    // When / Then
    assertThat(pace.delayNanos(0, false)).isEqualTo(ms(200));
  }

  @ParameterizedTest(name = "{0} starts per minute, {1} ms refill")
  @CsvSource({"18,3350", "15,4000"})
  @DisplayName("Saved starts and gradual refills stay within the rolling minute")
  void limitsRollingMinute(int limit, int refillMillis) {
    // Given
    FfvbPace pace = new FfvbPace(1, Duration.ofMillis(3350), PEAK, limit);

    // When / Then
    for (int i = 0; i < 3; i++) {
      assertThat(pace.delayNanos(0, false)).isZero();
      pace.started(0);
    }
    for (int i = 1; i <= limit - 3; i++) {
      long next = ms(i * refillMillis);
      assertThat(pace.delayNanos(next - 1, true)).isOne();
      assertThat(pace.delayNanos(next, true)).isZero();
      pace.started(next);
    }
    assertThat(pace.delayNanos(ms(59000), false)).isEqualTo(ms(1000));
    assertThat(pace.delayNanos(ms(60000), false)).isZero();
    pace.started(ms(60000));
    assertThat(pace.delayNanos(ms(60000), false)).isZero();
  }

  @ParameterizedTest(name = "configured {0} starts per minute, recovery interval {1} ms")
  @CsvSource({"18,4000", "12,5000"})
  @DisplayName("A second refusal cannot shorten the pause or restore accumulated starts")
  void recoversOneAtATime(int limit, int interval) {
    // Given
    FfvbPace pace = new FfvbPace(1, Duration.ofSeconds(1), PEAK, limit);
    pace.started(0);
    pace.pause(0, Duration.ofSeconds(10));
    pace.pause(ms(1000), Duration.ofSeconds(2));

    // When / Then
    assertThat(pace.pauseRemainingNanos(ms(1000))).isEqualTo(ms(9000));
    assertThat(pace.delayNanos(ms(10000), true)).isZero();
    pace.started(ms(10000));
    assertThat(pace.delayNanos(ms(10000), true)).isEqualTo(ms(interval));
    pace.started(ms(90000));
    assertThat(pace.delayNanos(ms(90000), false)).isEqualTo(ms(interval));
  }

  @Test
  @DisplayName("A brief pause cannot discard the rolling history when the ceiling drops")
  void retainsStartsAcrossRefusal() {
    // Given
    FfvbPace pace = new FfvbPace(1, Duration.ofSeconds(1), PEAK, 18);
    for (int i = 0; i < 16; i++) {
      pace.started(ms(i * 3500));
    }

    // When
    pace.pause(ms(53000), Duration.ofSeconds(1));

    // Then
    assertThat(pace.pauseRemainingNanos(ms(54000))).isZero();
    assertThat(pace.delayNanos(ms(54000), true)).isEqualTo(ms(9500));
  }

  @Test
  @DisplayName("Ordinary requests resume with one start even when several would normally fit")
  void suppressesCatchUp() {
    // Given
    FfvbPace pace = new FfvbPace(2, Duration.ofSeconds(1), PEAK, null);
    pace.started(0);
    pace.pause(0, Duration.ofSeconds(1));
    pace.pause(ms(500), Duration.ofSeconds(1));

    // When / Then
    assertThat(pace.delayNanos(ms(1000), false)).isEqualTo(ms(500));
    assertThat(pace.delayNanos(ms(1500), false)).isZero();
    pace.started(ms(1500));
    assertThat(pace.delayNanos(ms(1500), false)).isEqualTo(ms(1000));
    assertThat(pace.delayNanos(ms(2500), false)).isZero();
  }

  private static long ms(long millis) {
    return TimeUnit.MILLISECONDS.toNanos(millis);
  }
}
