package com.blockout.backend.announcements.application;

import com.blockout.backend.announcements.domain.InvalidAnnouncement;
import com.blockout.backend.announcements.infrastructure.AnnouncementEntity;
import com.blockout.backend.announcements.infrastructure.OrderedImageEntity;
import com.blockout.backend.announcements.infrastructure.OrderedImageRepository;
import com.blockout.backend.announcements.infrastructure.SharedDraftEntity;
import com.blockout.backend.generated.mobile.model.AnnouncementImageRequest;
import com.blockout.backend.shared.image.ImageDecoder;
import com.blockout.backend.shared.image.ImageObjects;
import com.blockout.backend.shared.image.ImageObjects.Category;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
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

  public record Selection(UUID retainedId, String title, String text, Image upload) {}

  public record Image(byte[] bytes, String mediaType, int width, int height) {
    @Override
    public boolean equals(Object other) {
      return other instanceof Image image
          && width == image.width
          && height == image.height
          && Objects.equals(mediaType, image.mediaType)
          && Arrays.equals(bytes, image.bytes);
    }

    @Override
    public int hashCode() {
      return 31 * Objects.hash(mediaType, width, height) + Arrays.hashCode(bytes);
    }

    @Override
    public String toString() {
      return "Image[mediaType=" + mediaType + ", width=" + width + ", height=" + height + "]";
    }
  }

  Image read(OrderedImageEntity image) {
    return new Image(
        objects.read(image.getObjectKey()),
        image.getMediaType(),
        image.getWidth(),
        image.getHeight());
  }

  public static List<Selection> prepare(
      List<AnnouncementImageRequest> entries, List<byte[]> files) {
    if (entries.stream().filter(entry -> entry.getRetainedImageId() == null).count()
        != files.size()) {
      throw new InvalidAnnouncement();
    }
    var next = files.iterator();
    List<Selection> ordered = new ArrayList<>();
    for (var entry : entries) {
      UUID id = entry.getRetainedImageId();
      var upload = id == null ? decode(next.next()) : null;
      ordered.add(new Selection(id, entry.getTitle(), entry.getText(), upload));
    }
    return ordered;
  }

  private static Image decode(byte[] bytes) {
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
      var upload = new Image(bytes, image.mediaType(), pixels.getWidth(), pixels.getHeight());
      pixels.flush();
      return upload;
    } catch (ImageDecoder.UnsupportedFormatException unsupported) {
      throw new UnsupportedFormat();
    } catch (IOException invalid) {
      throw new InvalidAnnouncement();
    }
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public List<OrderedImageEntity> replaceDraft(SharedDraftEntity draft, List<Selection> entries) {
    return replace(images.findByDraftOrderByPosition(draft), entries, image -> image.saveTo(draft));
  }

  @Transactional(propagation = Propagation.MANDATORY)
  List<OrderedImageEntity> replacePublication(AnnouncementEntity target, List<Selection> entries) {
    return replace(target.getImages(), entries, image -> image.publish(target));
  }

  /** Every ID is consumed once. Only leftover objects retire on commit. */
  private List<OrderedImageEntity> replace(
      List<OrderedImageEntity> current,
      List<Selection> entries,
      Consumer<OrderedImageEntity> assignOwner) {
    Map<UUID, OrderedImageEntity> remaining = new HashMap<>();
    for (var image : current) {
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
        Image file = entry.upload();
        String key = objects.replace(Category.ANNOUNCEMENTS, null, file.bytes(), file.mediaType());
        image = new OrderedImageEntity(key, file.mediaType(), file.width(), file.height());
        assignOwner.accept(image);
      }
      image.place(ordered.size(), entry.title(), entry.text());
      if (image.getId() == null) {
        images.save(image);
      }
      ordered.add(image);
    }
    for (var removed : remaining.values()) {
      images.delete(removed);
      objects.replace(Category.ANNOUNCEMENTS, removed.getObjectKey(), null, null);
    }
    return ordered;
  }

  public static final class UnsupportedFormat extends RuntimeException {}
}
