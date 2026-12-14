package com.blockout.backend.announcements.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.blockout.backend.announcements.application.ManageDraft.Submission;
import com.blockout.backend.announcements.domain.Message;
import com.blockout.backend.announcements.domain.PublicationPeriod.ReplacementConflict;
import com.blockout.backend.announcements.domain.PublicationPeriod.ScheduleConflict;
import com.blockout.backend.announcements.support.PublishingScenario;
import com.blockout.backend.testsupport.PostgresTestDatabase;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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
  void acceptsOnlyTheConfirmedSnapshotAndRechecksTheLiveTarget() {
    var first = publications.publish(OPERATOR, submission("A", 10, 12), null);
    when(clock.instant()).thenReturn(NOW.plusSeconds(5));
    var second = publications.publish(OTHER, submission("B", 10, 12), first.getId());
    var later = publications.publish(OTHER, submission("Future", 13, 13), null);
    drafts.save(OTHER, submission("Other draft", 15, 16));
    var confirmed = submission("Confirmed", 10, 12);
    when(clock.instant()).thenReturn(NOW.plusSeconds(10));

    assertThatThrownBy(() -> publications.publish(OPERATOR, confirmed, first.getId()))
        .isInstanceOf(ReplacementConflict.class);
    assertThatThrownBy(
            () -> publications.publish(OPERATOR, submission("Too long", 10, 13), second.getId()))
        .isInstanceOf(ScheduleConflict.class);
    assertThat(drafts.read(OPERATOR).getDraft().getMessage().getTitle()).isEqualTo("Other draft");
    assertThat(
            sql.queryForList(
                "select id from announcement where ends_at > ? order by starts_at",
                UUID.class,
                java.sql.Timestamp.from(NOW.plusSeconds(10))))
        .containsExactly(second.getId(), later.getId());

    sql.update("update announcement set link_clicks = 7 where id = ?", second.getId());
    var accepted = publications.publish(OPERATOR, confirmed, second.getId());
    assertThat(accepted.getMessage().getTitle()).isEqualTo("Confirmed");
    assertThat(drafts.read(OTHER).getDraft()).isNull();
    assertThat(
            sql.queryForObject(
                "select ends_at from announcement where id = ?",
                java.time.OffsetDateTime.class,
                second.getId()))
        .isEqualTo(accepted.getStartsAt());
    assertThat(
            sql.queryForList("select link_clicks from announcement order by starts_at", Long.class))
        .containsExactly(0L, 7L, 0L, 0L);
  }

  @Test
  void serializesOverlappingSchedulesEvenInAnEmptyCalendar() throws Exception {
    var pid = new CompletableFuture<Integer>();
    try (var worker = Executors.newSingleThreadExecutor()) {
      Future<?> waiting =
          tx.execute(
              status -> {
                publications.publish(OPERATOR, submission("First", 12, 14), null);
                var pending =
                    worker.submit(
                        () ->
                            tx.executeWithoutResult(
                                other -> {
                                  pid.complete(
                                      sql.queryForObject("select pg_backend_pid()", Integer.class));
                                  publications.publish(
                                      OTHER, submission("Overlapping", 14, 16), null);
                                }));
                PostgresTestDatabase.awaitBlocked(sql, pid);
                return pending;
              });
      assertThatThrownBy(() -> waiting.get(15, TimeUnit.SECONDS))
          .hasCauseInstanceOf(ScheduleConflict.class);
    }
    assertThat(sql.queryForList("select title from announcement", String.class))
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
