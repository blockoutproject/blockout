package com.blockout.backend.access.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.accounts.application.AccountAccess;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

/** A missing account must stop the action before any permission lookup. */
@DisplayName("Current action authorization")
class ActionAuthorizationTest {
  @Test
  @DisplayName("Refuses an absent original account before reading any grant")
  void refusesAbsentAccount() {
    // Given
    UUID accountId = UUID.fromString("00000000-0000-4000-8000-000000000152");
    PermissionStore store = mock(PermissionStore.class);
    AccountAccess accounts = mock(AccountAccess.class);
    ActionAuthorization authorization =
        new ActionAuthorization(accounts, new CurrentPermissions(store));
    when(accounts.lock(accountId)).thenReturn(false);

    // When / Then
    assertThatThrownBy(() -> authorization.require(accountId, Permission.MANAGE_MAINTENANCE))
        .isInstanceOf(AccessDeniedException.class);
    verifyNoInteractions(store);
  }
}
