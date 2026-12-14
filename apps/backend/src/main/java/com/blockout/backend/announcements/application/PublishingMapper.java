package com.blockout.backend.announcements.application;

import static com.blockout.backend.shared.mapping.TemporalMapping.toDate;

import com.blockout.backend.announcements.domain.Message;
import com.blockout.backend.announcements.infrastructure.AnnouncementEntity;
import com.blockout.backend.announcements.infrastructure.OrderedImageEntity;
import com.blockout.backend.config.MappingConfiguration;
import com.blockout.backend.generated.mobile.api.AnnouncementPublishingApi;
import com.blockout.backend.generated.mobile.model.AnnouncementImageResponse;
import com.blockout.backend.generated.mobile.model.AnnouncementMessageRequest;
import com.blockout.backend.generated.mobile.model.AnnouncementMessageResponse;
import com.blockout.backend.generated.mobile.model.AnnouncementStageEnum;
import com.blockout.backend.generated.mobile.model.AnnouncementTotalsResponse;
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.springframework.web.util.UriTemplate;

/** Map the same ordered content with the backend image addresses for the selected operation. */
@Mapper(config = MappingConfiguration.class)
public interface PublishingMapper {
  UriTemplate IMAGE_PATH =
      new UriTemplate(AnnouncementPublishingApi.PATH_GET_OPERATOR_ANNOUNCEMENT_IMAGE);

  @Mapping(target = "confirmed", ignore = true)
  Message message(AnnouncementMessageRequest input);

  default AnnouncementMessageResponse message(Message fields, List<OrderedImageEntity> images) {
    return message(fields, images, id -> IMAGE_PATH.expand(id).toString());
  }

  @Mapping(target = "additionalProperties", ignore = true)
  AnnouncementMessageResponse message(
      Message fields, List<OrderedImageEntity> images, @Context Function<UUID, String> imageUrl);

  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(target = "url", expression = "java(imageUrl.apply(image.getId()))")
  AnnouncementImageResponse image(
      OrderedImageEntity image, @Context Function<UUID, String> imageUrl);

  static AnnouncementStageEnum stage(AnnouncementEntity row, Instant now) {
    return row.getStartsAt().isAfter(now)
        ? AnnouncementStageEnum.SCHEDULED
        : AnnouncementStageEnum.ACTIVE;
  }

  static String label(AnnouncementEntity row, OrderedImageEntity first) {
    return row.getMessage()
        .label(first == null ? null : first.getTitle(), first == null ? null : first.getText());
  }

  static AnnouncementTotalsResponse totals(AnnouncementEntity row) {
    return new AnnouncementTotalsResponse(
        row.getAutomaticDisplays(), row.getVoluntaryOpenings(), row.getLinkClicks());
  }

  default EditableAnnouncementResponse editable(
      AnnouncementEntity row, List<OrderedImageEntity> images, Instant now) {
    return new EditableAnnouncementResponse(
        row.getId(),
        stage(row, now),
        toDate(row.getStartsAt()),
        toDate(row.getEndsAt()),
        message(row.getMessage(), images));
  }
}
