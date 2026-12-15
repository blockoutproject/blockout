package com.blockout.backend.notifications.infrastructure;

import com.blockout.backend.notifications.application.PushSubscriptionConflictException;
import com.blockout.backend.notifications.application.PushSubscriptionStore;
import com.blockout.backend.notifications.domain.NotificationFamily;
import com.blockout.backend.notifications.domain.NotificationRetention;
import com.blockout.backend.notifications.infrastructure.PushSubscriptionRepository.AccountTarget;
import com.blockout.backend.sporting.application.ConsultationMatchSelection;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Bounded destination checks and versioned association writes under account locks. */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Transactional(propagation = Propagation.MANDATORY)
public class JpaPushSubscriptionStore implements PushSubscriptionStore {
  private final PushSubscriptionRepository subscriptions;
  private final PushSubscriptionPersistenceMapper mapper;
  private final EntityManager entities;
  private final ConsultationMatchSelection sporting;

  /** {@inheritDoc} */
  @Override
  public Map<UUID, List<Target>> targets(List<UUID> accountIds) {
    return subscriptions.targets(accountIds.toArray(UUID[]::new)).stream()
        .collect(
            Collectors.groupingBy(
                AccountTarget::accountId,
                Collectors.mapping(AccountTarget::target, Collectors.toList())));
  }

  /** {@inheritDoc} */
  @Override
  public Set<Destination> current(
      List<Destination> destinations, UUID matchId, NotificationFamily family, Instant now) {
    // One entry per owner, match and family keeps the join bounded by the device IDs.
    CriteriaBuilder builder = entities.getCriteriaBuilder();
    CriteriaQuery<Destination> query = builder.createQuery(Destination.class);
    Root<NotificationEntity> entry = query.from(NotificationEntity.class);
    Root<PushSubscriptionEntity> device = query.from(PushSubscriptionEntity.class);
    query
        .select(
            builder.construct(
                Destination.class,
                entry.get("id"),
                entry.get("accountId"),
                builder.construct(
                    Target.class,
                    device.get("id"),
                    device.get("revision"),
                    device.get("expoPushToken"))))
        .where(
            entry.get("id").in(destinations.stream().map(Destination::entryId).toList()),
            entry.get("accountId").in(destinations.stream().map(Destination::accountId).toList()),
            device.get("id").in(destinations.stream().map(d -> d.target().id()).toList()),
            builder.equal(device.get("accountId"), entry.get("accountId")),
            builder.equal(entry.get("matchId"), matchId),
            builder.equal(entry.get("family"), family),
            builder.greaterThan(entry.get("createdAt"), now.minus(NotificationRetention.RETENTION)),
            entry.get("matchId").in(sporting.visibleIds(query, builder)));
    return Set.copyOf(entities.createQuery(query).getResultList());
  }

  /** {@inheritDoc} */
  @Override
  public List<Association> affected(Registration registration) {
    return List.copyOf(
        subscriptions.affected(
            registration.id(), registration.installationId(), registration.expoPushToken()));
  }

  /** {@inheritDoc} */
  @Override
  public Replacement replace(Registration registration, List<Association> lockedBindings) {
    PushSubscriptionEntity entity =
        subscriptions.findBySubscriptionId(registration.id()).orElse(null);
    if (entity != null && !entity.getAccountId().equals(registration.accountId())) {
      throw new PushSubscriptionConflictException();
    }
    for (Association binding : lockedBindings) {
      if (!binding.id().equals(registration.id())) {
        subscriptions.removeExact(binding.accountId(), binding.id());
      }
    }
    boolean created = entity == null;
    if (created) {
      entity =
          new PushSubscriptionEntity(
              registration.id(),
              registration.installationId(),
              registration.accountId(),
              registration.expoPushToken());
      entities.persist(entity);
    } else {
      mapper.update(registration, entity);
      // JPA dirty checking alone would not advance an unchanged-address registration.
      entities.lock(entity, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
    }
    entities.flush();
    return new Replacement(mapper.toView(entity), created);
  }

  /** {@inheritDoc} */
  @Override
  public void remove(UUID accountId, UUID id) {
    subscriptions.removeExact(accountId, id);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public boolean invalidate(UUID id, long revision, String address) {
    return subscriptions.invalidate(id, revision, address) != 0;
  }
}
