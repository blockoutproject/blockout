package com.blockout.backend.following.api;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.following.application.ReadFollowOptions.Options;
import com.blockout.backend.sporting.application.model.SportingViews.SeasonView;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.ResultActions;

@DisplayName("Personal season options HTTP boundary")
class FollowOptionsWebMvcTest extends FollowingWebMvcFixture {
  private static final UUID SEASON = UUID.fromString("00000000-0000-4000-8000-000000000002");
  private static final String PATH = "/accounts/" + ACCOUNT + "/follow-options";

  @Test
  @DisplayName("Maps current seasons and the proposed UUID with no-store")
  void returnsOptions() throws Exception {
    // Given
    when(accounts.currentId(ISSUER, "subject")).thenReturn(Optional.of(ACCOUNT));
    when(options.read(ACCOUNT))
        .thenReturn(new Options(List.of(new SeasonView(SEASON, 2026, "2026/2027")), SEASON));

    // When
    ResultActions response = mvc.perform(get(PATH).with(mobile()));

    // Then
    response
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.seasons[0].id").value(SEASON.toString()))
        .andExpect(jsonPath("$.seasons[0].startYear").value(2026))
        .andExpect(jsonPath("$.seasons[0].label").value("2026/2027"))
        .andExpect(jsonPath("$.defaultSeasonId").value(SEASON.toString()));
  }

  @Test
  @DisplayName("Omits the default when no eligible season exists")
  void emptyHasNoDefault() throws Exception {
    // Given
    when(accounts.currentId(ISSUER, "subject")).thenReturn(Optional.of(ACCOUNT));
    when(options.read(ACCOUNT)).thenReturn(new Options(List.of(), null));

    // When
    ResultActions response = mvc.perform(get(PATH).with(mobile()));

    // Then
    response
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.seasons").isEmpty())
        .andExpect(jsonPath("$.defaultSeasonId").doesNotExist());
  }

  @Test
  @DisplayName("Hides another original account even from an administrator")
  void hidesOtherOwner() throws Exception {
    // Given
    when(accounts.currentId(ISSUER, "subject"))
        .thenReturn(Optional.of(UUID.fromString("00000000-0000-4000-8000-000000000227")));

    // When
    ResultActions response = mvc.perform(get(PATH).with(administrator()));

    // Then
    response.andExpect(status().isNotFound());
    verifyNoInteractions(options);
  }

  @Test
  @DisplayName("Returns an opaque unavailable response instead of an empty catalogue")
  void reportsUnavailableOptions() throws Exception {
    // Given
    when(accounts.currentId(ISSUER, "subject")).thenReturn(Optional.of(ACCOUNT));
    when(options.read(ACCOUNT))
        .thenThrow(new DataAccessResourceFailureException("private diagnostic"));

    // When
    ResultActions response = mvc.perform(get(PATH).with(mobile()));

    // Then
    response
        .andExpect(status().isServiceUnavailable())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.detail").doesNotExist())
        .andExpect(jsonPath("$.seasons").doesNotExist());
  }
}
