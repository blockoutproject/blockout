package com.blockout.backend.announcements.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.blockout.backend.announcements.domain.InvalidAnnouncement;
import com.blockout.backend.announcements.infrastructure.OrderedImageEntity;
import com.blockout.backend.announcements.infrastructure.SharedDraftRepository;
import com.blockout.backend.generated.mobile.model.AnnouncementImageRequest;
import com.blockout.backend.shared.image.ImageObjects;
import com.blockout.backend.testsupport.InMemoryS3;
import com.blockout.backend.testsupport.PostgresTestConfiguration;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@SpringBootTest
@Import(PostgresTestConfiguration.class)
@DisplayName("Private announcement images")
class AnnouncementImagesIntegrationTest {
  @Autowired private AnnouncementImages images;
  @Autowired private SharedDraftRepository drafts;
  @Autowired private TransactionTemplate tx;
  @Autowired private JdbcTemplate sql;
  @Autowired private ImageObjects objects;
  @MockitoSpyBean private InMemoryS3 storage;

  @Test
  void rejectsUnmatchedFilesAndACombinedSixthImage() {
    var retained = new AnnouncementImageRequest().retainedImageId(UUID.randomUUID());
    assertThatThrownBy(() -> AnnouncementImages.prepare(List.of(retained), List.of(new byte[0])))
        .isInstanceOf(InvalidAnnouncement.class);
    assertThatThrownBy(
            () -> AnnouncementImages.prepare(List.of(new AnnouncementImageRequest()), List.of()))
        .isInstanceOf(InvalidAnnouncement.class);
    assertThatThrownBy(
            () -> AnnouncementImages.prepare(Collections.nCopies(6, retained), List.of()))
        .isInstanceOf(InvalidAnnouncement.class);
  }

  @Test
  void rollsBackTheBatchAndKeepsTheOriginalWhenTheSecondUploadFails() throws Exception {
    var bytes = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(3, 5, BufferedImage.TYPE_INT_RGB), "png", bytes);
    byte[] png = bytes.toByteArray();
    var entry = new AnnouncementImageRequest();
    var first = AnnouncementImages.prepare(List.of(entry), List.of(png));
    OrderedImageEntity original =
        tx.execute(status -> images.replaceDraft(drafts.currentForUpdate(), first).getFirst());
    assertThat(original.getObjectKey()).startsWith("images/announcements/");
    var retain = new AnnouncementImageRequest().retainedImageId(original.getId());
    assertThatThrownBy(
            () ->
                tx.execute(
                    status ->
                        images.replaceDraft(
                            drafts.currentForUpdate(),
                            AnnouncementImages.prepare(List.of(retain, retain), List.of()))))
        .isInstanceOf(InvalidAnnouncement.class);

    var next = AnnouncementImages.prepare(List.of(entry, entry), List.of(png, png));
    doCallRealMethod()
        .doThrow(SdkClientException.create("Synthetic failure"))
        .when(storage)
        .putObject(any(PutObjectRequest.class), any(RequestBody.class));
    assertThatThrownBy(
            () -> tx.execute(status -> images.replaceDraft(drafts.currentForUpdate(), next)))
        .isInstanceOf(DataAccessResourceFailureException.class);

    var uploads = ArgumentCaptor.forClass(PutObjectRequest.class);
    verify(storage, times(3)).putObject(uploads.capture(), any(RequestBody.class));
    String rolledBack = uploads.getAllValues().get(1).key();
    assertThatThrownBy(() -> objects.read(rolledBack))
        .isInstanceOf(DataAccessResourceFailureException.class);
    assertThat(sql.queryForList("select id from announcement_image", UUID.class))
        .containsExactly(original.getId());
    assertThat(objects.read(original.getObjectKey())).isEqualTo(png);
    tx.executeWithoutResult(status -> images.replaceDraft(drafts.currentForUpdate(), List.of()));
    assertThatThrownBy(() -> objects.read(original.getObjectKey()))
        .isInstanceOf(DataAccessResourceFailureException.class);
  }
}
