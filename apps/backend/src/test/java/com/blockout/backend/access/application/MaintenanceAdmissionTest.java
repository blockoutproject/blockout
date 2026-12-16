package com.blockout.backend.access.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.blockout.backend.access.domain.MaintenanceSettings;
import com.blockout.backend.accounts.application.AccountAccess;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;

/** Direct F12 admission decisions; transaction and PostgreSQL freshness have separate evidence. */
@DisplayName("Ordinary maintenance admission")
class MaintenanceAdmissionTest {
  private final AccessSettingsStore settings = mock(AccessSettingsStore.class);
  private final AccountAccess accounts = mock(AccountAccess.class);
  private final ActionAuthorization authorization = mock(ActionAuthorization.class);
  private final MaintenanceAdmission admission =
      new MaintenanceAdmission(
          settings, accounts, authorization, mock(PlatformTransactionManager.class));

  @ParameterizedTest(name = "Bypass requested = {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("Ignores bypass intent and skips account checks while maintenance is inactive")
  void admitsGuest(boolean bypass) {
    // Given
    when(settings.maintenance()).thenReturn(new MaintenanceSettings(false, "Prepared", null));

    // When
    Optional<UUID> result = admission.requireOrdinaryAccess(null, null, bypass);

    // Then
    assertThat(result).isEmpty();
    verifyNoInteractions(accounts, authorization);
  }
}
