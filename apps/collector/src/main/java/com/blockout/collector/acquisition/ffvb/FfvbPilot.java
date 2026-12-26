package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.Access;
import com.blockout.collector.acquisition.application.CollectionBackend.ControlWork;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.collector.generated.ingestion.model.CollectionSeasonStateEnum;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;

/** A single FFVB scheduler owns the session, including its transport callbacks. */
final class FfvbPilot {
  private final Clock clock;
  private final FfvbPilotProperties settings;
  @Getter private final FfvbPilotScope scope;
  @Getter private final UUID controlId;
  private final long end;
  private long starts;
  private boolean authorized;
  private volatile boolean closed;

  FfvbPilot(Clock clock, FfvbPilotProperties settings) {
    this.clock = clock;
    this.settings = settings;
    controlId = settings.controlId();
    scope = new FfvbPilotScope(settings.pools());
    starts = settings.starts();
    end = Math.addExact(starts, settings.limit());
  }

  void check(CollectionBackend backend, UUID incarnation, Access access) {
    if (!authorized) {
      CollectionBackend.Runtime current = backend.current();
      require(
          current.revision() == settings.revision() && incarnation.equals(current.incarnationId()));
      authorized = true;
    }
    require(!access.reserved() && access.hold() == null && access.starts() == starts);
    requireSlot();
  }

  void requireSlot() {
    if (!authorized || !canStartAt(clock.instant())) {
      throw new PermitUnavailable(null);
    }
  }

  boolean canStartAt(Instant at) {
    return !closed && !scope.done() && starts < end && at.isBefore(settings.expiresAt());
  }

  void close() {
    closed = true;
  }

  void consume() {
    requireSlot();
    starts++;
  }

  void requireControl(ControlWork control) {
    require(
        control != null
            && controlId.equals(control.id())
            && control.family() == CollectionFamilyEnum.FFVB
            && control.enabled()
            && control.seasonState() == CollectionSeasonStateEnum.ACTIVE
            && control.requestId() == null);
  }

  /** Only a proven non-send can leave the original GET awaiting handoff. */
  void export(FfvbRead visit, FfvbRequestBudget.Turn turn) {
    requireSlot();
    Runnable supplement = visit.supplement;
    visit.supplement = null;
    try {
      supplement.run();
    } catch (PermitUnavailable refused) {
      if (!refused.isExchangeStarted() && turn.startedAt() == null) {
        visit.supplement = supplement;
      }
      throw refused;
    }
  }

  static void require(boolean valid) {
    if (!valid) {
      throw new IllegalStateException("FFVB qualification stopped");
    }
  }
}
