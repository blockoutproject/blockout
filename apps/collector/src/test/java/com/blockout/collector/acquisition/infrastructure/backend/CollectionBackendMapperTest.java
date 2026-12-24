package com.blockout.collector.acquisition.infrastructure.backend;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.collector.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.collector.generated.ingestion.model.CollectionStageEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetInternalResponse;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.CompleteCollectionCycleInternalRequest;
import com.blockout.collector.generated.ingestion.model.FfvbComparisonEnum;
import com.blockout.collector.generated.ingestion.model.RecordCollectionResultInternalRequest;
import com.blockout.collector.generated.ingestion.model.SportFormatEnum;
import com.blockout.collector.generated.ingestion.model.SportGenderEnum;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Exercises generated mapping of acquisition context and completion requests. */
@DisplayName("Collection transport mapping")
class CollectionBackendMapperTest {
  private final CollectionBackendMapper mapper = new CollectionBackendMapperImpl();

  @Test
  @DisplayName("Preserves exact admitted provider references without repeating backend selection")
  void preservesProviderContext() {
    // Given
    UUID poolId = UUID.fromString("00000000-0000-4000-8000-000000000521");
    UUID bindingId = UUID.fromString("00000000-0000-4000-8000-000000000522");
    URI url =
        URI.create(
            "https://www.ffvbbeach.org/ffvbapp/resu/vbspo_calendrier.php?codent=ABCD&po=001");
    CollectionTargetInternalResponse source =
        new CollectionTargetInternalResponse()
            .scopeId(poolId)
            .kind(CollectionTargetKindEnum.CALENDAR)
            .sourceBindingId(bindingId)
            .url(url)
            .seasonLabel("2026/2027")
            .competitionReference("001")
            .packReference("002")
            .poolReference("003")
            .tourReference("01")
            .groupReference("04")
            .poolId(poolId)
            .provider(CollectionProviderEnum.FFVB)
            .fastWindowEndsAt(OffsetDateTime.parse("2026-10-24T21:00:00+02:00"))
            .dueAt(OffsetDateTime.parse("2026-10-24T20:01:00+02:00"))
            .intervalMinutes(1)
            .active(true)
            .organizerReference("ABCD")
            .divisionId(UUID.fromString("00000000-0000-4000-8000-000000000523"))
            .format(SportFormatEnum._6X6)
            .gender(SportGenderEnum.FEMALE)
            .lastAttemptAt(OffsetDateTime.parse("2026-10-24T20:00:00Z"))
            .lastSuccessAt(OffsetDateTime.parse("2026-10-24T19:00:00Z"));

    // When
    CollectionBackend.Target target = mapper.toView(source);

    // Then
    assertThat(target.scopeId()).isEqualTo(poolId);
    assertThat(target.kind()).isEqualTo(CollectionTargetKindEnum.CALENDAR);
    assertThat(target.sourceBindingId()).isEqualTo(bindingId);
    assertThat(target.url()).isEqualTo(url);
    assertThat(target.seasonLabel()).isEqualTo("2026/2027");
    assertThat(target.competitionReference()).isEqualTo("001");
    assertThat(target.poolReference()).isEqualTo("003");
    assertThat(target.tourReference()).isEqualTo("01");
    assertThat(target.groupReference()).isEqualTo("04");
    assertThat(target.poolId()).isEqualTo(poolId);
    assertThat(target.provider()).isEqualTo(CollectionProviderEnum.FFVB);
    assertThat(target.fastWindowEndsAt()).isEqualTo(Instant.parse("2026-10-24T19:00:00Z"));
    assertThat(target.dueAt()).isEqualTo(Instant.parse("2026-10-24T18:01:00Z"));
    assertThat(target.intervalMinutes()).isOne();
    assertThat(target.active()).isTrue();
    assertThat(target.organizerReference()).isEqualTo("ABCD");
  }

  @Test
  @DisplayName("Preserves current locality revision and exact postal context for geocoding")
  void preservesCurrentLocality() {
    // Given
    UUID clubId = UUID.fromString("00000000-0000-4000-8000-000000000524");
    CollectionTargetInternalResponse source =
        new CollectionTargetInternalResponse()
            .scopeId(clubId)
            .kind(CollectionTargetKindEnum.GEOCODING)
            .clubId(clubId)
            .clubReference("00042")
            .localityRevision("revision-0003")
            .municipality("Saint-Étienne")
            .postalCode("01000");

    // When
    CollectionBackend.Target target = mapper.toView(source);

    // Then
    assertThat(target.scopeId()).isEqualTo(clubId);
    assertThat(target.kind()).isEqualTo(CollectionTargetKindEnum.GEOCODING);
    assertThat(target.fastWindowEndsAt()).isNull();
    assertThat(target.dueAt()).isNull();
    assertThat(target.intervalMinutes()).isNull();
    assertThat(target.active()).isNull();
    assertThat(target.clubId()).isEqualTo(clubId);
    assertThat(target.clubReference()).isEqualTo("00042");
    assertThat(target.localityRevision()).isEqualTo("revision-0003");
    assertThat(target.municipality()).isEqualTo("Saint-Étienne");
    assertThat(target.postalCode()).isEqualTo("01000");
  }

  @Test
  @DisplayName("Only the integration result carries the verified pair to the acquisition backend")
  void mapsVerifiedPublication() {
    // Given
    UUID scope = UUID.fromString("00000000-0000-4000-8000-000000000522");
    UUID pool = UUID.fromString("00000000-0000-4000-8000-000000000521");
    URI individual = URI.create("https://example.org/calendar?poule=A");
    URI shared = URI.create("https://example.org/calendar?division=DIV");
    CollectionBackend.Result acquisition =
        new CollectionBackend.Result(
            scope,
            CollectionStageEnum.DISCOVERY,
            CollectionPhaseEnum.ACQUISITION,
            1,
            Instant.EPOCH,
            CollectionOutcomeEnum.SUCCESS,
            null,
            null,
            1L,
            null);
    CollectionBackend.Result integration =
        new CollectionBackend.Result(
            scope,
            CollectionStageEnum.DISCOVERY,
            CollectionPhaseEnum.INTEGRATION,
            1,
            Instant.EPOCH,
            CollectionOutcomeEnum.SUCCESS,
            null,
            null,
            1L,
            0L,
            null,
            List.of(
                new CollectionBackend.Publication(
                    pool,
                    individual,
                    shared,
                    FfvbComparisonEnum.CONFIRMED,
                    FfvbComparisonEnum.CONFIRMED)));

    // When
    RecordCollectionResultInternalRequest read = mapper.toDto(acquisition);
    RecordCollectionResultInternalRequest accepted = mapper.toDto(integration);

    // Then
    assertThat(read.getSharedPublications()).isNull();
    assertThat(accepted.getSharedPublications())
        .singleElement()
        .satisfies(
            pair -> {
              assertThat(pair.getPoolId()).isEqualTo(pool);
              assertThat(pair.getIndividualUrl()).isEqualTo(individual);
              assertThat(pair.getSharedUrl()).isEqualTo(shared);
              assertThat(pair.getCalendar()).isEqualTo(FfvbComparisonEnum.CONFIRMED);
              assertThat(pair.getStandings()).isEqualTo(FfvbComparisonEnum.CONFIRMED);
            });
  }

  @Test
  @DisplayName("Writes a completion instant as a UTC transport timestamp")
  void writesUtcCompletion() {
    // Given
    Instant completedAt = Instant.parse("2026-10-24T22:30:15.123456789Z");

    // When
    CompleteCollectionCycleInternalRequest completion = mapper.toDto(completedAt);

    // Then
    assertThat(completion.getCompletedAt())
        .isEqualTo(OffsetDateTime.parse("2026-10-24T22:30:15.123456789Z"));
    assertThat(completion.getCompletedAt().getOffset()).isEqualTo(ZoneOffset.UTC);
  }
}
