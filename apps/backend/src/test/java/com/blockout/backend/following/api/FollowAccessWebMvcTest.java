package com.blockout.backend.following.api;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.access.domain.MaintenanceSettings;
import com.blockout.backend.access.domain.Permission;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

@DisplayName("Following original owner admission")
class FollowAccessWebMvcTest extends FollowingWebMvcFixture {
  private static final String OTHER_ID = "00000000-0000-4000-8000-000000000002";
  private static final UUID REPLACEMENT = UUID.fromString(OTHER_ID);
  private static final String PATH = "/accounts/" + ACCOUNT + "/team-follows/" + REPLACEMENT;

  @BeforeEach
  void transactionsForBypass() {
    when(transactions.getTransaction(ArgumentMatchers.any(TransactionDefinition.class)))
        .thenAnswer(invocation -> new SimpleTransactionStatus());
  }

  @Test
  @DisplayName("Admits the usable original UUID without entitlement conditions")
  void admitsOriginal() throws Exception {
    // Given
    when(accounts.currentId(ISSUER, "subject")).thenReturn(Optional.of(ACCOUNT));

    // When
    ResultActions response = mvc.perform(get(PATH).with(mobile()));

    // Then
    response.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
    verifyNoInteractions(permissions);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = OTHER_ID)
  @DisplayName("Hides an absent or different original owner even with an administrator claim")
  void refusesUnavailableOriginal(UUID currentAccount) throws Exception {
    // Given
    when(accounts.currentId(ISSUER, "subject")).thenReturn(Optional.ofNullable(currentAccount));

    // When
    ResultActions response = mvc.perform(get(PATH).with(administrator()));

    // Then
    response
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:not-found"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "team-follows/" + OTHER_ID,
        "pool-follows",
        "follow-options",
        "matches?category=upcoming&timeZone=Europe/Paris"
      })
  @DisplayName("Rejects guests before any private owner lookup")
  void rejectsPrivateGuest(String route) throws Exception {
    // Given
    String path = "/accounts/" + ACCOUNT + "/" + route;

    // When
    ResultActions response = mvc.perform(get(path));

    // Then
    response.andExpect(status().isUnauthorized());
    verifyNoInteractions(accounts, permissions, state, lists, options, calendars);
  }

  @Test
  @DisplayName("Reports an unavailable private profile without exposing diagnostics")
  void reportsUnavailableProfile() throws Exception {
    // Given
    when(accounts.currentId(ISSUER, "subject"))
        .thenThrow(new DataAccessResourceFailureException("Private fixture"));

    // When
    ResultActions response = mvc.perform(get(PATH).with(mobile()));

    // Then
    response
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.detail").doesNotExist());
  }

  @ParameterizedTest
  @ValueSource(strings = {"team-follows/" + OTHER_ID, "team-follows", "follow-options"})
  @DisplayName("Refuses collector credentials at the mobile security boundary")
  void refusesCollector(String route) throws Exception {
    // Given
    String path = "/accounts/" + ACCOUNT + "/" + route;

    // When
    ResultActions response =
        mvc.perform(get(path).with(jwt().jwt(token -> token.claim("azp", "collector-test"))));

    // Then
    response
        .andExpect(status().isForbidden())
        .andExpect(header().string("Cache-Control", "no-store"));
    verifyNoInteractions(accounts, permissions, state, lists, options, calendars);
  }

  @Test
  @DisplayName("Requires explicit current bypass before ordinary following access")
  void requiresBypass() throws Exception {
    // Given
    when(settings.maintenance()).thenReturn(new MaintenanceSettings(true, "Pause", null));
    when(accounts.currentId(ISSUER, "subject")).thenReturn(Optional.of(ACCOUNT));
    when(accounts.lock(ACCOUNT)).thenReturn(true);
    when(permissions.findByAccountId(ACCOUNT)).thenReturn(Set.of(Permission.BYPASS_MAINTENANCE));

    // When
    ResultActions response = mvc.perform(get(PATH).with(mobile()));

    ResultActions bypass =
        mvc.perform(get(PATH).header("Blockout-Maintenance-Bypass", "true").with(mobile()));

    // Then
    response
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:maintenance"));
    bypass.andExpect(status().isOk());
  }

  @Test
  @DisplayName("Bypass never authorizes another original lifecycle")
  void keepsBypassOwner() throws Exception {
    // Given
    when(settings.maintenance()).thenReturn(new MaintenanceSettings(true, "Pause", null));
    when(accounts.currentId(ISSUER, "subject")).thenReturn(Optional.of(REPLACEMENT));
    when(accounts.lock(REPLACEMENT)).thenReturn(true);
    when(permissions.findByAccountId(REPLACEMENT))
        .thenReturn(Set.of(Permission.BYPASS_MAINTENANCE));

    // When
    ResultActions response =
        mvc.perform(get(PATH).header("Blockout-Maintenance-Bypass", "true").with(mobile()));

    // Then
    response.andExpect(status().isNotFound());
  }

  @Test
  @DisplayName("Bypass requires a current grant rather than an administrator claim")
  void refusesMissingGrant() throws Exception {
    // Given
    when(settings.maintenance()).thenReturn(new MaintenanceSettings(true, "Pause", null));
    when(accounts.currentId(ISSUER, "subject")).thenReturn(Optional.of(ACCOUNT));
    when(accounts.lock(ACCOUNT)).thenReturn(true);
    when(permissions.findByAccountId(ACCOUNT)).thenReturn(Set.of());

    // When
    ResultActions response =
        mvc.perform(get(PATH).header("Blockout-Maintenance-Bypass", "true").with(administrator()));

    // Then
    response.andExpect(status().isForbidden());
  }
}
