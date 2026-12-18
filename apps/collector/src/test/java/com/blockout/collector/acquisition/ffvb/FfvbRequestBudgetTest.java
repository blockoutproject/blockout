package com.blockout.collector.acquisition.ffvb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.config.AcquisitionProperties.PermitSettings;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.hc.core5.http.message.BasicHttpResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Shared FFVB departures")
class FfvbRequestBudgetTest {
  private final FfvbPassageActivity activity = new FfvbPassageActivity();

  @ParameterizedTest
  @CsvSource({"true,true,true", "true,false,false", "false,true,false"})
  @DisplayName("Only a selected active publication gives priority to its page and export")
  void marksActiveScores(boolean periodic, boolean fast, boolean expected) {
    // Given
    FfvbAcquisition reader = mock(FfvbAcquisition.class);
    FfvbAcquisition.Resource resource = mock(FfvbAcquisition.Resource.class);
    List<Boolean> priorities = new CopyOnWriteArrayList<>();
    when(reader.read(any()))
        .thenAnswer(
            call -> {
              priorities.add(FfvbRequestBudget.ACTIVE_SCORE.orElse(false));
              return resource;
            });
    doAnswer(
            call -> {
              priorities.add(FfvbRequestBudget.ACTIVE_SCORE.orElse(false));
              return null;
            })
        .when(resource)
        .prepareExport(any());
    when(resource.calendar(any())).thenThrow(new FfvbAcquisitionException("Synthetic failure"));
    FfvbPublications publications =
        new FfvbPublications(reader, mock(PassageObservations.class), () -> {}, () -> 1L, activity);
    Target target =
        Target.builder()
            .kind(CollectionTargetKindEnum.CALENDAR)
            .url(URI.create("https://example.test/calendar"))
            .fastWindow(fast)
            .build();
    publications.add(target);

    // When
    publications.start(periodic);
    try {
      publications.collect(periodic, ignored -> true);
    } finally {
      publications.finish();
    }

    // Then
    assertThat(priorities).containsExactly(expected, expected);
    assertThat(FfvbRequestBudget.ACTIVE_SCORE.isBound()).isFalse();
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "At equal coverage scores advance without displacing an older discovery indefinitely")
  void sharesAvailableStarts(boolean prioritize) throws Exception {
    // Given
    Duration interval = Duration.ofMillis(120);
    FfvbRequestBudget budget =
        new FfvbRequestBudget(
            activity, 1, interval, new PermitSettings(interval, Duration.ofSeconds(4)), null);
    BasicHttpResponse limited = new BasicHttpResponse(429);
    limited.setHeader("Retry-After", "1");
    budget.process(limited, null, null);
    List<Boolean> starts = new CopyOnWriteArrayList<>();
    List<Thread> readers = new ArrayList<>();

    // When
    for (boolean score : List.of(false, true, true, true, true)) {
      Thread reader =
          Thread.ofVirtual()
              .start(
                  () ->
                      ScopedValue.where(FfvbRequestBudget.ACTIVE_SCORE, prioritize && score)
                          .run(
                              () -> {
                                budget.awaitConnection();
                                budget.start();
                                starts.add(score);
                              }));
      readers.add(reader);
      await()
          .pollInterval(Duration.ofMillis(5))
          .atMost(Duration.ofSeconds(2))
          .until(() -> reader.getState() == Thread.State.TIMED_WAITING);
    }
    for (Thread reader : readers) {
      assertThat(reader.join(Duration.ofSeconds(5))).isTrue();
    }

    // Then
    if (prioritize) {
      assertThat(starts).containsExactly(true, true, true, false, true);
    } else {
      assertThat(starts).containsExactly(false, true, true, true, true);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "invalid", "0"})
  @DisplayName("An unusable delay invokes the one-minute FFVB pause")
  void fallsBackToOneMinute(String header) {
    // Given
    Duration period = Duration.ofSeconds(1);
    FfvbRequestBudget shortWait =
        new FfvbRequestBudget(
            activity, 1, period, new PermitSettings(period, Duration.ofSeconds(45)), null);
    FfvbRequestBudget longWait =
        new FfvbRequestBudget(
            activity, 1, period, new PermitSettings(period, Duration.ofSeconds(60)), null);
    BasicHttpResponse limited = new BasicHttpResponse(429);
    limited.setHeader("Retry-After", header);

    // When / Then
    shortWait.process(limited, null, null);
    longWait.process(limited, null, null);
    assertThat(shortWait.retryRequest(limited, 1, null)).isFalse();
    assertThatThrownBy(shortWait::awaitConnection).isInstanceOf(FfvbAcquisitionException.class);
    assertThat(longWait.retryRequest(limited, 1, null)).isTrue();
  }

  @Test
  @DisplayName("Three saved starts refill gradually without exceeding a rolling minute")
  void boundsTheRollingMinute() {
    // Given
    AtomicLong time = new AtomicLong();
    Duration tick = Duration.ofMillis(3350);
    FfvbRequestBudget budget =
        new FfvbRequestBudget(
            activity, 1, tick, new PermitSettings(tick, Duration.ZERO), 18, time::get);

    // When
    for (int i = 0; i < 3; i++) {
      budget.awaitConnection();
      budget.start();
    }

    // Then
    assertThatThrownBy(budget::awaitConnection).isInstanceOf(FfvbAcquisitionException.class);
    for (int i = 1; i <= 15; i++) {
      time.set(i * tick.toNanos());
      budget.awaitConnection();
      budget.start();
      assertThatThrownBy(budget::awaitConnection).isInstanceOf(FfvbAcquisitionException.class);
    }
    time.set(Duration.ofMinutes(1).toNanos() - 1);
    assertThatThrownBy(budget::awaitConnection).isInstanceOf(FfvbAcquisitionException.class);
    time.incrementAndGet();
    budget.awaitConnection();
    budget.start();
  }

  @Test
  @DisplayName("Leaving a fast passage does not restore spent credits")
  void keepsSpentStartsWhenTheRateChanges() {
    // Given
    AtomicLong time = new AtomicLong();
    Duration ordinary = Duration.ofSeconds(6);
    FfvbRequestBudget budget =
        new FfvbRequestBudget(
            activity,
            1,
            Duration.ofMillis(3350),
            new PermitSettings(ordinary, Duration.ZERO),
            18,
            time::get);
    activity.beginFastPassage();
    for (int i = 0; i < 3; i++) {
      budget.awaitConnection();
      budget.start();
    }

    // When
    activity.endFastPassage();

    // Then
    assertThatThrownBy(budget::awaitConnection).isInstanceOf(FfvbAcquisitionException.class);
    time.set(ordinary.toNanos());
    budget.awaitConnection();
    budget.start();
    assertThatThrownBy(budget::awaitConnection).isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("The first fast passage wakes a reader waiting at the ordinary pace")
  void wakesForAChangedCadence() throws Exception {
    // Given
    FfvbRequestBudget budget =
        new FfvbRequestBudget(
            activity,
            1,
            Duration.ofNanos(1),
            new PermitSettings(Duration.ofSeconds(5), Duration.ofSeconds(2)),
            null);
    budget.awaitConnection();
    budget.start();
    AtomicBoolean started = new AtomicBoolean();
    Thread reader =
        Thread.ofVirtual()
            .start(
                () -> {
                  budget.awaitConnection();
                  budget.start();
                  started.set(true);
                });
    await()
        .atMost(Duration.ofSeconds(1))
        .until(() -> reader.getState() == Thread.State.TIMED_WAITING);

    // When
    activity.beginFastPassage();

    // Then
    assertThat(reader.join(Duration.ofSeconds(1))).isTrue();
    assertThat(started).isTrue();
    activity.endFastPassage();
  }

  @Test
  @DisplayName("A failed connection releases its reservation without spending a start")
  void releasesAConnectionThatNeverReachedTransport() {
    // Given
    Duration period = Duration.ofSeconds(4);
    FfvbRequestBudget budget =
        new FfvbRequestBudget(
            activity, 1, period, new PermitSettings(period, Duration.ZERO), 1, () -> 0L);
    budget.awaitConnection();

    // When
    budget.release();

    // Then
    budget.awaitConnection();
    budget.start();
    assertThatThrownBy(budget::awaitConnection).isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("Recovery releases one start at a time even after a full minute of inactivity")
  void resumesWithoutACatchUpBurst() throws Exception {
    // Given
    AtomicLong time = new AtomicLong();
    Duration tick = Duration.ofMillis(3350);
    FfvbRequestBudget budget =
        new FfvbRequestBudget(
            activity, 1, tick, new PermitSettings(tick, Duration.ZERO), 18, time::get);
    budget.awaitConnection();
    budget.start();

    // Both connections are in preparation when the first response refuses the request.
    CyclicBarrier connected =
        new CyclicBarrier(
            2,
            () -> {
              budget.process(new BasicHttpResponse(429), null, null);
              time.set(Duration.ofMinutes(1).toNanos());
            });

    // When
    try (ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<Boolean>> starts = new ArrayList<>();
      for (int i = 0; i < 2; i++) {
        starts.add(
            readers.submit(
                () -> {
                  budget.awaitConnection();
                  try {
                    connected.await(3, TimeUnit.SECONDS);
                    budget.start();
                    return true;
                  } catch (FfvbAcquisitionException refused) {
                    return false;
                  } finally {
                    budget.release();
                  }
                }));
      }

      // Then
      assertThat(List.of(starts.getFirst().get(), starts.getLast().get()))
          .containsExactlyInAnyOrder(true, false);
    }
    time.addAndGet(tick.toNanos());
    assertThatThrownBy(budget::awaitConnection).isInstanceOf(FfvbAcquisitionException.class);
    time.set(Duration.ofSeconds(64).toNanos());
    budget.awaitConnection();
    budget.start();
  }

  @Test
  @DisplayName("A final refusal with an HTTP date cannot be shortened by another reader")
  void retainsLongestDelay() {
    // Given
    FfvbRequestBudget budget =
        new FfvbRequestBudget(
            activity,
            1,
            Duration.ofMillis(1),
            new PermitSettings(Duration.ofMillis(1), Duration.ofSeconds(90)),
            null);
    BasicHttpResponse longer = new BasicHttpResponse(429);
    longer.setHeader(
        "Retry-After",
        DateTimeFormatter.RFC_1123_DATE_TIME.format(
            ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(120)));
    BasicHttpResponse shorter = new BasicHttpResponse(429);
    shorter.setHeader("Retry-After", "1");

    // When / Then
    budget.process(longer, null, null);
    assertThat(budget.retryRequest(longer, 3, null)).isFalse();
    budget.process(shorter, null, null);
    assertThat(budget.retryRequest(shorter, 1, null)).isFalse();
    assertThatThrownBy(budget::awaitConnection).isInstanceOf(FfvbAcquisitionException.class);
  }

  @Test
  @DisplayName("Cancelling a waiting reader releases its place and preserves interruption")
  void cancelsWaitingStart() throws Exception {
    // Given
    Duration period = Duration.ofSeconds(1);
    FfvbRequestBudget budget =
        new FfvbRequestBudget(
            activity, 1, period, new PermitSettings(period, Duration.ofSeconds(2)), null);
    budget.awaitConnection();
    budget.start();
    AtomicBoolean interrupted = new AtomicBoolean();
    Thread reader =
        Thread.ofVirtual()
            .start(
                () -> {
                  try {
                    budget.awaitConnection();
                    budget.start();
                  } catch (CancellationException cancelled) {
                    interrupted.set(Thread.currentThread().isInterrupted());
                  }
                });
    await()
        .atMost(Duration.ofSeconds(2))
        .until(() -> reader.getState() == Thread.State.TIMED_WAITING);

    // When
    reader.interrupt();

    // Then
    assertThat(reader.join(Duration.ofSeconds(2))).isTrue();
    assertThat(interrupted).isTrue();
    budget.awaitConnection();
    budget.start();
  }
}
