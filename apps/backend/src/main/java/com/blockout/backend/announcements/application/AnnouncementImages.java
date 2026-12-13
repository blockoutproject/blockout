package com.blockout.backend.announcements.application;

import com.blockout.backend.announcements.domain.InvalidAnnouncement;
import com.blockout.backend.announcements.infrastructure.OrderedImageEntity;
import com.blockout.backend.announcements.infrastructure.OrderedImageRepository;
import com.blockout.backend.announcements.infrastructure.SharedDraftEntity;
import com.blockout.backend.generated.mobile.model.AnnouncementImageRequest;
import com.blockout.backend.shared.image.ImageDecoder;
import com.blockout.backend.shared.image.ImageObjects;
import com.blockout.backend.shared.image.ImageObjects.Category;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Validate the whole batch before locking, then resolve only images of the locked source. */
@Component
@RequiredArgsConstructor
public class AnnouncementImages {
  private final OrderedImageRepository images;
  private final ImageObjects objects;

  public record Selection(UUID retainedId, String title, String text, Upload upload) {}

  public record Upload(byte[] bytes, String mediaType, int width, int height) {}

  public static List<Selection> prepare(
      List<AnnouncementImageRequest> entries, List<byte[]> files) {
    if (entries.size() > 5
        || entries.stream().anyMatch(java.util.Objects::isNull)
        || entries.stream().filter(entry -> entry.getRetainedImageId() == null).count()
            != files.size()) {
      throw new InvalidAnnouncement();
    }
    var next = files.iterator();
    return entries.stream()
        .map(
            entry ->
                new Selection(
                    entry.getRetainedImageId(),
                    entry.getTitle(),
                    entry.getText(),
                    entry.getRetainedImageId() == null ? decode(next.next()) : null))
        .toList();
  }

  private static Upload decode(byte[] bytes) {
    if (bytes.length > 5 * 1024 * 1024) {
      throw new TooLarge();
    }
    try {
      var image =
          ImageDecoder.decode(
              bytes,
              true,
              header -> {
                if (!header.withinDecodedBufferBudget()) {
                  throw new InvalidAnnouncement();
                }
              });
      var pixels = image.pixels();
      var upload = new Upload(bytes, image.mediaType(), pixels.getWidth(), pixels.getHeight());
      pixels.flush();
      return upload;
    } catch (ImageDecoder.UnsupportedFormatException unsupported) {
      throw new UnsupportedFormat();
    } catch (IOException invalid) {
      throw new InvalidAnnouncement();
    }
  }

  /** Every ID is consumed once. Only leftover objects retire on commit. */
  @Transactional(propagation = Propagation.MANDATORY)
  public List<OrderedImageEntity> replaceDraft(SharedDraftEntity draft, List<Selection> entries) {
    Map<UUID, OrderedImageEntity> remaining = new HashMap<>();
    for (var image : images.findByDraftOrderByPosition(draft)) {
      remaining.put(image.getId(), image);
    }
    List<OrderedImageEntity> ordered = new ArrayList<>();
    for (Selection entry : entries) {
      OrderedImageEntity image;
      if (entry.retainedId() != null) {
        image = remaining.remove(entry.retainedId());
        if (image == null) {
          throw new InvalidAnnouncement();
        }
      } else {
        Upload file = entry.upload();
        String key = objects.replace(Category.ANNOUNCEMENTS, null, file.bytes(), file.mediaType());
        image = new OrderedImageEntity(draft, key, file.mediaType(), file.width(), file.height());
        images.save(image);
      }
      image.place(ordered.size(), entry.title(), entry.text());
      ordered.add(image);
    }
    for (var removed : remaining.values()) {
      images.delete(removed);
      objects.replace(Category.ANNOUNCEMENTS, removed.getObjectKey(), null, null);
    }
    return ordered;
  }

  public static final class TooLarge extends RuntimeException {}

  public static final class UnsupportedFormat extends RuntimeException {}
}
