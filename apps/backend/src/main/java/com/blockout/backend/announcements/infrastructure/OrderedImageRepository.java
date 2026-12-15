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
      select i from OrderedImageEntity i left join i.announcement a
      where i.id = :id and (i.draft is not null or a.endsAt > :now or i.position = 0)
      """)
  Optional<OrderedImageEntity> forOperator(UUID id, Instant now);

  @Transactional(readOnly = true)
  @Query(
      """
      select i from OrderedImageEntity i join i.announcement a
      where i.id = :imageId and a.id = :id and a.startsAt <= :now and a.endsAt > :now
      """)
  Optional<OrderedImageEntity> active(UUID id, UUID imageId, Instant now);

  OrderedImageEntity save(OrderedImageEntity image);

  void delete(OrderedImageEntity image);
}
