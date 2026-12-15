package com.blockout.backend.access.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.blockout.backend.access.domain.MaintenanceRequiredException;
import com.blockout.backend.access.domain.MaintenanceSettings;
import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.accounts.application.AccountAccess;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;

/** Direct F12 admission decisions; transaction and PostgreSQL freshness have separate evidence. */
@DisplayName("Ordinary maintenance admission")
class MaintenanceAdmissionTest {
  private static final UUID ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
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

  @Test
  @DisplayName("Keeps explicit bypass subject to the current account grant")
  void rechecksBypassGrant() {
    // Given
    when(settings.maintenance()).thenReturn(new MaintenanceSettings(true, "Maintenance", null));
    when(accounts.currentId("https://identity.example.invalid/", "synthetic-subject"))
        .thenReturn(Optional.of(ID));
    assertThat(
            admission.requireOrdinaryAccess(
                "https://identity.example.invalid/", "synthetic-subject", true))
        .contains(ID);

    doThrow(new AccessDeniedException("Refused"))
        .when(authorization)
        .require(ID, Permission.BYPASS_MAINTENANCE);

    // When / Then
    assertThatThrownBy(
            () ->
                admission.requireOrdinaryAccess(
                    "https://identity.example.invalid/", "synthetic-subject", true))
        .isInstanceOf(AccessDeniedException.class);
  }

  @Test
  @DisplayName("Refuses anonymous explicit bypass during maintenance")
  void refusesGuestBypass() {
    // Given
    when(settings.maintenance()).thenReturn(new MaintenanceSettings(true, "Maintenance", null));

    // When / Then
    assertThatThrownBy(() -> admission.requireOrdinaryAccess(null, null, true))
        .isInstanceOf(AccessDeniedException.class);
  }

  @Test
  @DisplayName("Refuses an ordinary guest while maintenance is active")
  void refusesOrdinaryGuest() {
    // Given
    when(settings.maintenance()).thenReturn(new MaintenanceSettings(true, "Maintenance", null));

    // When / Then
    assertThatThrownBy(() -> admission.requireOrdinaryAccess(null, null, false))
        .isInstanceOf(MaintenanceRequiredException.class);
  }
}
