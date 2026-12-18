package com.blockout.backend.sporting.application.source;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.ResultStateEnum;
import com.blockout.backend.sporting.application.model.CatalogObservation;
import com.blockout.backend.sporting.application.model.MatchObservation.Result;
import com.blockout.backend.sporting.domain.MatchFacts.SetScore;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

@DisplayName("Sporting source conventions")
class SportingSourceTest {
  @ParameterizedTest
  @CsvSource({
    "FFVB, 3/F, FINAL",
    "FFVB, P/1, FINAL",
    "FFVB, 4/P,",
    "LNV, F, UNCONFIRMED",
    "LNV, P/2, UNCONFIRMED",
    "LNV, 3/F, UNCONFIRMED",
    "LNV, 4/P, UNCONFIRMED",
    "LNV, F/P, UNCONFIRMED",
    "LNV, UNKNOWN,"
  })
  @DisplayName("Only qualified administrative verdicts upgrade an older collector's finality")
  void interpretsUnconfirmedNotation(
      CollectionProviderEnum provider, String notation, ResultStateEnum state) {
    // Given
    Result proposal = new Result(ResultStateEnum.UNCONFIRMED, null, null, notation);

    // When
    Result accepted = SportingSource.of(provider).interpret(proposal);

    // Then
    assertThat(accepted).isEqualTo(state == null ? null : new Result(state, null, null, notation));
  }

  @ParameterizedTest
  @EnumSource(CollectionProviderEnum.class)
  @DisplayName("Rejects mixed numeric and special results even for recognized notation")
  void rejectsMixedResult(CollectionProviderEnum provider) {
    // Given
    Result mixed = new Result(ResultStateEnum.FINAL, 3, 0, "3/F");

    // When / Then
    assertThat(SportingSource.of(provider).interpret(mixed)).isNull();
  }

  @Test
  @DisplayName("An LNV verdict neither retains played points nor awards administrative points")
  void omitsPointsForProfessionalVerdict() {
    // Given
    SportingSource source = SportingSource.of(CollectionProviderEnum.LNV);
    Result result = new Result(ResultStateEnum.FINAL, null, null, "2/P");

    // When / Then
    assertThat(source.compatible(result, List.of(new SetScore(25, 16)))).isFalse();
    assertThat(source.awardedSets(result.specialLabel())).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({"FFVB,135,135,193", "LNV,135,135,194", "LNV,139,135,193", "LNV,135,139,193"})
  @DisplayName("Rejects phase labels outside the admitted championship and observed groups")
  void refusesUnattributablePhase(
      CollectionProviderEnum provider, String pack, String competition, String label) {
    // Given
    CatalogObservation.Binding binding =
        new CatalogObservation.Binding(
            UUID.fromString("00000000-0000-4000-8000-000000000001"),
            UUID.fromString("00000000-0000-4000-8000-000000000002"),
            provider,
            "135");
    CatalogObservation.Pool pool =
        new CatalogObservation.Pool(pack, competition, "193", null, "310", null, null, "Group A");
    CatalogObservation observation =
        new CatalogObservation(null, true, List.of(pool), Map.of(label, "First phase"));

    // When / Then
    assertThat(SportingSource.of(provider).acceptsCatalog(binding, observation)).isFalse();
  }
}
