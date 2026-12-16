package com.blockout.backend.following.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.access.domain.MaintenanceSettings;
import com.blockout.backend.access.domain.Permission;
import com.blockout.backend.following.application.FollowContext.Target;
import com.blockout.backend.following.application.FollowContext.TargetType;
import com.blockout.backend.following.application.FollowUnavailableTargetException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

@DisplayName("Public follower count HTTP boundary")
class FollowerCountWebMvcTest extends FollowingWebMvcFixture {
  private static final UUID TARGET = UUID.fromString("00000000-0000-4000-8000-000000000002");

  @ParameterizedTest
  @CsvSource({"team,9007199254740991", "pool,0"})
  @DisplayName("Reads a public count without resolving a private account or grants")
  void publicCount(String kind, long count) throws Exception {
    // Given
    when(counts.read(target(kind))).thenReturn(count);

    // When
    ResultActions response = mvc.perform(get(path(kind)));

    // Then
    response
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.count").value(count))
        .andExpect(jsonPath("$.accounts").doesNotExist())
        .andExpect(jsonPath("$.followers").doesNotExist());
    verify(counts).read(target(kind));
    verifyNoInteractions(accounts, permissions, state, options, lists, calendars);
  }

  @Test
  @DisplayName("Hides unavailable targets without an invented zero")
  void unavailableTarget() throws Exception {
    // Given
    when(counts.read(target("team"))).thenThrow(new FollowUnavailableTargetException());

    // When
    ResultActions response = mvc.perform(get(path("team")));

    // Then
    response
        .andExpect(status().isNotFound())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.count").doesNotExist())
        .andExpect(jsonPath("$.detail").doesNotExist());
  }

  @Test
  @DisplayName("Returns unavailable on storage failure without an invented zero")
  void failedRead() throws Exception {
    // Given
    when(counts.read(target("pool")))
        .thenThrow(new DataAccessResourceFailureException("private diagnostic"));

    // When
    ResultActions response = mvc.perform(get(path("pool")));

    // Then
    response
        .andExpect(status().isServiceUnavailable())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.count").doesNotExist())
        .andExpect(jsonPath("$.detail").doesNotExist());
  }

  @Test
  @DisplayName("Requires authenticated current grants for an explicit maintenance bypass")
  void explicitBypass() throws Exception {
    // Given
    when(settings.maintenance()).thenReturn(new MaintenanceSettings(true, "Pause", null));
    when(accounts.currentId(ISSUER, "subject")).thenReturn(Optional.of(ACCOUNT));
    when(accounts.lock(ACCOUNT)).thenReturn(true);
    when(permissions.findByAccountId(ACCOUNT)).thenReturn(Set.of(Permission.BYPASS_MAINTENANCE));
    when(transactions.getTransaction(any(TransactionDefinition.class)))
        .thenReturn(new SimpleTransactionStatus());
    when(counts.read(target("pool"))).thenReturn(7L);

    // When
    ResultActions blocked = mvc.perform(get(path("pool")));

    // Then
    blocked.andExpect(status().isServiceUnavailable());
    verifyNoInteractions(counts, accounts);

    // When
    ResultActions allowed =
        mvc.perform(get(path("pool")).with(mobile()).header("Blockout-Maintenance-Bypass", "true"));

    // Then
    allowed.andExpect(status().isOk()).andExpect(jsonPath("$.count").value(7));
  }

  @Test
  @DisplayName("Rejects a bypass without a current grant")
  void rejectsUnprivilegedBypass() throws Exception {
    // Given
    when(settings.maintenance()).thenReturn(new MaintenanceSettings(true, "Pause", null));
    when(accounts.currentId(ISSUER, "subject")).thenReturn(Optional.of(ACCOUNT));
    when(accounts.lock(ACCOUNT)).thenReturn(true);
    when(permissions.findByAccountId(ACCOUNT)).thenReturn(Set.of());
    when(transactions.getTransaction(any(TransactionDefinition.class)))
        .thenReturn(new SimpleTransactionStatus());

    // When
    ResultActions response =
        mvc.perform(get(path("team")).with(mobile()).header("Blockout-Maintenance-Bypass", "true"));

    // Then
    response.andExpect(status().isForbidden());
    verifyNoInteractions(counts);
  }

  /**
   * Builds an exact typed sporting identity without a private account selector.
   *
   * @param kind scenario's team or pool route kind
   * @return the public target passed to the application reader
   */
  private Target target(String kind) {
    return new Target(kind.equals("team") ? TargetType.TEAM : TargetType.POOL, TARGET);
  }

  /**
   * Returns the canonical generated public count route.
   *
   * @param kind scenario's team or pool route kind
   * @return the exact count resource path
   */
  private String path(String kind) {
    return "/" + kind + "s/" + TARGET + "/follower-count";
  }
}
