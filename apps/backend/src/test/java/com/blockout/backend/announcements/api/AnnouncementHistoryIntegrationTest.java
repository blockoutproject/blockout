package com.blockout.backend.announcements.api;

import static com.blockout.backend.generated.mobile.model.AnnouncementEventKindEnum.AUTOMATIC_DISPLAY;
import static com.blockout.backend.generated.mobile.model.AnnouncementEventKindEnum.LINK_CLICK;
import static com.blockout.backend.generated.mobile.model.AnnouncementEventKindEnum.VOLUNTARY_OPENING;
import static com.blockout.backend.generated.mobile.model.AnnouncementStageEnum.ACTIVE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.announcements.application.AnnouncementImages;
import com.blockout.backend.announcements.application.ManageAnnouncement;
import com.blockout.backend.announcements.application.ManageDraft.Submission;
import com.blockout.backend.announcements.application.PublishAnnouncement;
import com.blockout.backend.announcements.application.RecordAnnouncementEvent;
import com.blockout.backend.announcements.domain.Message;
import com.blockout.backend.announcements.support.PublishingScenario;
import com.blockout.backend.generated.mobile.model.AnnouncementImageRequest;
import com.blockout.backend.shared.image.ImageObjects;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

@AutoConfigureMockMvc
@DisplayName("Private announcement history")
class AnnouncementHistoryIntegrationTest extends PublishingScenario {
  private static final String HISTORY = "/administration/announcements/history";
  @Autowired private MockMvc mvc;
  @Autowired private PublishAnnouncement publications;
  @Autowired private ManageAnnouncement changes;
  @Autowired private RecordAnnouncementEvent events;
  @Autowired private ImageObjects objects;
  @Autowired private JsonMapper json;

  @Test
  void servesTheFinalCoverAndCountsLateClicksAfterLinkRemoval() throws Exception {
    var message =
        new Message(Message.WordingMode.PER_IMAGE, null, null, null, "https://camp.invalid", null);
    var images =
        AnnouncementImages.prepare(
            List.of(
                new AnnouncementImageRequest().title("Morning").text("Warm-up"),
                new AnnouncementImageRequest().title("Afternoon").text("Practice")),
            List.of(image(2, 3), image(4, 2)));
    var endDate = LocalDate.of(2026, 7, 1);
    var publication =
        publications.publish(
            OPERATOR, new Submission(message, images, LocalDate.of(2026, 6, 10), endDate), null);
    var id = publication.getId();
    var first = publication.getMessage().getImages().getFirst();
    var cover = publication.getMessage().getImages().getLast();
    history().andExpect(jsonPath("$.items").isEmpty());
    events.record(id, AUTOMATIC_DISPLAY);
    events.record(id, VOLUNTARY_OPENING);
    events.record(id, LINK_CLICK);
    var reordered =
        AnnouncementImages.prepare(
            List.of(
                new AnnouncementImageRequest()
                    .retainedImageId(cover.getId())
                    .title(cover.getTitle())
                    .text(cover.getText()),
                new AnnouncementImageRequest()
                    .retainedImageId(first.getId())
                    .title(first.getTitle())
                    .text(first.getText())),
            List.of());
    var withoutLink = new Message(Message.WordingMode.PER_IMAGE, null, null, null, null, null);
    var corrected =
        changes.change(
            OPERATOR, id, ACTIVE, new Submission(withoutLink, reordered, null, endDate), null);
    assertThat(corrected.getMessage().getUrl()).isNull();
    when(clock.instant()).thenReturn(publication.getEndsAt().toInstant());
    events.record(id, LINK_CLICK);

    history()
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].id").value(id.toString()))
        .andExpect(jsonPath("$.items[0].label").value("Afternoon"))
        .andExpect(jsonPath("$.items[0].cover.url").value(cover.getUrl()))
        .andExpect(jsonPath("$.items[0].cover.width").value(4))
        .andExpect(jsonPath("$.items[0].startsAt").value(NOW.toString()))
        .andExpect(jsonPath("$.items[0].endsAt").value("2026-07-01T22:00:00Z"))
        .andExpect(jsonPath("$.items[0].totals.automaticDisplays").value(1))
        .andExpect(jsonPath("$.items[0].totals.voluntaryOpenings").value(1))
        .andExpect(jsonPath("$.items[0].totals.linkClicks").value(2));
    mvc.perform(get(cover.getUrl()).with(actor(OPERATOR)))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(content().bytes(image(4, 2)));
    mvc.perform(get(first.getUrl()).with(actor(OPERATOR))).andExpect(status().isNotFound());
    assertThat(
            objects.read(
                sql.queryForObject(
                    "select object_key from announcement_image where id=?",
                    String.class,
                    first.getId())))
        .isEqualTo(image(2, 3));

    sql.update(
        "update account_permission set permission='maintenance.manage' where account_id=?",
        OPERATOR);
    mvc.perform(get(HISTORY).with(actor(OPERATOR))).andExpect(status().isForbidden());
    mvc.perform(get(cover.getUrl()).with(actor(OPERATOR))).andExpect(status().isForbidden());
  }

  @Test
  void pagesByActualEndThenIdEvenWhenAnotherPublicationEndsBetweenReads() throws Exception {
    for (int i = 1; i <= 21; i++) {
      var end = NOW.minusSeconds(Math.min(i, 20));
      sql.update(
          """
          insert into announcement(id, wording_mode, title, text, starts_at, ends_at)
          values (?, 'SHARED', ?, 'Body', ?, ?)
          """,
          new UUID(0, i),
          "Entry " + i,
          end.minusSeconds(i == 21 ? 0 : 1).atOffset(ZoneOffset.UTC),
          end.atOffset(ZoneOffset.UTC));
    }
    var day = LocalDate.of(2026, 6, 11);
    publications.publish(
        OPERATOR,
        new Submission(
            new Message(Message.WordingMode.SHARED, "Future", "Next session", null, null, null),
            List.of(),
            day,
            day),
        null);
    var response =
        history()
            .andExpect(jsonPath("$.items.length()").value(20))
            .andExpect(jsonPath("$.items[0].label").value("Entry 1"))
            .andExpect(jsonPath("$.items[0].cover").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.items[19].label").value("Entry 21"))
            .andReturn()
            .getResponse();
    String cursor = json.readTree(response.getContentAsByteArray()).get("nextCursor").asString();
    when(clock.instant()).thenReturn(Instant.parse("2026-06-12T09:00:00Z"));
    mvc.perform(get(HISTORY).with(actor(OPERATOR)).param("cursor", cursor))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].label").value("Entry 20"))
        .andExpect(jsonPath("$.nextCursor").doesNotHaveJsonPath());
    mvc.perform(get(HISTORY).with(actor(OPERATOR)).param("cursor", "invalid"))
        .andExpect(status().isBadRequest());
  }

  private ResultActions history() throws Exception {
    return mvc.perform(get(HISTORY).with(actor(OPERATOR)))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"));
  }
}
