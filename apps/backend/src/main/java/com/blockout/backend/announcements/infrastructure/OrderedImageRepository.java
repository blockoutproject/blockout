package com.blockout.backend.announcements.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

public interface OrderedImageRepository extends Repository<OrderedImageEntity, UUID> {
  List<OrderedImageEntity> findByDraftOrderByPosition(SharedDraftEntity draft);

  record ImageReference(String objectKey, String mediaType, int width, int height) {}

  String FILE =
      """
      SELECT NEW com.blockout.backend.announcements.infrastructure.OrderedImageRepository$ImageReference(
        i.objectKey, i.mediaType, i.width, i.height)
      FROM OrderedImageEntity i
      """;

  @Transactional(readOnly = true)
  @Query(
      FILE
          + """
      LEFT JOIN i.announcement a
      WHERE i.id = :id AND (i.draft IS NOT NULL OR a.endsAt > :now OR i.position = 0)
      """)
  Optional<ImageReference> forOperator(UUID id, Instant now);

  @Transactional(readOnly = true)
  @Query(
      FILE
          + """
      JOIN i.announcement a
      WHERE i.id = :imageId AND a.id = :id AND a.startsAt <= :now AND a.endsAt > :now
      """)
  Optional<ImageReference> active(UUID id, UUID imageId, Instant now);

  OrderedImageEntity save(OrderedImageEntity image);

  void delete(OrderedImageEntity image);
}
