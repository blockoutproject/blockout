package com.blockout.backend.announcements.application;

import com.blockout.backend.announcements.domain.InvalidAnnouncement;
import com.blockout.backend.announcements.infrastructure.AnnouncementEntity;
import com.blockout.backend.announcements.infrastructure.OrderedImageEntity;
import com.blockout.backend.announcements.infrastructure.OrderedImageRepository;
import com.blockout.backend.announcements.infrastructure.OrderedImageRepository.ImageReference;
import com.blockout.backend.announcements.infrastructure.SharedDraftEntity;
import com.blockout.backend.generated.mobile.model.AnnouncementImageRequest;
import com.blockout.backend.shared.image.ImageDecoder;
import com.blockout.backend.shared.image.ImageObjects;
import com.blockout.backend.shared.image.ImageObjects.Category;
import com.blockout.backend.shared.image.ImageObjects.Change;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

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

  Image read(ImageReference image) {
    return new Image(
        objects.read(image.objectKey()), image.mediaType(), image.width(), image.height());
  }

  public static List<Selection> prepare(
      List<AnnouncementImageRequest> entries, List<byte[]> files) {
    if (entries.stream().filter(entry -> entry.getRetainedImageId() == null).count()
        != files.size()) {
      throw new InvalidAnnouncement();
    }
    Iterator<byte[]> next = files.iterator();
    List<Selection> ordered = new ArrayList<>();
    for (AnnouncementImageRequest entry : entries) {
      UUID id = entry.getRetainedImageId();
      Image upload = id == null ? decode(next.next()) : null;
      ordered.add(new Selection(id, entry.getTitle(), entry.getText(), upload));
    }
    return ordered;
  }

  private static Image decode(byte[] bytes) {
    try {
      ImageDecoder.DecodedImage image =
          ImageDecoder.decode(
              bytes,
              true,
              header -> {
                if (!header.withinDecodedBufferBudget()) {
                  throw new InvalidAnnouncement();
                }
              });
      BufferedImage pixels = image.pixels();
      Image upload = new Image(bytes, image.mediaType(), pixels.getWidth(), pixels.getHeight());
      pixels.flush();
      return upload;
    } catch (ImageDecoder.UnsupportedFormatException unsupported) {
      throw new UnsupportedFormat();
    } catch (IOException invalid) {
      throw new InvalidAnnouncement();
    }
  }

  /** Upload each new part once, keeping equal files distinct and in submitted order. */
  Batch upload(Change change, List<Selection> entries) {
    List<Prepared> ordered = new ArrayList<>();
    for (Selection entry : entries) {
      Image file = entry.upload();
      String key =
          file == null
              ? null
              : change.upload(Category.ANNOUNCEMENTS, file.bytes(), file.mediaType());
      ordered.add(new Prepared(entry, key));
    }
    return new Batch(change, ordered);
  }

  private record Prepared(Selection selection, String key) {}

  /** Resolves retained IDs only within the locked source in the accepting transaction. */
  @RequiredArgsConstructor
  final class Batch {
    private final Change change;
    private final List<Prepared> entries;

    List<OrderedImageEntity> replaceDraft(SharedDraftEntity draft) {
      return replace(images.findByDraftOrderByPosition(draft), image -> image.saveTo(draft));
    }

    List<OrderedImageEntity> replacePublication(AnnouncementEntity target) {
      return replace(target.getImages(), image -> image.publish(target));
    }

    private List<OrderedImageEntity> replace(
        List<OrderedImageEntity> current, Consumer<OrderedImageEntity> assignOwner) {
      Map<UUID, OrderedImageEntity> remaining = new HashMap<>();
      for (OrderedImageEntity image : current) {
        remaining.put(image.getId(), image);
      }
      List<OrderedImageEntity> ordered = new ArrayList<>();
      for (Prepared prepared : entries) {
        Selection entry = prepared.selection();
        OrderedImageEntity image;
        if (entry.retainedId() != null) {
          image = remaining.remove(entry.retainedId());
          if (image == null) {
            throw new InvalidAnnouncement();
          }
        } else {
          Image file = entry.upload();
          String key = change.replace(null, prepared.key());
          image = new OrderedImageEntity(key, file.mediaType(), file.width(), file.height());
          assignOwner.accept(image);
        }
        image.place(ordered.size(), entry.title(), entry.text());
        if (image.getId() == null) {
          images.save(image);
        }
        ordered.add(image);
      }
      for (OrderedImageEntity removed : remaining.values()) {
        images.delete(removed);
        change.replace(removed.getObjectKey(), null);
      }
      return ordered;
    }
  }

  public static final class UnsupportedFormat extends RuntimeException {}
}
