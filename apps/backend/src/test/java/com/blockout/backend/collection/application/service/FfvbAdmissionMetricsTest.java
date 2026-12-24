package com.blockout.backend.collection.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.service.FfvbCollectionPolicy.Demand;
import com.blockout.backend.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.generated.ingestion.model.FfvbHoldEnum;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("FFVB periodic admission demand")
class FfvbAdmissionMetricsTest {
  private static final Instant NOW = Instant.parse("2026-10-25T13:00:00Z");
  private static final Map<String, Source> SOURCES =
      Map.of(
          "A", Source.builder().scope(CollectionSourceScopeEnum.REGIONAL).build(),
          "B", Source.builder().scope(CollectionSourceScopeEnum.REGIONAL).build(),
          "C", Source.builder().scope(CollectionSourceScopeEnum.NATIONAL).build());
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

  @Test
  @DisplayName("One sample per level, role and availability retains the oldest deadline")
  void measuresOutstandingRoles() {
    // Given
    FfvbAdmissionMetrics demand = new FfvbAdmissionMetrics(meters, NOW);
    demand.sources(SOURCES);
    Target calendar =
        Target.builder().organizerReference("A").kind(CollectionTargetKindEnum.CALENDAR).build();
    Target table =
        Target.builder().organizerReference("C").kind(CollectionTargetKindEnum.STANDINGS).build();
    Target sibling = calendar.toBuilder().organizerReference("B").build();
    demand.acquisition(calendar);
    demand.due(need(calendar, 180, true, null));
    demand.acquisition(sibling);
    demand.due(need(sibling, 60, true, null));
    demand.acquisition(table);
    demand.due(need(table, 0, false, null));
    demand.unresolved(table);

    // When
    demand.record();

    // Then
    String[] reserved = {"level", "regional", "role", "calendar", "outcome", "reserved"};
    DistributionSummary calendars =
        meters.get("collection.ffvb.admission.due").tags(reserved).summary();
    assertThat(calendars.count()).isEqualTo(1);
    assertThat(calendars.totalAmount()).isEqualTo(2);
    assertThat(
            meters
                .get("collection.ffvb.admission.oldest.delay")
                .tags(reserved)
                .timer()
                .max(TimeUnit.SECONDS))
        .isEqualTo(180);
    assertThat(
            meters
                .get("collection.ffvb.standings.unresolved")
                .tag("level", "national")
                .summary()
                .totalAmount())
        .isEqualTo(1);
    assertThat(
            meters
                .get("collection.ffvb.standings.unresolved")
                .tag("level", "regional")
                .summary()
                .totalAmount())
        .isZero();
    String[] available = {"level", "national", "role", "standings", "outcome", "available"};
    assertThat(meters.get("collection.ffvb.admission.due").tags(available).summary().totalAmount())
        .isEqualTo(1);
    assertThat(meters.get("collection.ffvb.admission.oldest.delay").tags(available).timer().count())
        .isEqualTo(1);
  }

  @Test
  @DisplayName("Two seasons at one level produce one complete demand sample")
  void aggregatesSeasonsBeforePublication() {
    // Given
    FfvbAdmissionMetrics demand = new FfvbAdmissionMetrics(meters, NOW);
    Target target =
        Target.builder()
            .kind(CollectionTargetKindEnum.CALENDAR)
            .organizerReference("A")
            .lastSuccessAt(NOW.minusSeconds(30))
            .build();

    // When
    demand.sources(Map.of("A", SOURCES.get("A")));
    demand.acquisition(target);
    demand.due(need(target, 90, false, null));
    demand.sources(Map.of("A", SOURCES.get("B")));
    demand.acquisition(target);
    demand.due(need(target, 180, false, null));
    assertThat(meters.find("collection.ffvb.acquisition.age").timers()).isEmpty();
    demand.record();

    // Then
    String[] tags = {"level", "regional", "role", "calendar", "outcome", "available"};
    DistributionSummary due = meters.get("collection.ffvb.admission.due").tags(tags).summary();
    assertThat(due.count()).isEqualTo(1);
    assertThat(due.totalAmount()).isEqualTo(2);
    assertThat(
            meters
                .get("collection.ffvb.admission.oldest.delay")
                .tags(tags)
                .timer()
                .max(TimeUnit.SECONDS))
        .isEqualTo(180);
    assertThat(
            meters
                .get("collection.ffvb.acquisition.age")
                .tags("level", "regional", "role", "calendar")
                .timer()
                .count())
        .isEqualTo(2);
  }

  @Test
  @DisplayName("Retry delays preserve age without counting pending discovery or available work")
  void countsDelayedRolesAfterProjection() {
    // Given
    FfvbAdmissionMetrics metrics = new FfvbAdmissionMetrics(meters, NOW);
    metrics.sources(SOURCES);
    Target delayed =
        Target.builder()
            .scopeId(new UUID(0, 1))
            .organizerReference("A")
            .kind(CollectionTargetKindEnum.CALENDAR)
            .lastSuccessAt(NOW.minusSeconds(240))
            .build();
    Target pendingDiscovery = delayed.toBuilder().scopeId(new UUID(0, 2)).build();
    metrics.acquisition(delayed);

    // When
    metrics.due(need(delayed, 120, false, NOW.plusSeconds(60)));
    metrics.due(need(pendingDiscovery, 240, true, null));
    metrics.record();

    // Then
    String[] tags = {"level", "regional", "role", "calendar"};
    for (String outcome : List.of("available", "reserved", "delayed")) {
      assertThat(
              meters
                  .get("collection.ffvb.admission.due")
                  .tags(tags)
                  .tag("outcome", outcome)
                  .summary()
                  .totalAmount())
          .isEqualTo(outcome.equals("delayed") ? 1 : 0);
    }
    assertThat(
            meters
                .get("collection.ffvb.admission.oldest.delay")
                .tags(tags)
                .tag("outcome", "delayed")
                .timer()
                .max(TimeUnit.SECONDS))
        .isEqualTo(120);
    assertThat(
            meters.get("collection.ffvb.acquisition.age").tags(tags).timer().max(TimeUnit.SECONDS))
        .isEqualTo(240);
  }

  private Demand need(Target target, long secondsLate, boolean committed, Instant retryAt) {
    FfvbDeadline due =
        FfvbDeadline.monitoring(null, NOW.minusSeconds(secondsLate), Duration.ofHours(1));
    return new Demand(target, List.of(due), committed, retryAt);
  }

  @Test
  @DisplayName("Eligible roles retain acquisition age independently of demand and missing evidence")
  void measuresAcquisitionAge() {
    // Given
    FfvbAdmissionMetrics demand = new FfvbAdmissionMetrics(meters, NOW);
    demand.sources(SOURCES);
    Target calendar =
        Target.builder().organizerReference("A").kind(CollectionTargetKindEnum.CALENDAR).build();

    // When
    demand.acquisition(calendar);
    demand.acquisition(calendar.toBuilder().lastSuccessAt(NOW).build());
    demand.acquisition(
        calendar.toBuilder()
            .organizerReference("B")
            .lastAttemptAt(NOW)
            .lastSuccessAt(NOW.minusSeconds(90))
            .build());
    demand.acquisition(
        calendar.toBuilder()
            .kind(CollectionTargetKindEnum.STANDINGS)
            .lastSuccessAt(NOW.minusSeconds(360))
            .build());
    demand.acquisition(
        calendar.toBuilder().organizerReference("C").lastSuccessAt(NOW.plusSeconds(1)).build());
    demand.record();

    // Then
    String[] tags = {"level", "regional", "role", "calendar"};
    Timer calendars = meters.get("collection.ffvb.acquisition.age").tags(tags).timer();
    assertThat(calendars.count()).isEqualTo(2);
    assertThat(calendars.totalTime(TimeUnit.SECONDS)).isEqualTo(90);
    assertThat(meters.get("collection.ffvb.acquisition.missing").tags(tags).summary().totalAmount())
        .isOne();
    assertThat(
            meters
                .get("collection.ffvb.acquisition.age")
                .tags("level", "regional", "role", "standings")
                .timer()
                .totalTime(TimeUnit.SECONDS))
        .isEqualTo(360);
    assertThat(meters.find("collection.ffvb.acquisition.age").tag("level", "national").timer())
        .isNull();
    assertThat(
            meters
                .get("collection.ffvb.acquisition.missing")
                .tags("level", "national", "role", "calendar")
                .summary()
                .totalAmount())
        .isOne();
  }

  @Test
  @DisplayName("An evaluated level with zero demand has no artificial delay sample")
  void reportsZeroOnlyForEvaluatedLevels() {
    // Given
    FfvbAdmissionMetrics demand = new FfvbAdmissionMetrics(meters, NOW);
    demand.sources(SOURCES);

    // When
    demand.record();

    // Then
    assertThat(meters.find("collection.ffvb.admission.due").summaries())
        .hasSize(12)
        .allSatisfy(
            summary -> {
              assertThat(summary.count()).isEqualTo(1);
              assertThat(summary.totalAmount()).isZero();
            });
    assertThat(meters.find("collection.ffvb.admission.oldest.delay").timers()).isEmpty();
  }

  @Test
  @DisplayName("A timed suspension reports the later wait across evaluations")
  void measuresTimedHold() {
    // Given
    FfvbDispatchMetrics metrics = new FfvbDispatchMetrics();
    metrics.bindTo(meters);
    Instant release = NOW.plusSeconds(60);
    FfvbAccess.Status held =
        new FfvbAccess.Status(
            NOW.plusSeconds(14), 3, false, FfvbHoldEnum.RATE_LIMITED, release, false);

    // When
    metrics.evaluated(new ReadFfvbDemand.Evaluation(NOW, null, held, List.of(), List.of()));

    // Then
    assertThat(meters.get("collection.ffvb.evaluation.available").gauge().value()).isOne();
    assertThat(meters.get("collection.ffvb.access.next.start.time").gauge().value())
        .isEqualTo(release.getEpochSecond());
    assertThat(
            meters.get("collection.ffvb.access.hold").tag("reason", "rate-limited").gauge().value())
        .isOne();
    assertThat(
            meters
                .get("collection.ffvb.access.hold")
                .tag("reason", "access-denied")
                .gauge()
                .value())
        .isZero();
  }

  @Test
  @DisplayName("An unavailable evaluation preserves last success without reporting idle work")
  void distinguishesUnknownEvaluation() {
    // Given
    FfvbDispatchMetrics metrics = new FfvbDispatchMetrics();
    metrics.bindTo(meters);
    assertThat(meters.get("collection.ffvb.evaluation.last.success.time").gauge().value()).isNaN();
    FfvbAccess.Status held =
        new FfvbAccess.Status(NOW.plusSeconds(14), 5, false, FfvbHoldEnum.REVIEW, null, false);
    metrics.evaluated(new ReadFfvbDemand.Evaluation(NOW, null, held, List.of(), List.of()));
    assertThat(meters.get("collection.ffvb.access.next.start.time").gauge().value()).isNaN();

    // When
    metrics.unavailable();

    // Then
    assertThat(meters.get("collection.ffvb.evaluation.last.success.time").gauge().value())
        .isEqualTo(NOW.getEpochSecond());
    assertThat(meters.get("collection.ffvb.evaluation.available").gauge().value()).isZero();
    assertThat(meters.get("collection.ffvb.access.hold").gauges())
        .hasSize(FfvbHoldEnum.values().length)
        .allSatisfy(gauge -> assertThat(gauge.value()).isNaN());
    assertThat(meters.find("collection.ffvb.admission.due").summaries()).isEmpty();
  }

  @Test
  @DisplayName("An unavailable registry cannot block selection")
  void toleratesUnavailableRegistry() {
    // Given
    meters
        .config()
        .onMeterAdded(
            meter -> {
              throw new IllegalStateException();
            });
    FfvbAdmissionMetrics demand = new FfvbAdmissionMetrics(meters, NOW);
    demand.sources(SOURCES);
    Target target =
        Target.builder()
            .organizerReference("A")
            .kind(CollectionTargetKindEnum.CALENDAR)
            .lastSuccessAt(NOW)
            .build();

    // When / Then
    assertThatCode(() -> demand.acquisition(target)).doesNotThrowAnyException();
    assertThatCode(demand::record).doesNotThrowAnyException();
    assertThatCode(() -> new FfvbDispatchMetrics().bindTo(meters)).doesNotThrowAnyException();
  }
}
