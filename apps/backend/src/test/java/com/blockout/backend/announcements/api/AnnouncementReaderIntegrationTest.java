package com.blockout.backend.announcements.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.json.JsonCompareMode.STRICT;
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
import com.blockout.backend.announcements.domain.PublicationPeriod;
import com.blockout.backend.announcements.support.PublishingScenario;
import com.blockout.backend.generated.mobile.model.AnnouncementImageRequest;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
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
  void servesOnlyTheLiveSnapshotAndItsOwnImagesAtConsultation() throws Exception {
    var publication = publish(11);
    var id = publication.getId();
    var first = publication.getMessage().getImages().getFirst();
    var second = publication.getMessage().getImages().getLast();
    var url = IMAGE.expand(id, first.getId());

    mvc.perform(get(CURRENT)).andExpect(status().isOk()).andExpect(content().json("{}", STRICT));
    mvc.perform(get(url)).andExpect(status().isNotFound());

    when(clock.instant()).thenReturn(publication.getStartsAt().toInstant());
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
        .andExpect(content().json(expected, STRICT));
    sql.update("delete from account_permission where account_id=?", OTHER);
    mvc.perform(get(CURRENT).with(actor(OTHER))).andExpect(content().json(expected, STRICT));
    mvc.perform(get(url))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(content().contentType("image/png"))
        .andExpect(content().bytes(image(2, 3)));
    mvc.perform(get(IMAGE.expand(UUID.randomUUID(), first.getId())))
        .andExpect(status().isNotFound());
    mvc.perform(get(first.getUrl())).andExpect(status().isUnauthorized());

    when(clock.instant()).thenReturn(publication.getEndsAt().toInstant());
    mvc.perform(get(CURRENT)).andExpect(status().isOk()).andExpect(content().json("{}", STRICT));
    mvc.perform(get(url)).andExpect(status().isNotFound());
    assertTotals(id, 0, 0, 0);
  }

  @Test
  void servesASharedTitleWithACustomDismissalLabel() throws Exception {
    var day = LocalDate.of(2026, 6, 10);
    var message = new Message(Message.WordingMode.SHARED, "Welcome", null, null, null, "Continue");
    var id =
        publications.publish(OPERATOR, new Submission(message, List.of(), day, day), null).getId();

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
  void reflectsCorrectionsAndRetiresTheOldImageOnTheNextRead() throws Exception {
    var publication = publish(10);
    var id = publication.getId();
    var first = publication.getMessage().getImages().getFirst();
    var retiredUrl = IMAGE.expand(id, first.getId());
    mvc.perform(get(CURRENT))
        .andExpect(jsonPath("$.announcement.message.images[0].url").value(retiredUrl.toString()))
        .andExpect(jsonPath("$.announcement.message.images[1].title").value("Camp"));

    correctWithoutLink(publication);
    mvc.perform(get(CURRENT))
        .andExpect(jsonPath("$.announcement.id").value(id.toString()))
        .andExpect(jsonPath("$.announcement.message.title").value("Revised"))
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
  void countsTheDisplayedPublicationEvenAfterLinkRemovalAndTheNextStart() throws Exception {
    var publication = publish(10);
    var id = publication.getId();
    var next = publish(11);
    report(UUID.randomUUID(), "automatic-display");
    report(next.getId(), "automatic-display");
    report(next.getId(), "voluntary-opening");
    report(next.getId(), "link-click");
    report(id, "automatic-display");
    report(id, "voluntary-opening");
    report(id, "link-click");
    correctWithoutLink(publication);
    mvc.perform(get(CURRENT))
        .andExpect(jsonPath("$.announcement.id").value(id.toString()))
        .andExpect(jsonPath("$.announcement.message.url").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.announcement.message.actionLabel").value("Visit"));
    when(clock.instant()).thenReturn(next.getStartsAt().toInstant());
    report(id, "link-click");
    assertTotals(id, 1, 1, 2);
    assertTotals(next.getId(), 0, 0, 0);
  }

  @Test
  void admitsOnlyTheReaderMethodsAndClosedEventBodyAnonymously() throws Exception {
    var id = publish(10).getId();
    mvc.perform(post(CURRENT)).andExpect(status().isUnauthorized());
    mvc.perform(post(IMAGE.expand(id, UUID.randomUUID()))).andExpect(status().isUnauthorized());
    mvc.perform(get(EVENTS, id)).andExpect(status().isUnauthorized());
    mvc.perform(get("/administration/announcements/history")).andExpect(status().isUnauthorized());
    for (String invalid :
        List.of(
            "{}",
            "{\"kind\":\"dismiss\"}",
            "{\"kind\":\"preview\"}",
            "{\"kind\":\"link-click\",\"url\":\"https://camp.invalid\"}")) {
      mvc.perform(post(EVENTS, id).contentType(MediaType.APPLICATION_JSON).content(invalid))
          .andExpect(status().isBadRequest());
    }
    assertTotals(id, 0, 0, 0);
  }

  @Test
  void requiresExplicitPersonalBypassForAllThreeOperationsDuringMaintenance() throws Exception {
    var publication = publish(10);
    var id = publication.getId();
    var image = publication.getMessage().getImages().getFirst();
    var url = IMAGE.expand(id, image.getId());
    sql.update(
        "update access_settings set active=true, message='Maintenance' where id='maintenance'");
    sql.update(
        "update account_permission set permission='maintenance.bypass' where account_id=?", OTHER);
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

  private EditableAnnouncementResponse publish(int day) throws Exception {
    var date = LocalDate.of(2026, 6, day);
    var message =
        new Message(
            Message.WordingMode.PER_IMAGE,
            "Unused title",
            "Unused text",
            "Club",
            "https://camp.invalid",
            "Visit");
    var images =
        AnnouncementImages.prepare(
            List.of(
                new AnnouncementImageRequest().title("First"),
                new AnnouncementImageRequest().title("Camp").text("Last")),
            List.of(image(2, 3), image(4, 2)));
    return publications.publish(OPERATOR, new Submission(message, images, date, date), null);
  }

  private void correctWithoutLink(EditableAnnouncementResponse publication) {
    var last = publication.getMessage().getImages().getLast();
    var retained =
        new AnnouncementImageRequest()
            .retainedImageId(last.getId())
            .title(last.getTitle())
            .text(last.getText());
    var images = AnnouncementImages.prepare(List.of(retained), List.of());
    var message =
        new Message(
            Message.WordingMode.SHARED,
            "Revised",
            null,
            "Club",
            null,
            publication.getMessage().getActionLabel());
    changes.change(
        OPERATOR,
        publication.getId(),
        publication.getStage(),
        new Submission(message, images, null, PublicationPeriod.today(NOW)),
        null);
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
                "select automatic_displays, voluntary_openings, link_clicks from announcement where id=?",
                id))
        .containsEntry("automatic_displays", automatic)
        .containsEntry("voluntary_openings", voluntary)
        .containsEntry("link_clicks", clicks);
  }
}
