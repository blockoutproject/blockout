package com.blockout.backend.announcements.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.announcements.support.PublishingScenario;
import com.blockout.backend.generated.mobile.model.AnnouncementDraftResponse;
import com.blockout.backend.generated.mobile.model.AnnouncementImageResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

@AutoConfigureMockMvc
@DisplayName("Operator announcement API")
class PublishingIntegrationTest extends PublishingScenario {
  private static final String ROOT = "/administration/announcements";
  private static final String DRAFT = ROOT + "/draft";
  private static final String ONE_IMAGE =
      """
      {"message":{"wordingMode":"shared","images":[{}]}}
      """;
  private static final String EMPTY =
      """
      {"message":{"wordingMode":"shared","images":[]}}
      """;
  @Autowired private MockMvc mvc;
  @Autowired private JsonMapper json;

  @Test
  @DisplayName("Only a currently authorized operator can read or submit editorial content")
  void requiresTheCurrentGrantBeforeFileProcessingAndForEveryPrivateRead() throws Exception {
    // Given
    UUID unknown = new UUID(0, 42);

    // When / Then
    mvc.perform(get(ROOT)).andExpect(status().isUnauthorized());
    mvc.perform(get(DRAFT).with(actor(unknown))).andExpect(status().isForbidden());
    sql.update("DELETE FROM account_permission WHERE account_id=?", OTHER);
    mvc.perform(get(ROOT).with(actor(OTHER))).andExpect(status().isForbidden());
    sql.update(
        "INSERT INTO account_permission(account_id,permission) VALUES (?, 'maintenance.manage')",
        OTHER);
    mvc.perform(save(OTHER, EMPTY)).andExpect(status().isForbidden());

    AnnouncementDraftResponse draft = saveImages(image(2, 3));
    AnnouncementImageResponse image = draft.getMessage().getImages().getFirst();
    mvc.perform(get(image.getUrl()).with(actor(OPERATOR))).andExpect(status().isOk());
    sql.update("DELETE FROM account_permission WHERE account_id=?", OPERATOR);
    mvc.perform(get(image.getUrl()).with(actor(OPERATOR))).andExpect(status().isForbidden());
    mvc.perform(get(DRAFT).with(actor(OPERATOR))).andExpect(status().isForbidden());
    mvc.perform(get(ROOT + "/" + unknown).with(actor(OPERATOR))).andExpect(status().isForbidden());
    mvc.perform(delete(DRAFT).with(actor(OPERATOR))).andExpect(status().isForbidden());
    mvc.perform(publish("Test", 10, 10)).andExpect(status().isForbidden());
    mvc.perform(save(OPERATOR, ONE_IMAGE).part(photo(new byte[0])))
        .andExpect(status().isForbidden());
  }

  @Test
  @DisplayName("Maintenance requires both an explicit bypass and the editorial grant")
  void requiresExplicitBypassAndBothIndependentGrants() throws Exception {
    // Given
    sql.update(
        "UPDATE access_settings SET active=TRUE, message='Maintenance' WHERE id='maintenance'");

    // When / Then
    mvc.perform(get(ROOT).with(actor(OPERATOR)))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:maintenance"));
    mvc.perform(get(ROOT).with(actor(OPERATOR)).header(BYPASS, "true"))
        .andExpect(status().isForbidden());
    sql.update(
        "INSERT INTO account_permission(account_id,permission) VALUES (?, 'maintenance.bypass')",
        OPERATOR);
    mvc.perform(save(OPERATOR, EMPTY).header(BYPASS, "true")).andExpect(status().isOk());
    mvc.perform(get(ROOT).with(actor(OPERATOR)).header(BYPASS, "true"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.hasDraft").value(true));
    sql.update("DELETE FROM account_permission WHERE permission='announcements.manage'");
    mvc.perform(get(ROOT).with(actor(OPERATOR)).header(BYPASS, "true"))
        .andExpect(status().isForbidden());
  }

  @Test
  @DisplayName(
      "Replacing or discarding an incomplete draft leaves both live and scheduled rows intact")
  void replacesOneIncompleteDraftWithoutChangingTheCalendar() throws Exception {
    // Given
    overview()
        .andExpect(jsonPath("$.hasDraft").value(false))
        .andExpect(jsonPath("$.active").doesNotExist());
    mvc.perform(publish("Live", 10, 12)).andExpect(status().isCreated());
    mvc.perform(publish("Next", 13, 13)).andExpect(status().isCreated());

    // When / Then
    mvc.perform(
            save(
                OPERATOR,
                """
        {"message":{"wordingMode":"shared","url":"https:/","actionLabel":"  ","images":[]},
         "startDate":"2026-06-15"}
        """))
        .andExpect(status().isOk());
    mvc.perform(get(DRAFT).with(actor(OTHER)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.draft.message.url").value("https:/"))
        .andExpect(jsonPath("$.draft.message.actionLabel").doesNotExist());
    mvc.perform(
            save(
                OTHER,
                """
        {"message":{"wordingMode":"shared","actionLabel":"Fermer","images":[]}}
        """))
        .andExpect(status().isOk());
    mvc.perform(get(DRAFT).with(actor(OPERATOR)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.draft.message.wordingMode").value("shared"))
        .andExpect(jsonPath("$.draft.message.actionLabel").value("Fermer"))
        .andExpect(jsonPath("$.draft.message.url").doesNotExist())
        .andExpect(jsonPath("$.draft.startDate").doesNotExist());
    overview().andExpect(jsonPath("$.hasDraft").value(true));
    mvc.perform(delete(DRAFT).with(actor(OPERATOR)))
        .andExpect(status().isNoContent())
        .andExpect(header().string("Cache-Control", "no-store"));
    overview()
        .andExpect(jsonPath("$.hasDraft").value(false))
        .andExpect(jsonPath("$.active.message.title").value("Live"))
        .andExpect(jsonPath("$.scheduled[0].label").value("Next"))
        .andExpect(jsonPath("$.scheduled[0].cover").doesNotHaveJsonPath());
  }

  @Test
  @DisplayName("Publication uses the submitted order and returns an editable resource")
  void publishesRetainedAndNewFilesInSubmittedOrderAndServesTheCreatedLocation() throws Exception {
    // Given
    byte[] portrait = image(2, 5);
    byte[] landscape = image(5, 2);
    List<AnnouncementImageResponse> saved =
        saveImages(portrait, landscape, portrait, portrait, portrait).getMessage().getImages();
    assertThat(saved).hasSize(5);
    mvc.perform(
            save(
                OPERATOR,
                """
        {"message":{"wordingMode":"shared","images":[{},{},{},{},{},{}]}}
        """))
        .andExpect(status().isBadRequest());
    mvc.perform(get(DRAFT).with(actor(OTHER)))
        .andExpect(jsonPath("$.draft.message.images.length()").value(5));
    AnnouncementImageResponse first = saved.getFirst();
    AnnouncementImageResponse second = saved.get(1);
    MockMultipartHttpServletRequestBuilder request =
        multipart(ROOT)
            .part(
                metadata(
                    """
        {"message":{"wordingMode":"per-image","sponsorName":"Club","url":"https://camp.invalid",
          "images":[{"retainedImageId":"%s","text":"Landscape","title":"Camp"},
                    {"title":"New"},{"retainedImageId":"%s","title":"Portrait"}]},
          "startDate":"2026-06-10","endDate":"2026-06-12"}
        """
                        .formatted(second.getId(), first.getId())),
                photo(portrait));

    // When / Then
    MockHttpServletResponse created =
        mvc.perform(request.with(actor(OTHER)))
            .andExpect(status().isCreated())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.stage").value("active"))
            .andExpect(jsonPath("$.message.actionLabel").doesNotExist())
            .andExpect(jsonPath("$.message.images[0].width").value(5))
            .andExpect(jsonPath("$.message.images[0].id").value(second.getId().toString()))
            .andExpect(jsonPath("$.message.images[1].title").value("New"))
            .andExpect(jsonPath("$.message.images[2].id").value(first.getId().toString()))
            .andExpect(jsonPath("$.message.images[0].objectKey").doesNotExist())
            .andReturn()
            .getResponse();

    mvc.perform(get(created.getHeader("Location")).with(actor(OPERATOR)))
        .andExpect(status().isOk())
        .andExpect(content().json(created.getContentAsString(StandardCharsets.UTF_8)));
    mvc.perform(get(second.getUrl()).with(actor(OPERATOR)))
        .andExpect(status().isOk())
        .andExpect(content().contentType("image/png"))
        .andExpect(content().bytes(landscape))
        .andExpect(header().string("Cache-Control", "no-store"));
    mvc.perform(get(saved.getLast().getUrl()).with(actor(OPERATOR)))
        .andExpect(status().isNotFound());
    mvc.perform(get(DRAFT).with(actor(OPERATOR))).andExpect(jsonPath("$.draft").doesNotExist());
    mvc.perform(
            save(
                OPERATOR,
                """
        {"message":{"wordingMode":"shared","images":[{"retainedImageId":"%s"}]}}
        """
                    .formatted(first.getId())))
        .andExpect(status().isUnprocessableContent());
    overview()
        .andExpect(jsonPath("$.active.totals.automaticDisplays").value(0))
        .andExpect(jsonPath("$.active.message.images[0].text").value("Landscape"));
  }

  @Test
  @DisplayName("The scheduled title and explicit dismissal label survive activation")
  void schedulesAnImageByTitleAndKeepsTheCustomDismissalLabel() throws Exception {
    // Given
    UUID id = saveImages(image(2, 3)).getMessage().getImages().getFirst().getId();
    String schedule =
        """
        {"message":{"wordingMode":"per-image","actionLabel":"Fermer",
          "images":[{"retainedImageId":"%s","title":"%s","text":"Camp"}]},
          "startDate":"2026-06-13","endDate":"2026-06-13"}
        """;

    // When / Then
    mvc.perform(multipart(ROOT).part(metadata(schedule.formatted(id, " "))).with(actor(OTHER)))
        .andExpect(status().isUnprocessableContent());
    mvc.perform(
            multipart(ROOT).part(metadata(schedule.formatted(id, "  Match  "))).with(actor(OTHER)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.stage").value("scheduled"))
        .andExpect(jsonPath("$.message.actionLabel").value("Fermer"))
        .andExpect(jsonPath("$.message.url").doesNotExist());
    overview().andExpect(jsonPath("$.scheduled[0].label").value("Match"));
    when(clock.instant()).thenReturn(Instant.parse("2026-06-12T22:00:00Z"));
    overview().andExpect(jsonPath("$.active.message.actionLabel").value("Fermer"));
  }

  @Test
  @DisplayName("The scheduled cover and label follow the first image after a reorder")
  void followsTheFirstScheduledImageAndItsTitleAfterReordering() throws Exception {
    // Given
    byte[] landscape = image(5, 2);
    List<AnnouncementImageResponse> saved =
        saveImages(image(2, 3), landscape).getMessage().getImages();
    AnnouncementImageResponse first = saved.getFirst();
    AnnouncementImageResponse second = saved.getLast();
    MockHttpServletResponse created =
        mvc.perform(
                multipart(ROOT)
                    .part(
                        metadata(
                            """
                        {"message":{"wordingMode":"per-image","images":[
                          {"retainedImageId":"%s","title":"Morning"},
                          {"retainedImageId":"%s","title":"Afternoon","text":"Practice"}]},
                         "startDate":"2026-06-13","endDate":"2026-06-13"}
                        """
                                .formatted(first.getId(), second.getId())))
                    .with(actor(OPERATOR)))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse();
    overview()
        .andExpect(jsonPath("$.scheduled[0].label").value("Morning"))
        .andExpect(jsonPath("$.scheduled[0].cover.id").value(first.getId().toString()));

    // When
    mvc.perform(
            multipart(HttpMethod.PUT, created.getHeader("Location"))
                .part(
                    metadata(
                        """
                    {"message":{"wordingMode":"per-image","images":[
                      {"retainedImageId":"%s","title":"Afternoon","text":"Practice"},
                      {"retainedImageId":"%s","title":"Morning"}]},
                     "expectedStage":"scheduled","startDate":"2026-06-13","endDate":"2026-06-13"}
                    """
                            .formatted(second.getId(), first.getId())))
                .with(actor(OPERATOR)))
        .andExpect(status().isOk());

    // Then
    overview()
        .andExpect(jsonPath("$.scheduled[0].label").value("Afternoon"))
        .andExpect(jsonPath("$.scheduled[0].cover.id").value(second.getId().toString()))
        .andExpect(jsonPath("$.scheduled[0].cover.url").value(second.getUrl()))
        .andExpect(jsonPath("$.scheduled[0].cover.width").value(5))
        .andExpect(jsonPath("$.scheduled[0].cover.height").value(2))
        .andExpect(jsonPath("$.scheduled[0].cover.title").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.scheduled[0].cover.text").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.scheduled[0].cover.objectKey").doesNotHaveJsonPath());
    mvc.perform(get(second.getUrl())).andExpect(status().isUnauthorized());
    mvc.perform(get(second.getUrl()).with(actor(OPERATOR)))
        .andExpect(status().isOk())
        .andExpect(content().bytes(landscape));
  }

  @Test
  @DisplayName("Schedule conflicts precede replacement checks and leave the draft intact")
  void distinguishesAConflictingPeriodFromAStaleOrMissingTarget() throws Exception {
    // Given
    MockHttpServletResponse live =
        mvc.perform(publish("Live", 10, 12))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse();
    String liveId = json.readTree(live.getContentAsByteArray()).get("id").asString();
    mvc.perform(publish("Future", 13, 13)).andExpect(status().isCreated());
    byte[] photo = image(2, 3);
    String draftImage = saveImages(photo).getMessage().getImages().getFirst().getUrl();

    // When / Then
    mvc.perform(publish("Conflict", 10, 13))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:announcement-schedule-conflict"));
    mvc.perform(replace(liveId, 13))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:announcement-schedule-conflict"));
    mvc.perform(publish("Missing", 10, 12))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:conflict"));
    mvc.perform(replace(new UUID(0, 42).toString(), 12))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:conflict"));
    overview()
        .andExpect(jsonPath("$.hasDraft").value(true))
        .andExpect(jsonPath("$.active.message.title").value("Live"))
        .andExpect(jsonPath("$.active.endsAt").value("2026-06-12T22:00:00Z"))
        .andExpect(jsonPath("$.scheduled.length()").value(1))
        .andExpect(jsonPath("$.scheduled[0].startsAt").value("2026-06-12T22:00:00Z"))
        .andExpect(jsonPath("$.scheduled[0].endsAt").value("2026-06-13T22:00:00Z"));
    mvc.perform(get(draftImage).with(actor(OPERATOR)))
        .andExpect(status().isOk())
        .andExpect(content().bytes(photo));
    mvc.perform(replace(liveId, 12)).andExpect(status().isCreated());
    mvc.perform(get(draftImage).with(actor(OPERATOR))).andExpect(status().isNotFound());
    mvc.perform(get(live.getHeader("Location")).with(actor(OPERATOR)))
        .andExpect(status().isNotFound());
    overview()
        .andExpect(jsonPath("$.hasDraft").value(false))
        .andExpect(jsonPath("$.active.message.title").value("Replacement"))
        .andExpect(jsonPath("$.scheduled[0].label").value("Future"));
  }

  @Test
  @DisplayName("Paris midnight activates adjacent publications and leaves free days empty")
  void followsParisMidnightAndLeavesTheGapEmpty() throws Exception {
    // Given
    when(clock.instant()).thenReturn(Instant.parse("2026-06-08T10:00:00Z"));
    mvc.perform(publish("Last", 15, 16)).andExpect(status().isCreated());
    mvc.perform(publish("First", 10, 12)).andExpect(status().isCreated());
    String location =
        mvc.perform(publish("Second", 13, 13))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getHeader("Location");
    mvc.perform(get(location).with(actor(OPERATOR)))
        .andExpect(jsonPath("$.stage").value("scheduled"));
    overview()
        .andExpect(jsonPath("$.scheduled[0].label").value("First"))
        .andExpect(jsonPath("$.scheduled[1].label").value("Second"))
        .andExpect(jsonPath("$.scheduled[2].label").value("Last"));

    Instant midnight = Instant.parse("2026-06-12T22:00:00Z");
    when(clock.instant()).thenReturn(midnight.minusNanos(1));
    overview()
        .andExpect(jsonPath("$.today").value("2026-06-12"))
        .andExpect(jsonPath("$.active.message.title").value("First"))
        .andExpect(jsonPath("$.scheduled[0].label").value("Second"));

    // When
    when(clock.instant()).thenReturn(midnight);

    // Then
    overview()
        .andExpect(jsonPath("$.today").value("2026-06-13"))
        .andExpect(jsonPath("$.active.message.title").value("Second"));
    when(clock.instant()).thenReturn(Instant.parse("2026-06-13T22:00:00Z"));
    overview().andExpect(jsonPath("$.active").doesNotExist());
    when(clock.instant()).thenReturn(Instant.parse("2026-06-14T22:00:00Z"));
    overview()
        .andExpect(jsonPath("$.active.message.title").value("Last"))
        .andExpect(jsonPath("$.scheduled").isEmpty());
  }

  @Test
  @DisplayName("Rejected content and malformed parts leave the incomplete draft in place")
  void refusesIncompleteOrMalformedSubmissionsWithoutClearingTheDraft() throws Exception {
    // Given
    mvc.perform(save(OPERATOR, EMPTY)).andExpect(status().isOk());

    // When / Then
    mvc.perform(publish(" ", 10, 11)).andExpect(status().isUnprocessableContent());
    mvc.perform(publish("Reversed", 11, 10)).andExpect(status().isUnprocessableContent());
    mvc.perform(multipart(ROOT).part(metadata(EMPTY)).with(actor(OPERATOR)))
        .andExpect(status().isBadRequest());
    mvc.perform(save(OPERATOR, EMPTY).part(metadata(EMPTY))).andExpect(status().isBadRequest());
    mvc.perform(save(OPERATOR, ONE_IMAGE).part(photo(new byte[] {1, 2})))
        .andExpect(status().isUnprocessableContent());
    mvc.perform(save(OPERATOR, ONE_IMAGE).part(photo("GIF89a".getBytes(StandardCharsets.US_ASCII))))
        .andExpect(status().isUnsupportedMediaType());
    overview()
        .andExpect(jsonPath("$.hasDraft").value(true))
        .andExpect(jsonPath("$.active").doesNotExist());
  }

  private ResultActions overview() throws Exception {
    return mvc.perform(get(ROOT).with(actor(OPERATOR)))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"));
  }

  private AnnouncementDraftResponse saveImages(byte[]... photos) throws Exception {
    MockMultipartHttpServletRequestBuilder request =
        save(
            OPERATOR,
            """
        {"message":{"wordingMode":"per-image","images":[%s]}}
        """
                .formatted(String.join(",", java.util.Collections.nCopies(photos.length, "{}"))));
    for (byte[] bytes : photos) {
      request.part(photo(bytes));
    }
    MockHttpServletResponse response =
        mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse();
    return json.readValue(response.getContentAsByteArray(), AnnouncementDraftResponse.class);
  }

  private static MockMultipartHttpServletRequestBuilder save(UUID id, String body) {
    return multipart(HttpMethod.PUT, DRAFT).part(metadata(body)).with(actor(id));
  }

  private static MockMultipartHttpServletRequestBuilder publish(String title, int start, int end) {
    return multipart(ROOT)
        .part(
            metadata(
                """
        {"message":{"wordingMode":"shared","title":"%s","images":[]},
         "startDate":"2026-06-%d","endDate":"2026-06-%d"}
        """
                    .formatted(title, start, end)))
        .with(actor(OPERATOR));
  }

  private static MockMultipartHttpServletRequestBuilder replace(String expected, int end) {
    return multipart(ROOT)
        .part(
            metadata(
                """
        {"message":{"wordingMode":"shared","title":"Replacement","images":[]},
         "startDate":"2026-06-10","endDate":"2026-06-%d","expectedActiveId":"%s"}
        """
                    .formatted(end, expected)))
        .with(actor(OPERATOR));
  }
}
