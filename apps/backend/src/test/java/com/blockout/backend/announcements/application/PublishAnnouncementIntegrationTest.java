package com.blockout.backend.announcements.application;

import static com.blockout.backend.testsupport.PostgresTestDatabase.awaitContender;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.blockout.backend.announcements.application.ManageDraft.Submission;
import com.blockout.backend.announcements.domain.Message;
import com.blockout.backend.announcements.domain.PublicationPeriod.ReplacementConflict;
import com.blockout.backend.announcements.domain.PublicationPeriod.ScheduleConflict;
import com.blockout.backend.announcements.support.PublishingScenario;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@DisplayName("Publication acceptance under the locked shared draft")
class PublishAnnouncementIntegrationTest extends PublishingScenario {
  @Autowired private PublishAnnouncement publications;
  @Autowired private ManageDraft drafts;
  @Autowired private TransactionTemplate tx;

  @Test
  @DisplayName("Rechecks the confirmed live target and publishes only the submitted snapshot")
  void acceptsOnlyTheConfirmedSnapshotAndRechecksTheLiveTarget() {
    // Given
    EditableAnnouncementResponse first =
        publications.publish(OPERATOR, submission("A", 10, 12), null);
    when(clock.instant()).thenReturn(NOW.plusSeconds(5));
    EditableAnnouncementResponse second =
        publications.publish(OTHER, submission("B", 10, 12), first.getId());
    drafts.save(OTHER, submission("Other draft", 15, 16));
    Submission confirmed = submission("Confirmed", 10, 12);
    when(clock.instant()).thenReturn(NOW.plusSeconds(10));

    // When / Then
    assertThatThrownBy(() -> publications.publish(OPERATOR, confirmed, first.getId()))
        .isInstanceOf(ReplacementConflict.class);
    assertThat(drafts.read(OPERATOR).getDraft().getMessage().getTitle()).isEqualTo("Other draft");

    sql.update("UPDATE announcement SET link_clicks = 7 WHERE id = ?", second.getId());
    EditableAnnouncementResponse accepted =
        publications.publish(OPERATOR, confirmed, second.getId());
    assertThat(accepted.getMessage().getTitle()).isEqualTo("Confirmed");
    assertThat(drafts.read(OTHER).getDraft()).isNull();
    assertThat(
            sql.queryForObject(
                "SELECT ends_at FROM announcement WHERE id = ?",
                OffsetDateTime.class,
                second.getId()))
        .isEqualTo(accepted.getStartsAt());
    assertThat(
            sql.queryForList("SELECT link_clicks FROM announcement ORDER BY starts_at", Long.class))
        .containsExactly(0L, 7L, 0L);
  }

  @Test
  @DisplayName("Serializes overlapping schedules even when there is no publication to lock")
  void serializesOverlappingSchedulesEvenInAnEmptyCalendar() throws Exception {
    // Given
    Submission first = submission("First", 12, 14);
    Submission overlapping = submission("Overlapping", 14, 16);
    try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
      // When
      List<Future<?>> schedules =
          tx.execute(
              status -> {
                // Hold the first operator's account until the second editor waits for the draft.
                int account =
                    sql.queryForObject(
                        "SELECT pg_backend_pid() FROM account WHERE id = ? FOR UPDATE",
                        Integer.class,
                        OPERATOR);
                Future<?> publishing =
                    workers.submit(() -> publications.publish(OPERATOR, first, null));
                int editor = awaitContender(sql, account);
                Future<?> competing =
                    workers.submit(() -> publications.publish(OTHER, overlapping, null));
                awaitContender(sql, editor);
                return List.of(publishing, competing);
              });

      // Then
      schedules.getFirst().get(15, TimeUnit.SECONDS);
      assertThatThrownBy(() -> schedules.getLast().get(15, TimeUnit.SECONDS))
          .hasCauseInstanceOf(ScheduleConflict.class);
    }
    assertThat(sql.queryForList("SELECT title FROM announcement", String.class))
        .containsExactly("First");
  }

  private static Submission submission(String title, int start, int end) {
    return new Submission(
        new Message(Message.WordingMode.SHARED, title, null, null, null, null),
        List.of(),
        LocalDate.of(2026, 6, start),
        LocalDate.of(2026, 6, end));
  }
}
