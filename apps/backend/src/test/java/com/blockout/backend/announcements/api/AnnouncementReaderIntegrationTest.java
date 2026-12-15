package com.blockout.backend.announcements.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.announcements.application.AnnouncementImages;
import com.blockout.backend.announcements.application.ManageAnnouncement;
import com.blockout.backend.announcements.application.ManageDraft.Submission;
import com.blockout.backend.announcements.application.PublishAnnouncement;
import com.blockout.backend.announcements.domain.Message;
import com.blockout.backend.announcements.support.PublishingScenario;
import com.blockout.backend.generated.mobile.model.AnnouncementImageRequest;
import com.blockout.backend.generated.mobile.model.AnnouncementImageResponse;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import java.io.IOException;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriTemplate;

@AutoConfigureMockMvc
@DisplayName("Ordinary announcement reads and aggregate events")
class AnnouncementReaderIntegrationTest extends PublishingScenario {
  private static final String CURRENT = "/announcements/current";
  private static final UriTemplate IMAGE = new UriTemplate("/announcements/{id}/images/{imageId}");
  private static final String EVENTS = "/announcements/{id}/events";
  @Autowired private PublishAnnouncement publications;
  @Autowired private ManageAnnouncement changes;
  @Autowired private MockMvc mvc;

  @Test
  @DisplayName("The public snapshot and its images are available only in the same live period")
  void servesOnlyTheLiveSnapshotAndItsOwnImagesAtConsultation() throws Exception {
    // Given
    EditableAnnouncementResponse publication =
        publications.publish(OPERATOR, individualWording(11), null);
    UUID id = publication.getId();
    AnnouncementImageResponse first = publication.getMessage().getImages().getFirst();
    AnnouncementImageResponse second = publication.getMessage().getImages().getLast();
    URI url = IMAGE.expand(id, first.getId());

    when(clock.instant()).thenReturn(publication.getStartsAt().toInstant().minusNanos(1));
    mvc.perform(get(CURRENT))
        .andExpect(status().isOk())
        .andExpect(content().json("{}", JsonCompareMode.STRICT));
    mvc.perform(get(url)).andExpect(status().isNotFound());

    // When
    when(clock.instant()).thenReturn(publication.getStartsAt().toInstant());

    // Then
    String expected =
        """
        {"announcement":{"id":"%s","endsAt":"2026-06-11T22:00:00Z",
          "message":{"wordingMode":"per-image","sponsorName":"Club",
          "url":"https://camp.invalid","actionLabel":"Visit",
          "images":[{"id":"%s","width":2,"height":3,"title":"First","url":"%s"},
                    {"id":"%s","width":4,"height":2,"text":"Last","title":"Camp",
                     "url":"%s"}]}}}
        """
            .formatted(id, first.getId(), url, second.getId(), IMAGE.expand(id, second.getId()));
    mvc.perform(get(CURRENT))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(content().json(expected, JsonCompareMode.STRICT));
    sql.update("DELETE FROM account_permission WHERE account_id=?", OTHER);
    mvc.perform(get(CURRENT).with(actor(OTHER)))
        .andExpect(content().json(expected, JsonCompareMode.STRICT));
    mvc.perform(get(url))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(content().contentType("image/png"))
        .andExpect(content().bytes(image(2, 3)));
    mvc.perform(get(IMAGE.expand(new UUID(0, 42), first.getId()))).andExpect(status().isNotFound());
    mvc.perform(get(first.getUrl())).andExpect(status().isUnauthorized());

    when(clock.instant()).thenReturn(publication.getEndsAt().toInstant().minusNanos(1));
    mvc.perform(get(CURRENT)).andExpect(jsonPath("$.announcement.id").value(id.toString()));
    mvc.perform(get(url)).andExpect(status().isOk());

    when(clock.instant()).thenReturn(publication.getEndsAt().toInstant());
    mvc.perform(get(CURRENT))
        .andExpect(status().isOk())
        .andExpect(content().json("{}", JsonCompareMode.STRICT));
    mvc.perform(get(url)).andExpect(status().isNotFound());
    assertTotals(id, 0, 0, 0);
  }

  @Test
  @DisplayName("A scheduled publication cannot receive an event just before it starts")
  void ignoresEventsBeforeStart() throws Exception {
    // Given
    EditableAnnouncementResponse scheduled =
        publications.publish(OPERATOR, individualWording(11), null);
    when(clock.instant()).thenReturn(scheduled.getStartsAt().toInstant().minusNanos(1));

    // When
    report(scheduled.getId(), "automatic-display");

    // Then
    assertTotals(scheduled.getId(), 0, 0, 0);
  }

  @Test
  @DisplayName("Text-only announcements preserve an explicit dismissal label without a link")
  void servesASharedTitleWithACustomDismissalLabel() throws Exception {
    // Given
    LocalDate day = LocalDate.of(2026, 6, 10);
    Message message =
        new Message(Message.WordingMode.SHARED, "Welcome", null, null, null, "Continue");
    UUID id =
        publications.publish(OPERATOR, new Submission(message, List.of(), day, day), null).getId();

    // When / Then
    mvc.perform(get(CURRENT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.announcement.message.wordingMode").value("shared"))
        .andExpect(jsonPath("$.announcement.message.title").value("Welcome"))
        .andExpect(jsonPath("$.announcement.message.text").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.announcement.message.images").isEmpty())
        .andExpect(jsonPath("$.announcement.message.url").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.announcement.message.actionLabel").value("Continue"));
    assertTotals(id, 0, 0, 0);
  }

  @Test
  @DisplayName("The next read reflects the correction and retires the removed image")
  void reflectsCorrectionsAndRetiresTheOldImageOnTheNextRead() throws Exception {
    // Given
    EditableAnnouncementResponse publication =
        publications.publish(OPERATOR, individualWording(10), null);
    UUID id = publication.getId();
    AnnouncementImageResponse first = publication.getMessage().getImages().getFirst();
    URI retiredUrl = IMAGE.expand(id, first.getId());
    mvc.perform(get(CURRENT))
        .andExpect(jsonPath("$.announcement.message.images[0].url").value(retiredUrl.toString()))
        .andExpect(jsonPath("$.announcement.message.images[1].title").value("Camp"));

    // When
    changes.change(OPERATOR, id, publication.getStage(), withoutLink(publication), null);

    // Then
    mvc.perform(get(CURRENT))
        .andExpect(jsonPath("$.announcement.id").value(id.toString()))
        .andExpect(jsonPath("$.announcement.message.title").value("Revised"))
        .andExpect(jsonPath("$.announcement.message.url").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.announcement.message.actionLabel").value("Visit"))
        .andExpect(jsonPath("$.announcement.message.images.length()").value(1))
        .andExpect(
            jsonPath("$.announcement.message.images[0].id")
                .value(publication.getMessage().getImages().getLast().getId().toString()))
        .andExpect(jsonPath("$.announcement.message.images[0].title").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.announcement.message.images[0].text").doesNotHaveJsonPath());
    mvc.perform(get(retiredUrl))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:not-found"));
  }

  @Test
  @DisplayName(
      "A late click counts against the displayed publication even after its link is removed")
  void countsTheDisplayedPublicationEvenAfterLinkRemovalAndTheNextStart() throws Exception {
    // Given
    EditableAnnouncementResponse publication =
        publications.publish(OPERATOR, individualWording(10), null);
    UUID id = publication.getId();
    EditableAnnouncementResponse next = publications.publish(OPERATOR, individualWording(11), null);

    // When
    report(new UUID(0, 42), "automatic-display");
    report(next.getId(), "automatic-display");
    report(next.getId(), "voluntary-opening");
    report(next.getId(), "link-click");
    report(id, "automatic-display");
    report(id, "voluntary-opening");
    report(id, "link-click");
    changes.change(OPERATOR, id, publication.getStage(), withoutLink(publication), null);
    when(clock.instant()).thenReturn(next.getStartsAt().toInstant());
    report(id, "link-click");

    // Then
    assertTotals(id, 1, 1, 2);
    assertTotals(next.getId(), 0, 0, 0);
  }

  @Test
  @DisplayName("Anonymous access is restricted to the exact reader methods and paths")
  void restrictsAnonymousMethods() throws Exception {
    // Given
    UUID id = publications.publish(OPERATOR, individualWording(10), null).getId();

    // When / Then
    mvc.perform(post(CURRENT)).andExpect(status().isUnauthorized());
    mvc.perform(post(IMAGE.expand(id, new UUID(0, 42)))).andExpect(status().isUnauthorized());
    mvc.perform(get(EVENTS, id)).andExpect(status().isUnauthorized());
    mvc.perform(get("/administration/announcements/history")).andExpect(status().isUnauthorized());
    assertTotals(id, 0, 0, 0);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "{}",
        "{\"kind\":\"dismiss\"}",
        "{\"kind\":\"preview\"}",
        "{\"kind\":\"link-click\",\"url\":\"https://camp.invalid\"}"
      })
  @DisplayName("Only a supported event kind without extra data can increment a counter")
  void rejectsInvalidEvents(String body) throws Exception {
    // Given
    LocalDate day = LocalDate.of(2026, 6, 10);
    Message message = new Message(Message.WordingMode.SHARED, "Camp", null, null, null, null);
    UUID id =
        publications.publish(OPERATOR, new Submission(message, List.of(), day, day), null).getId();

    // When / Then
    mvc.perform(post(EVENTS, id).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest());
    assertTotals(id, 0, 0, 0);
  }

  @Test
  @DisplayName(
      "Maintenance bypass admits all three reader operations without granting editorial access")
  void requiresExplicitPersonalBypassForAllThreeOperationsDuringMaintenance() throws Exception {
    // Given
    EditableAnnouncementResponse publication =
        publications.publish(OPERATOR, individualWording(10), null);
    UUID id = publication.getId();
    AnnouncementImageResponse image = publication.getMessage().getImages().getFirst();
    URI url = IMAGE.expand(id, image.getId());
    sql.update(
        "UPDATE access_settings SET active=TRUE, message='Maintenance' WHERE id='maintenance'");
    sql.update(
        "UPDATE account_permission SET permission='maintenance.bypass' WHERE account_id=?", OTHER);

    // When / Then
    mvc.perform(get(CURRENT).with(actor(OTHER)))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:maintenance"));
    mvc.perform(get(url)).andExpect(status().isServiceUnavailable());
    mvc.perform(event(id, "automatic-display")).andExpect(status().isServiceUnavailable());
    mvc.perform(get(CURRENT).header(BYPASS, "true")).andExpect(status().isUnauthorized());
    mvc.perform(get(CURRENT).with(actor(OPERATOR)).header(BYPASS, "true"))
        .andExpect(status().isForbidden());

    mvc.perform(get(CURRENT).with(actor(OTHER)).header(BYPASS, "true")).andExpect(status().isOk());
    mvc.perform(get(url).with(actor(OTHER)).header(BYPASS, "true")).andExpect(status().isOk());
    mvc.perform(event(id, "voluntary-opening").with(actor(OTHER)).header(BYPASS, "true"))
        .andExpect(status().isNoContent());
    mvc.perform(get(image.getUrl()).with(actor(OTHER)).header(BYPASS, "true"))
        .andExpect(status().isForbidden());
    assertTotals(id, 0, 1, 0);
  }

  private static Submission individualWording(int day) throws IOException {
    LocalDate date = LocalDate.of(2026, 6, day);
    Message message =
        new Message(
            Message.WordingMode.PER_IMAGE,
            "Unused title",
            "Unused text",
            "Club",
            "https://camp.invalid",
            "Visit");
    List<AnnouncementImages.Selection> images =
        AnnouncementImages.prepare(
            List.of(
                new AnnouncementImageRequest().title("First"),
                new AnnouncementImageRequest().title("Camp").text("Last")),
            List.of(image(2, 3), image(4, 2)));
    return new Submission(message, images, date, date);
  }

  private static Submission withoutLink(EditableAnnouncementResponse publication) {
    AnnouncementImageResponse last = publication.getMessage().getImages().getLast();
    List<AnnouncementImages.Selection> images =
        AnnouncementImages.prepare(List.of(retained(last)), List.of());
    Message message =
        new Message(
            Message.WordingMode.SHARED,
            "Revised",
            null,
            "Club",
            null,
            publication.getMessage().getActionLabel());
    return new Submission(message, images, null, LocalDate.of(2026, 6, 10));
  }

  private static MockHttpServletRequestBuilder event(UUID id, String kind) {
    return post(EVENTS, id)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"kind\":\"" + kind + "\"}");
  }

  private void report(UUID id, String kind) throws Exception {
    mvc.perform(event(id, kind))
        .andExpect(status().isNoContent())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(content().string(""));
  }

  private void assertTotals(UUID id, long automatic, long voluntary, long clicks) {
    assertThat(
            sql.queryForMap(
                "SELECT automatic_displays, voluntary_openings, link_clicks FROM announcement WHERE id=?",
                id))
        .containsEntry("automatic_displays", automatic)
        .containsEntry("voluntary_openings", voluntary)
        .containsEntry("link_clicks", clicks);
  }
}
