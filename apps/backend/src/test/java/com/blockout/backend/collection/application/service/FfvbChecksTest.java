package com.blockout.backend.collection.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.backend.collection.application.service.FfvbChecks.Check;
import com.blockout.backend.collection.application.service.FfvbChecks.Pending;
import com.blockout.backend.collection.infrastructure.persistence.FfvbCheckEntity;
import com.blockout.backend.collection.infrastructure.persistence.FfvbCheckRepository;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.SportingPublicationChange;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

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
  @DisplayName("A useful table read covers elapsed checks without shifting later checks")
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

  @ParameterizedTest(name = "Useful table read at +30 = {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("Only a verified last table check lets a correction open a new episode")
  void preservesUnverifiedChecks(boolean verified) {
    // Given
    UUID cycle = new UUID(0, 1);
    UUID pool = new UUID(0, 2);
    FfvbCheckEntity state = new FfvbCheckEntity(pool, FIRST);
    FfvbCheckRepository repository = Mockito.mock(FfvbCheckRepository.class);
    Mockito.when(repository.findById(pool)).thenReturn(Optional.of(state));
    Instant lastCheck = FIRST.plus(Duration.ofMinutes(30));
    Mockito.when(repository.lastVerifiedStart(cycle, pool, CollectionStageEnum.STANDINGS))
        .thenReturn(verified ? lastCheck : lastCheck.minusSeconds(1));
    Instant correction = lastCheck.plusSeconds(5);
    FfvbChecks checks = new FfvbChecks(repository);

    // When
    checks.record(
        new SportingPublicationChange(
            CollectionProviderEnum.FFVB,
            pool,
            new MatchObservation.Context(cycle, 2, correction, null),
            SportingPublicationChange.Kind.FINAL_RESULT));

    // Then
    assertThat(state.getDoubtSince()).isEqualTo(verified ? correction : FIRST);
    assertThat(state.getFinalChanges()).containsExactlyInAnyOrder(FIRST, correction);
  }

  @Test
  @DisplayName("A consolidation completed after +4 cannot cover a check due after the GET")
  void retainsCheckAcrossLateExport() {
    // Given
    UUID cycle = new UUID(0, 1);
    UUID pool = new UUID(0, 2);
    FfvbCheckEntity state = new FfvbCheckEntity(pool, FIRST);
    FfvbCheckRepository repository = Mockito.mock(FfvbCheckRepository.class);
    Mockito.when(repository.findById(pool)).thenReturn(Optional.of(state));
    Instant due = FIRST.plus(Duration.ofMinutes(4));
    Mockito.when(repository.lastVerifiedStart(cycle, pool, CollectionStageEnum.CALENDAR))
        .thenReturn(due.minusSeconds(1));
    Instant correction = due.plusSeconds(10);
    FfvbChecks checks = new FfvbChecks(repository);

    // When
    checks.record(
        new SportingPublicationChange(
            CollectionProviderEnum.FFVB,
            pool,
            new MatchObservation.Context(cycle, 2, correction, null),
            SportingPublicationChange.Kind.FINAL_RESULT));

    // Then
    assertThat(state.getFinalChanges()).containsExactlyInAnyOrder(FIRST, correction);
  }
}
