package com.blockout.backend.announcements.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.blockout.backend.announcements.application.ManageDraft.Submission;
import com.blockout.backend.announcements.domain.InvalidAnnouncement;
import com.blockout.backend.announcements.domain.Message;
import com.blockout.backend.announcements.support.PublishingScenario;
import com.blockout.backend.generated.mobile.model.AnnouncementDraftResponse;
import com.blockout.backend.generated.mobile.model.AnnouncementImageRequest;
import com.blockout.backend.generated.mobile.model.AnnouncementStageEnum;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import com.blockout.backend.shared.image.ImageObjects;
import com.blockout.backend.testsupport.InMemoryS3;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@DisplayName("Private announcement images")
class AnnouncementImagesIntegrationTest extends PublishingScenario {
  @Autowired private ManageDraft drafts;
  @Autowired private ManageAnnouncement changes;
  @Autowired private PublishAnnouncement publications;
  @Autowired private ReadPublishing reads;
  @Autowired private ImageObjects objects;
  @Autowired private TransactionTemplate transactions;
  @MockitoSpyBean private InMemoryS3 storage;

  @Test
  @DisplayName("Rejects extra and missing files")
  void rejectsExtraAndMissingFiles() {
    // Given
    UUID id = UUID.fromString("93cbdd9a-7aa0-475b-98f2-4c37768b0c41");
    AnnouncementImageRequest retained = new AnnouncementImageRequest().retainedImageId(id);

    // When / Then
    assertThatThrownBy(() -> AnnouncementImages.prepare(List.of(retained), List.of(new byte[0])))
        .isInstanceOf(InvalidAnnouncement.class);
    assertThatThrownBy(
            () -> AnnouncementImages.prepare(List.of(new AnnouncementImageRequest()), List.of()))
        .isInstanceOf(InvalidAnnouncement.class);
  }

  @Test
  @DisplayName("Rejects a duplicate retained ID without changing the saved image")
  void rejectsADuplicateRetainedId() throws Exception {
    // Given
    AnnouncementImageRequest entry = new AnnouncementImageRequest();
    AnnouncementDraftResponse original =
        drafts.save(OPERATOR, submission(List.of(entry), image(2, 3)));
    AnnouncementImageRequest retained = retained(original.getMessage().getImages().getFirst());
    Submission duplicate = submission(List.of(retained, retained));

    // When / Then
    assertThatThrownBy(() -> drafts.save(OPERATOR, duplicate))
        .isInstanceOf(InvalidAnnouncement.class);
    assertThat(drafts.read(OPERATOR).getDraft()).isEqualTo(original);
  }

  @Test
  @DisplayName("Retires an unpublished replacement when PostgreSQL rejects the draft write")
  void discardsUnpublishedReplacementOnFlushFailure() throws Exception {
    // Given
    AnnouncementImageRequest entry = new AnnouncementImageRequest();
    Submission first = submission(List.of(entry), image(2, 3));
    AnnouncementDraftResponse original = drafts.save(OPERATOR, first);
    UUID id = original.getMessage().getImages().getFirst().getId();
    // PostgreSQL cannot store the embedded zero in a text column.
    Message invalid = new Message(Message.WordingMode.SHARED, "Bad\0title", null, null, null, null);
    Submission replacement =
        new Submission(invalid, submission(List.of(entry), image(3, 4)).images(), null, null);

    // When / Then
    assertThatThrownBy(() -> drafts.save(OPERATOR, replacement))
        .hasRootCauseInstanceOf(PSQLException.class);
    assertThat(drafts.read(OPERATOR).getDraft()).isEqualTo(original);
    assertThat(reads.image(OPERATOR, id)).contains(first.images().getFirst().upload());
    storage.assertDiscarded(uploads(2).getLast());
  }

  @Test
  @DisplayName("Discards the entire batch after the second upload loses its acknowledgement")
  void cleansUpBothUploadsAndKeepsTheOriginal() throws Exception {
    // Given
    byte[] png = image(3, 5);
    AnnouncementImageRequest entry = new AnnouncementImageRequest();
    Submission first = submission(List.of(entry), png);
    AnnouncementDraftResponse original = drafts.save(OPERATOR, first);
    UUID id = original.getMessage().getImages().getFirst().getId();
    Submission next = submission(List.of(entry, entry), png, png);
    doCallRealMethod()
        .doAnswer(
            call -> {
              call.callRealMethod();
              throw SdkClientException.create("Synthetic lost acknowledgement");
            })
        .when(storage)
        .putObject(any(PutObjectRequest.class), any(RequestBody.class));

    // When / Then
    assertThatThrownBy(() -> drafts.save(OPERATOR, next))
        .isInstanceOf(DataAccessResourceFailureException.class);

    List<PutObjectRequest> uploads = uploads(3);
    assertThat(uploads).allMatch(upload -> upload.key().startsWith("images/announcements/"));
    storage.assertDiscarded(uploads.get(1));
    storage.assertDiscarded(uploads.getLast());
    assertThat(drafts.read(OPERATOR).getDraft()).isEqualTo(original);
    assertThat(reads.image(OPERATOR, id)).contains(first.images().getFirst().upload());
  }

  @ParameterizedTest(name = "Retain the displaced image = {0}")
  @ValueSource(booleans = {true, false})
  @DisplayName("Keeps only the last successful draft when another editor saves during upload")
  void letsAnotherOperatorSaveDuringUpload(boolean retainOriginal) throws Exception {
    // Given
    AnnouncementImageRequest entry = new AnnouncementImageRequest();
    AnnouncementDraftResponse original =
        drafts.save(OPERATOR, submission(List.of(entry), image(2, 3)));
    AnnouncementImageRequest retained = retained(original.getMessage().getImages().getFirst());
    Submission pending =
        submission(retainOriginal ? List.of(retained, entry) : List.of(entry), image(3, 4));
    Submission competing = submission(List.of(entry), image(4, 5));
    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
      doAnswer(
              call -> {
                Object response = call.callRealMethod();
                worker.submit(() -> drafts.save(OTHER, competing)).get(10, TimeUnit.SECONDS);
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                return response;
              })
          .doCallRealMethod()
          .when(storage)
          .putObject(any(PutObjectRequest.class), any(RequestBody.class));

      // When / Then
      if (retainOriginal) {
        assertThatThrownBy(() -> drafts.save(OPERATOR, pending))
            .isInstanceOf(InvalidAnnouncement.class);
      } else {
        drafts.save(OPERATOR, pending);
      }
    }

    List<PutObjectRequest> uploads = uploads(3);
    storage.assertDiscarded(uploads.getFirst());
    storage.assertDiscarded(retainOriginal ? uploads.get(1) : uploads.getLast());
    String winner = (retainOriginal ? uploads.getLast() : uploads.get(1)).key();
    assertThat(sql.queryForList("SELECT object_key FROM announcement_image", String.class))
        .containsExactly(winner);
    assertThat(objects.read(winner)).isEqualTo(retainOriginal ? image(4, 5) : image(3, 4));
  }

  @Test
  @DisplayName("Checks the operator grant before uploading")
  void refusesUploadWithoutPermission() throws Exception {
    // Given
    Submission input = submission(List.of(new AnnouncementImageRequest()), image(2, 3));
    sql.update("DELETE FROM account_permission WHERE account_id = ?", OPERATOR);

    // When / Then
    assertThatThrownBy(() -> drafts.save(OPERATOR, input))
        .isInstanceOf(AccessDeniedException.class);
    verify(storage, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
  }

  @Test
  @DisplayName("Rechecks a grant withdrawn during upload and drops the refused object")
  void refusesARevokedOperatorAfterUpload() throws Exception {
    // Given
    Submission input = submission(List.of(new AnnouncementImageRequest()), image(2, 3));
    doAnswer(
            call -> {
              Object response = call.callRealMethod();
              transactions.executeWithoutResult(
                  status -> {
                    sql.queryForObject(
                        "SELECT id FROM account WHERE id = ? FOR UPDATE", UUID.class, OPERATOR);
                    sql.update("DELETE FROM account_permission WHERE account_id = ?", OPERATOR);
                  });
              return response;
            })
        .when(storage)
        .putObject(any(PutObjectRequest.class), any(RequestBody.class));

    // When / Then
    assertThatThrownBy(() -> drafts.save(OPERATOR, input))
        .isInstanceOf(AccessDeniedException.class);
    assertThat(drafts.read(OTHER).getDraft()).isNull();
    storage.assertDiscarded(uploads(1).getFirst());
  }

  @ParameterizedTest(name = "Previously published = {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("Rejects missing and ended publications before uploading a correction")
  void refusesAnUnavailableTargetBeforeUpload(boolean ended) throws Exception {
    // Given
    LocalDate day = LocalDate.of(2026, 6, 10);
    Submission input = submission(List.of(new AnnouncementImageRequest()), image(2, 3));
    Submission correction = new Submission(input.message(), input.images(), null, day.plusDays(1));
    EditableAnnouncementResponse live =
        publications.publish(OPERATOR, new Submission(input.message(), List.of(), day, day), null);
    when(clock.instant()).thenReturn(live.getEndsAt().toInstant());
    UUID target = ended ? live.getId() : UUID.fromString("03821b0a-dfd1-4d7b-bba7-56cf269ddaaf");

    // When / Then
    assertThatThrownBy(
            () -> changes.change(OPERATOR, target, AnnouncementStageEnum.ACTIVE, correction, null))
        .isInstanceOf(ReadPublishing.NotFound.class);
    verify(storage, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
  }

  @Test
  @DisplayName("Refuses a scheduled correction before upload if the publication is already live")
  void refusesAStaleStageBeforeUpload() throws Exception {
    // Given
    LocalDate day = LocalDate.of(2026, 6, 11);
    Submission input = submission(List.of(new AnnouncementImageRequest()), image(2, 3));
    EditableAnnouncementResponse target =
        publications.publish(OPERATOR, new Submission(input.message(), List.of(), day, day), null);
    Submission correction = new Submission(input.message(), input.images(), day, day);
    when(clock.instant()).thenReturn(target.getStartsAt().toInstant());

    // When / Then
    assertThatThrownBy(
            () ->
                changes.change(
                    OPERATOR, target.getId(), AnnouncementStageEnum.SCHEDULED, correction, null))
        .isInstanceOf(ManageAnnouncement.StageConflict.class);
    verify(storage, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
  }

  @Test
  @DisplayName("Retains the final image when a publication is replaced during a correction upload")
  void refusesACorrectionAfterReplacement() throws Exception {
    // Given
    LocalDate day = LocalDate.of(2026, 6, 10);
    Submission original = submission(List.of(new AnnouncementImageRequest()), image(2, 3));
    UUID id =
        publications
            .publish(
                OPERATOR, new Submission(original.message(), original.images(), day, day), null)
            .getId();
    Submission input = submission(List.of(new AnnouncementImageRequest()), image(3, 4));
    Submission correction = new Submission(input.message(), input.images(), null, day);
    Message replacement =
        new Message(Message.WordingMode.SHARED, "Replacement", null, null, null, null);
    when(clock.instant()).thenReturn(NOW.plusSeconds(5));
    doAnswer(
            call -> {
              Object result = call.callRealMethod();
              publications.publish(OTHER, new Submission(replacement, List.of(), day, day), id);
              return result;
            })
        .when(storage)
        .putObject(any(PutObjectRequest.class), any(RequestBody.class));

    // When / Then
    assertThatThrownBy(
            () -> changes.change(OPERATOR, id, AnnouncementStageEnum.ACTIVE, correction, null))
        .isInstanceOf(ReadPublishing.NotFound.class);
    assertThat(reads.overview(OPERATOR).getActive().getMessage().getTitle())
        .isEqualTo("Replacement");
    List<PutObjectRequest> uploads = uploads(2);
    assertThat(
            sql.queryForList(
                "SELECT object_key FROM announcement_image WHERE announcement_id = ?",
                String.class,
                id))
        .containsExactly(uploads.getFirst().key());
    assertThat(objects.read(uploads.getFirst().key())).isEqualTo(image(2, 3));
    storage.assertDiscarded(uploads.getLast());
  }

  private List<PutObjectRequest> uploads(int expected) {
    ArgumentCaptor<PutObjectRequest> uploads = ArgumentCaptor.forClass(PutObjectRequest.class);
    verify(storage, times(expected)).putObject(uploads.capture(), any(RequestBody.class));
    return uploads.getAllValues();
  }

  private static Submission submission(List<AnnouncementImageRequest> entries, byte[]... files) {
    return new Submission(
        new Message(Message.WordingMode.SHARED, "Draft", null, null, null, null),
        AnnouncementImages.prepare(entries, List.of(files)),
        null,
        null);
  }
}
