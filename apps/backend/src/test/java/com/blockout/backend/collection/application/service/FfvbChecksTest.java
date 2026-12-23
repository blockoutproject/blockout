package com.blockout.backend.collection.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.backend.collection.application.service.FfvbChecks.Check;
import com.blockout.backend.collection.application.service.FfvbChecks.Pending;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("FFVB post-final checks")
class FfvbChecksTest {
  private static final Instant FIRST = Instant.parse("2026-03-08T16:00:24Z");

  @Test
  @DisplayName("Finals three minutes apart retain both calendar checks after the table changes")
  void preservesBothConfirmations() {
    // Given
    Pending resolved = new Pending(null, Set.of(FIRST, FIRST.plus(Duration.ofMinutes(3))));
    Instant firstCheck = FIRST.plus(Duration.ofMinutes(4));
    Instant secondCheck = FIRST.plus(Duration.ofMinutes(7));

    // When / Then
    assertThat(resolved.next(CollectionTargetKindEnum.CALENDAR, firstCheck.minusSeconds(1)))
        .isEqualTo(new Check(firstCheck, Duration.ofMinutes(4)));
    assertThat(resolved.next(CollectionTargetKindEnum.CALENDAR, firstCheck))
        .isEqualTo(new Check(secondCheck, Duration.ofMinutes(4)));
    assertThat(resolved.next(CollectionTargetKindEnum.CALENDAR, secondCheck)).isNull();
    assertThat(resolved.next(CollectionTargetKindEnum.STANDINGS, null)).isNull();
  }

  @Test
  @DisplayName("A table attempt covers all elapsed checks without shifting later checks")
  void coalescesElapsedChecks() {
    // Given
    Pending pending = new Pending(FIRST, Set.of(FIRST, FIRST.plus(Duration.ofMinutes(3))));
    Instant firstCheck = FIRST.plus(Duration.ofMinutes(4));
    Instant secondCheck = FIRST.plus(Duration.ofMinutes(12));
    Instant lastCheck = FIRST.plus(Duration.ofMinutes(30));

    // When / Then
    assertThat(pending.next(CollectionTargetKindEnum.STANDINGS, null))
        .isEqualTo(new Check(firstCheck, Duration.ofMinutes(4)));
    assertThat(pending.next(CollectionTargetKindEnum.STANDINGS, firstCheck))
        .isEqualTo(new Check(secondCheck, Duration.ofMinutes(8)));
    assertThat(pending.next(CollectionTargetKindEnum.STANDINGS, secondCheck.plusSeconds(30)))
        .isEqualTo(new Check(lastCheck, Duration.ofMinutes(18)));
    assertThat(pending.next(CollectionTargetKindEnum.STANDINGS, lastCheck)).isNull();
    assertThat(pending.doubtSince()).isEqualTo(FIRST);
  }
}
