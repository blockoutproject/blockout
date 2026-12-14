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
      where i.id = :id and (i.draft is not null or a.endsAt > :now)
      """)
  Optional<OrderedImageEntity> editable(UUID id, Instant now);

  OrderedImageEntity save(OrderedImageEntity image);

  void delete(OrderedImageEntity image);
}
