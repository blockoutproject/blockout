package com.blockout.backend.announcements.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockout.backend.announcements.domain.InvalidAnnouncement;
import com.blockout.backend.generated.mobile.model.AnnouncementImageRequest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Announcement image selection")
class AnnouncementImagesTest {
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
}
