package com.blockout.backend.collection.application.model;

import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.generated.ingestion.model.ExchangePurposeEnum;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** F01 controls the scope and order of observations. Readers decide when and how to obtain them. */
public final class CollectionExchange {
  private CollectionExchange() {}

  public record Key(UUID scopeId, CollectionTargetKindEnum kind) {
    public Key(Target target) {
      this(target.scopeId(), target.kind());
    }
  }

  /** One referenced role in an initial scope or a proposed group. */
  public record Role(
      UUID scopeId,
      CollectionTargetKindEnum kind,
      UUID sourceBindingId,
      String reference,
      boolean optional) {}

  /** One ordered observation can require several independently authorized transfers. */
  public record Held(
      UUID cycleId,
      Target target,
      boolean additional,
      UUID reservationId,
      Long readOrdinal,
      boolean optional,
      String reference,
      Instant startedAt) {}

  /** Evidence available before admission. Missing timestamps never imply a successful read. */
  public record Fact(
      Target target,
      CollectionSourceScopeEnum level,
      Instant firstEligibleAt,
      Instant readStartedAt,
      Instant lastVerifiedStart,
      boolean verified,
      boolean hasFixtures,
      List<Instant> pendingStarts,
      Instant missingSetPointsSince,
      List<Instant> finalChanges,
      Instant doubtSince,
      boolean committed) {}

  public record Page(List<Fact> items, UUID nextAfterId) {}

  /** Current transport evidence. The collector determines scope identity and retry eligibility. */
  public record ScopeFailure(UUID scopeKey, int failures, Instant failedAt) {}

  public record Request(
      UUID incarnationId,
      CollectionProviderEnum provider,
      ExchangePurposeEnum purpose,
      UUID controlId,
      Long revision,
      UUID followUpId,
      UUID validationCycleId,
      UUID previousReservationId,
      List<Role> roles) {}

  public record Grant(
      UUID cycleId, long cycleOrder, long readOrdinal, Target target, boolean optional) {}

  public record Reservation(UUID reservationId, List<Grant> grants) {}
}
