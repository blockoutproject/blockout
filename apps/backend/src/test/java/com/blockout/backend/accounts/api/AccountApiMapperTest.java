package com.blockout.backend.accounts.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.accounts.domain.Account;
import com.blockout.backend.generated.mobile.model.AccountPermissionsResponse;
import com.blockout.backend.generated.mobile.model.AccountResponse;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.mapstruct.factory.Mappers;

/** Verifies the actual generated account representation and its shared capability mapping. */
@DisplayName("Account response mapping")
class AccountApiMapperTest {
  private final AccountApiMapper mapper = Mappers.getMapper(AccountApiMapper.class);

  @ParameterizedTest
  @EnumSource(Permission.class)
  @NullSource
  @DisplayName("Maps only the assigned capability and keeps ordinary accounts unprivileged")
  void mapsIndependentCapability(Permission assigned) {
    // Given
    Set<Permission> grants = assigned == null ? Set.of() : Set.of(assigned);

    // When
    AccountResponse profile = mapper.toDto(account(), false, grants);

    // Then
    assertThat(profile.getHasPhoto()).isFalse();
    AccountPermissionsResponse result = profile.getPermissions();
    assertThat(result.getManageMaintenance()).isEqualTo(assigned == Permission.MANAGE_MAINTENANCE);
    assertThat(result.getManageApplicationVersions())
        .isEqualTo(assigned == Permission.MANAGE_APPLICATION_VERSIONS);
    assertThat(result.getBypassMaintenance()).isEqualTo(assigned == Permission.BYPASS_MAINTENANCE);
    assertThat(result.getManageSportingPresentation())
        .isEqualTo(assigned == Permission.MANAGE_SPORTING_PRESENTATION);
    assertThat(result.getManageSportingClassification())
        .isEqualTo(assigned == Permission.MANAGE_SPORTING_CLASSIFICATION);
    assertThat(result.getManageDivisionLifecycle())
        .isEqualTo(assigned == Permission.MANAGE_DIVISION_LIFECYCLE);
    assertThat(result.getManageCollection()).isEqualTo(assigned == Permission.MANAGE_COLLECTION);
    assertThat(result.getModerateStreamLinks())
        .isEqualTo(assigned == Permission.MODERATE_STREAM_LINKS);
    assertThat(result.getManageAnnouncements())
        .isEqualTo(assigned == Permission.MANAGE_ANNOUNCEMENTS);
  }

  @Test
  @DisplayName("Preserves profile identity and accepted photo presence")
  void mapsCurrentProfile() {
    // Given
    Account account = account();

    // When
    AccountResponse result =
        mapper.toDto(
            account, true, Set.of(Permission.MANAGE_MAINTENANCE, Permission.BYPASS_MAINTENANCE));

    // Then
    assertThat(result.getAccountId()).isEqualTo(account.id());
    assertThat(result.getUsername()).isEqualTo(account.username());
    assertThat(result.getEmail()).isEqualTo(account.email());
    assertThat(result.getHasPhoto()).isTrue();
    assertThat(result.getPermissions().getManageMaintenance()).isTrue();
    assertThat(result.getPermissions().getBypassMaintenance()).isTrue();
    assertThat(result.getPermissions().getManageApplicationVersions()).isFalse();
  }

  private static Account account() {
    return new Account(
        UUID.fromString("00000000-0000-4000-8000-000000000152"),
        "https://identity.example.invalid/",
        "auth0|mapper",
        "Player_152",
        "player@example.invalid");
  }
}
