package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.service.FfvbCollectionPolicy.Demand;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.generated.ingestion.model.FfvbPurposeEnum;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * An untrusted proposal identifies the winning publication. Only current backend evidence grants
 * roles.
 */
public record FfvbSelection(
    UUID incarnationId,
    FfvbPurposeEnum purpose,
    UUID controlId,
    Long revision,
    UUID followUpId,
    UUID validationCycleId,
    UUID previousReservationId,
    URI url,
    List<Role> roles) {
  public record Role(UUID scopeId, CollectionTargetKindEnum kind, UUID sourceBindingId) {
    private static Role of(Target target) {
      return new Role(target.scopeId(), target.kind(), target.sourceBindingId());
    }
  }

  record Selected(List<Target> targets, Set<Target> optional) {}

  void validate() {
    boolean publication = purpose == FfvbPurposeEnum.PUBLICATION;
    boolean continuation = purpose == FfvbPurposeEnum.CONTINUATION;
    boolean controlled = publication || continuation;
    if (controlled != (controlId != null)
        || controlled != (revision != null)
        || (purpose == FfvbPurposeEnum.VALIDATION) != (validationCycleId != null)
        || continuation != (previousReservationId != null)
        || publication != (roles != null && !roles.isEmpty())
        || (!publication && (url != null || followUpId != null))
        || (publication && roles.stream().anyMatch(Objects::isNull))) {
      throw CollectionConflictException.invalidContext();
    }
  }

  /**
   * Recheck under the control lock. A same-pool counterpart may become mandatory before admission.
   */
  Selected resolve(List<Demand> current, Instant now) {
    Set<Role> requested = new HashSet<>(roles);
    if (requested.size() != roles.size()) {
      throw CollectionConflictException.invalidContext();
    }
    List<Target> selected = new ArrayList<>();
    Set<UUID> pools = new HashSet<>();
    boolean alternative = false;
    for (Demand demand : current) {
      Target target = demand.target();
      if (!requested.contains(Role.of(target))) {
        continue;
      }
      if (!demand.available(now) || !due(demand, now) || !covers(target)) {
        throw CollectionConflictException.invalidContext();
      }
      if (target.poolId() != null) {
        pools.add(target.poolId());
      }
      alternative |= !Objects.equals(target.url(), address());
      selected.add(onSelectedPage(target));
    }
    if (selected.size() != roles.size()
        || (alternative && pools.size() < 2)
        || (pools.isEmpty() && selected.size() != 1)) {
      throw CollectionConflictException.invalidContext();
    }
    Set<Target> optional = new HashSet<>();
    for (Demand demand : current) {
      Target target = demand.target();
      if (!demand.available(now)
          || !pools.contains(target.poolId())
          || requested.contains(Role.of(target))
          || !covers(target)) {
        continue;
      }
      Target counterpart = onSelectedPage(target);
      selected.add(counterpart);
      if (!due(demand, now)) {
        optional.add(counterpart);
      }
    }
    return new Selected(selected, optional);
  }

  private boolean due(Demand demand, Instant now) {
    return demand.deadlines().stream().anyMatch(deadline -> deadline.due(now));
  }

  private String address() {
    return url == null ? null : url.toString();
  }

  private boolean covers(Target target) {
    return Objects.equals(target.url(), address())
        || (url != null && address().equals(target.aliasUrl()));
  }

  private Target onSelectedPage(Target target) {
    return Objects.equals(target.url(), address())
        ? target
        : target.toBuilder().url(address()).aliasUrl(target.url()).build();
  }
}
