package com.blockout.backend.contributions.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.blockout.backend.sporting.application.service.MatchContributionAccess;
import com.blockout.backend.sporting.application.service.ReadSportingData;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Contribution reporting")
class ReportContributionTest {
  @ParameterizedTest(name = "[{index}] missing or blank reason")
  @NullAndEmptySource
  @ValueSource(strings = {" ", "\u00a0\u202f", " \ufeff ", "\u00a0\u001c\u202f"})
  @DisplayName("Rejects an absent or blank reason before looking up the version")
  void refusesMissingOrBlankReason(String reason) {
    // Given
    UUID reporter = new UUID(0, 1);
    UUID version = new UUID(0, 2);
    ContributionStore store = mock(ContributionStore.class);
    ReportContribution reporting =
        new ReportContribution(
            store,
            mock(MatchContributionAccess.class),
            mock(ReadSportingData.class),
            mock(ContributionAccountLocks.class),
            Clock.systemUTC());

    // When / Then
    assertThatThrownBy(() -> reporting.report(reporter, version, reason))
        .isInstanceOf(ReportContribution.InvalidReason.class);
    verifyNoInteractions(store);
  }
}
