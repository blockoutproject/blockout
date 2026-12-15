package com.blockout.backend.announcements.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockout.backend.announcements.application.AnnouncementImages;
import com.blockout.backend.announcements.application.ManageDraft;
import com.blockout.backend.announcements.application.ManageDraft.Submission;
import com.blockout.backend.announcements.application.PublishAnnouncement;
import com.blockout.backend.announcements.domain.Message;
import com.blockout.backend.announcements.support.PublishingScenario;
import com.blockout.backend.generated.mobile.model.AnnouncementImageRequest;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import com.blockout.backend.shared.image.ImageObjects;
import com.blockout.backend.testsupport.InMemoryS3;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@AutoConfigureMockMvc
@DisplayName("Operator changes to scheduled and live announcements")
class AnnouncementChangesIntegrationTest extends PublishingScenario {
  private static final String ROOT = "/administration/announcements";
  private static final String TARGET = ROOT + "/{id}";
  private static final String CURRENT = "/announcements/current";
  private static final String CONFLICT = "urn:blockout:problem:announcement-schedule-conflict";
  @Autowired private PublishAnnouncement publications;
  @Autowired private ManageDraft drafts;
  @Autowired private MockMvc mvc;
  @Autowired private ImageObjects objects;
  @MockitoSpyBean private InMemoryS3 storage;

  @Test
  void correctsOnlyTheLiveMessageAndKeepsItsStartTotalsAndFinalImages() throws Exception {
    var live = publish(10, 12);
    var id = live.getId();
    var retained = live.getMessage().getImages().getFirst().getId();
    var next = publish(14, 14);
    var draft = drafts.save(OTHER, submission(16, 16));
    sql.update(
        "update announcement set automatic_displays=3, voluntary_openings=2, link_clicks=1 where id=?",
        id);
    when(clock.instant()).thenReturn(Instant.parse("2026-06-11T09:00:00Z"));

    mvc.perform(
            change(
                id,
                """
        {"expectedStage":"active","endDate":"2026-06-12",
         "message":{"wordingMode":"shared","title":"  ","text":"Details","images":[]}}
        """))
        .andExpect(status().isUnprocessableContent());
    mvc.perform(correct(id, 10)).andExpect(status().isUnprocessableContent());
    mvc.perform(correct(id, 14))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value(CONFLICT));
    mvc.perform(
            change(
                    id,
                    """
        {"expectedStage":"active","endDate":"2026-06-13",
         "message":{"wordingMode":"shared","title":"Correction","images":[{},{"retainedImageId":"%s"}]}}
        """
                        .formatted(retained))
                .part(photo(image(4, 2))))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.id").value(id.toString()))
        .andExpect(jsonPath("$.startsAt").value(NOW.toString()))
        .andExpect(jsonPath("$.endsAt").value("2026-06-13T22:00:00Z"))
        .andExpect(jsonPath("$.message.images[0].width").value(4))
        .andExpect(jsonPath("$.message.images[1].id").value(retained.toString()));
    mvc.perform(get(CURRENT))
        .andExpect(jsonPath("$.announcement.id").value(id.toString()))
        .andExpect(jsonPath("$.announcement.message.title").value("Correction"))
        .andExpect(jsonPath("$.announcement.message.text").doesNotExist())
        .andExpect(jsonPath("$.announcement.message.url").doesNotExist());
    mvc.perform(get(ROOT).with(actor(OPERATOR)))
        .andExpect(jsonPath("$.active.totals.automaticDisplays").value(3))
        .andExpect(jsonPath("$.active.totals.voluntaryOpenings").value(2))
        .andExpect(jsonPath("$.active.totals.linkClicks").value(1));

    mvc.perform(remove(id, "active")).andExpect(status().isNoContent());
    mvc.perform(get(CURRENT)).andExpect(jsonPath("$.announcement").doesNotExist());
    assertThat(keys(id)).hasSize(2).allSatisfy(key -> assertThat(objects.read(key)).isNotEmpty());
    assertThat(drafts.read(OPERATOR).getDraft()).isEqualTo(draft);
    when(clock.instant()).thenReturn(next.getStartsAt().toInstant());
    mvc.perform(get(CURRENT))
        .andExpect(jsonPath("$.announcement.id").value(next.getId().toString()));
  }

  @Test
  void requiresEachScheduledImageTitleAndKeepsTheButtonWhenRemovingTheLink() throws Exception {
    var scheduled = publish(12, 13);
    var id = scheduled.getId();
    var retained = scheduled.getMessage().getImages().getFirst().getId();
    var draft = drafts.save(OTHER, submission(14, 15));
    String edit =
        """
        {"expectedStage":"scheduled","startDate":"2026-06-12","endDate":"2026-06-13",
         "message":{"wordingMode":"per-image","actionLabel":"Details",
                    "images":[{"retainedImageId":"%s","title":"Morning"},{"title":"%s"}]}}
        """;

    mvc.perform(change(id, edit.formatted(retained, "  ")).part(photo(image(4, 2))))
        .andExpect(status().isUnprocessableContent());
    mvc.perform(change(id, edit.formatted(retained, "Afternoon")).part(photo(image(4, 2))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(id.toString()))
        .andExpect(jsonPath("$.stage").value("scheduled"));
    mvc.perform(get(TARGET, id).with(actor(OPERATOR)))
        .andExpect(jsonPath("$.message.images[0].id").value(retained.toString()))
        .andExpect(jsonPath("$.message.images[0].title").value("Morning"))
        .andExpect(jsonPath("$.message.images[1].title").value("Afternoon"))
        .andExpect(jsonPath("$.message.actionLabel").value("Details"))
        .andExpect(jsonPath("$.message.url").doesNotExist());
    mvc.perform(get(CURRENT)).andExpect(jsonPath("$.announcement").doesNotExist());
    assertThat(drafts.read(OPERATOR).getDraft()).isEqualTo(draft);
  }

  @Test
  void editsWithinTheOriginalScheduleAndReleasesCancelledDatesAndFiles() throws Exception {
    var first = publish(12, 14);
    var second = publish(15, 16);
    var cancelledKey = keys(second.getId()).getFirst();
    var draft = drafts.save(OTHER, submission(17, 18));

    mvc.perform(reschedule(first.getId(), 13, 15, null)).andExpect(status().isConflict());
    mvc.perform(remove(second.getId(), "scheduled"))
        .andExpect(status().isNoContent())
        .andExpect(header().string("Cache-Control", "no-store"));
    assertThat(sql.queryForList("select id from announcement", UUID.class))
        .containsExactly(first.getId());
    assertThatThrownBy(() -> objects.read(cancelledKey))
        .isInstanceOf(DataAccessResourceFailureException.class);

    mvc.perform(reschedule(first.getId(), 13, 15, null))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.stage").value("scheduled"))
        .andExpect(jsonPath("$.message.actionLabel").doesNotExist())
        .andExpect(jsonPath("$.startsAt").value("2026-06-12T22:00:00Z"))
        .andExpect(jsonPath("$.endsAt").value("2026-06-15T22:00:00Z"));
    assertThat(drafts.read(OPERATOR).getDraft()).isEqualTo(draft);
    when(clock.instant()).thenReturn(first.getStartsAt().toInstant());
    mvc.perform(get(CURRENT)).andExpect(jsonPath("$.announcement").doesNotExist());
    when(clock.instant()).thenReturn(Instant.parse("2026-06-12T22:00:00Z"));
    mvc.perform(get(CURRENT))
        .andExpect(jsonPath("$.announcement.message.title").value("Rescheduled"));
  }

  @Test
  void checksFutureConflictsThenReplacesOnlyTheConfirmedLiveTarget() throws Exception {
    var live = publish(10, 11);
    var moving = publish(12, 13).getId();
    publish(14, 14);
    var draft = drafts.save(OTHER, submission(15, 16));
    var replacedAt = NOW.plusSeconds(5);
    when(clock.instant()).thenReturn(replacedAt);

    mvc.perform(reschedule(moving, 10, 14, null))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value(CONFLICT));
    mvc.perform(reschedule(moving, 10, 13, null)).andExpect(status().isConflict());
    mvc.perform(reschedule(moving, 10, 13, UUID.randomUUID())).andExpect(status().isConflict());
    mvc.perform(get(CURRENT))
        .andExpect(jsonPath("$.announcement.id").value(live.getId().toString()));
    mvc.perform(reschedule(moving, 10, 13, live.getId()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.stage").value("active"))
        .andExpect(jsonPath("$.startsAt").value(replacedAt.toString()));
    mvc.perform(reschedule(moving, 10, 13, live.getId())).andExpect(status().isConflict());
    mvc.perform(remove(live.getId(), "active")).andExpect(status().isNotFound());
    mvc.perform(correct(live.getId(), 11)).andExpect(status().isNotFound());
    mvc.perform(get(CURRENT)).andExpect(jsonPath("$.announcement.id").value(moving.toString()));
    var withdrawnAt = replacedAt.plusSeconds(60);
    when(clock.instant()).thenReturn(withdrawnAt);
    mvc.perform(remove(moving, "active")).andExpect(status().isNoContent());
    mvc.perform(get(CURRENT)).andExpect(jsonPath("$.announcement").doesNotExist());
    mvc.perform(get(ROOT + "/history").with(actor(OPERATOR)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(2))
        .andExpect(jsonPath("$.items[0].id").value(moving.toString()))
        .andExpect(jsonPath("$.items[0].endsAt").value(withdrawnAt.toString()))
        .andExpect(jsonPath("$.items[1].id").value(live.getId().toString()))
        .andExpect(jsonPath("$.items[1].endsAt").value(replacedAt.toString()));
    assertThat(drafts.read(OPERATOR).getDraft()).isEqualTo(draft);
  }

  @Test
  void rejectsAChangeCrossingParisMidnightAndNeverTurnsCancellationIntoWithdrawal()
      throws Exception {
    var target = publish(11, 12);
    var id = target.getId();
    var original = keys(id);
    mvc.perform(remove(id, "active")).andExpect(status().isConflict());
    doAnswer(
            call -> {
              var result = call.callRealMethod();
              when(clock.instant()).thenReturn(target.getStartsAt().toInstant());
              return result;
            })
        .when(storage)
        .putObject(any(PutObjectRequest.class), any(RequestBody.class));
    mvc.perform(
            change(
                    id,
                    """
        {"expectedStage":"scheduled","startDate":"2026-06-11","endDate":"2026-06-11",
         "message":{"wordingMode":"shared","title":"Stale","images":[{}]}}
        """)
                .part(photo(image(3, 5))))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("urn:blockout:problem:conflict"));
    mvc.perform(remove(id, "scheduled")).andExpect(status().isConflict());
    mvc.perform(get(CURRENT)).andExpect(jsonPath("$.announcement.message.title").value("Original"));
    assertThat(keys(id)).isEqualTo(original);
    assertThat(objects.read(original.getFirst())).isEqualTo(image(2, 3));
  }

  @Test
  void rejectsAChangedLiveStartAndImagesFromTheIndependentDraft() throws Exception {
    var id = publish(10, 12).getId();
    var draft = drafts.save(OTHER, submission(14, 15));
    var draftImage = draft.getMessage().getImages().getFirst().getId();

    mvc.perform(
            change(
                id,
                """
        {"expectedStage":"active","startDate":"2026-06-11","endDate":"2026-06-12",
         "message":{"wordingMode":"shared","title":"Moved","images":[]}}
        """))
        .andExpect(status().isUnprocessableContent());
    mvc.perform(
            change(
                id,
                """
        {"expectedStage":"active","endDate":"2026-06-12",
         "message":{"wordingMode":"shared","title":"Correction","images":[{"retainedImageId":"%s"}]}}
        """
                    .formatted(draftImage)))
        .andExpect(status().isUnprocessableContent());
    mvc.perform(get(CURRENT)).andExpect(jsonPath("$.announcement.message.title").value("Original"));
    assertThat(drafts.read(OPERATOR).getDraft()).isEqualTo(draft);
  }

  @Test
  void requiresTheExactStageAndCurrentGrantForBothWrites() throws Exception {
    var id = publish(10, 12).getId();
    mvc.perform(delete(TARGET, id).with(actor(OPERATOR))).andExpect(status().isBadRequest());
    mvc.perform(remove(id, "ACTIVE")).andExpect(status().isBadRequest());
    mvc.perform(reschedule(id, 11, 12, null)).andExpect(status().isConflict());
    sql.update("delete from account_permission where account_id=?", OPERATOR);
    mvc.perform(remove(id, "active")).andExpect(status().isForbidden());
    mvc.perform(correct(id, 11)).andExpect(status().isForbidden());
    mvc.perform(get(CURRENT)).andExpect(jsonPath("$.announcement.id").value(id.toString()));
  }

  private EditableAnnouncementResponse publish(int first, int last) throws Exception {
    return publications.publish(OPERATOR, submission(first, last), null);
  }

  private static Submission submission(int first, int last) throws Exception {
    var message =
        new Message(
            Message.WordingMode.SHARED, "Original", "Details", null, "https://camp.invalid", null);
    var images =
        AnnouncementImages.prepare(List.of(new AnnouncementImageRequest()), List.of(image(2, 3)));
    return new Submission(
        message, images, LocalDate.of(2026, 6, first), LocalDate.of(2026, 6, last));
  }

  private List<String> keys(UUID id) {
    return sql.queryForList(
        "select object_key from announcement_image where announcement_id=? order by position",
        String.class,
        id);
  }

  private static MockMultipartHttpServletRequestBuilder change(UUID id, String json) {
    return multipart(HttpMethod.PUT, TARGET, id).part(metadata(json)).with(actor(OPERATOR));
  }

  private static MockMultipartHttpServletRequestBuilder correct(UUID id, int end) {
    return change(
        id,
        """
        {"expectedStage":"active","endDate":"2026-06-%d",
         "message":{"wordingMode":"shared","title":"Correction","images":[]}}
        """
            .formatted(end));
  }

  private static MockMultipartHttpServletRequestBuilder reschedule(
      UUID id, int first, int last, UUID expected) {
    return change(
        id,
        """
        {"expectedStage":"scheduled","startDate":"2026-06-%d","endDate":"2026-06-%d",
         "message":{"wordingMode":"shared","title":"Rescheduled","images":[],
                    "url":"https://club.invalid/next","actionLabel":"  "}%s}
        """
            .formatted(
                first, last, expected == null ? "" : ",\"expectedActiveId\":\"" + expected + "\""));
  }

  private static MockHttpServletRequestBuilder remove(UUID id, String stage) {
    return delete(TARGET, id).param("stage", stage).with(actor(OPERATOR));
  }
}
