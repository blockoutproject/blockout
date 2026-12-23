package com.blockout.backend.collection.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Map;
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
    FfvbAdmissionMetrics demand = new FfvbAdmissionMetrics(meters, NOW, SOURCES);
    Target calendar =
        Target.builder().organizerReference("A").kind(CollectionTargetKindEnum.CALENDAR).build();
    Target table =
        Target.builder().organizerReference("C").kind(CollectionTargetKindEnum.STANDINGS).build();
    demand.due(calendar, false, NOW.minusSeconds(180));
    demand.due(calendar.toBuilder().organizerReference("B").build(), false, NOW.minusSeconds(60));
    demand.due(table, true, NOW);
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
  @DisplayName("Eligible roles retain acquisition age independently of demand and missing evidence")
  void measuresAcquisitionAge() {
    // Given
    FfvbAdmissionMetrics demand = new FfvbAdmissionMetrics(meters, NOW, SOURCES);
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
    FfvbAdmissionMetrics demand = new FfvbAdmissionMetrics(meters, NOW, SOURCES);

    // When
    demand.record();

    // Then
    assertThat(meters.find("collection.ffvb.admission.due").summaries())
        .hasSize(8)
        .allSatisfy(
            summary -> {
              assertThat(summary.count()).isEqualTo(1);
              assertThat(summary.totalAmount()).isZero();
            });
    assertThat(meters.find("collection.ffvb.admission.oldest.delay").timers()).isEmpty();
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
    FfvbAdmissionMetrics demand = new FfvbAdmissionMetrics(meters, NOW, SOURCES);
    Target target =
        Target.builder()
            .organizerReference("A")
            .kind(CollectionTargetKindEnum.CALENDAR)
            .lastSuccessAt(NOW)
            .build();

    // When / Then
    assertThatCode(() -> demand.acquisition(target)).doesNotThrowAnyException();
    assertThatCode(demand::record).doesNotThrowAnyException();
  }
}
