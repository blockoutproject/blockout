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

  @Transactional(readOnly = true)
  @Query(
      """
      SELECT i FROM OrderedImageEntity i LEFT JOIN i.announcement a
      WHERE i.id = :id AND (i.draft IS NOT NULL OR a.endsAt > :now OR i.position = 0)
      """)
  Optional<OrderedImageEntity> forOperator(UUID id, Instant now);

  @Transactional(readOnly = true)
  @Query(
      "SELECT i FROM OrderedImageEntity i JOIN i.announcement a "
          + "WHERE i.id = :imageId AND a.id = :id AND "
          + AnnouncementRepository.ACTIVE)
  Optional<OrderedImageEntity> active(UUID id, UUID imageId, Instant now);

  OrderedImageEntity save(OrderedImageEntity image);

  void delete(OrderedImageEntity image);
}
