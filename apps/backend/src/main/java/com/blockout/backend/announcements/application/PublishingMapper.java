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
import com.blockout.backend.generated.mobile.model.EditableAnnouncementResponse;
import java.time.Instant;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.springframework.web.util.UriTemplate;

/** Operator snapshots contain scoped backend addresses, never private object keys. */
@Mapper(config = MappingConfiguration.class)
public interface PublishingMapper {
  UriTemplate IMAGE_PATH =
      new UriTemplate(AnnouncementPublishingApi.PATH_GET_OPERATOR_ANNOUNCEMENT_IMAGE);

  @Mapping(target = "confirmed", ignore = true)
  Message message(AnnouncementMessageRequest input);

  @Mapping(target = "additionalProperties", ignore = true)
  AnnouncementMessageResponse message(Message fields, List<OrderedImageEntity> images);

  @Mapping(target = "additionalProperties", ignore = true)
  @Mapping(target = "url", expression = "java(IMAGE_PATH.expand(image.getId()).toString())")
  AnnouncementImageResponse image(OrderedImageEntity image);

  default EditableAnnouncementResponse editable(
      AnnouncementEntity row, List<OrderedImageEntity> images, Instant now) {
    return new EditableAnnouncementResponse(
        row.getId(),
        row.getStartsAt().isAfter(now)
            ? AnnouncementStageEnum.SCHEDULED
            : AnnouncementStageEnum.ACTIVE,
        toDate(row.getStartsAt()),
        toDate(row.getEndsAt()),
        message(row.getMessage(), images));
  }
}
