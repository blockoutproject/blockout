package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;

/** One eligible HTTP page and its already admitted needs. Re-evaluate lateness at each start. */
record FfvbRead(
    URI url,
    List<Target> targets,
    BooleanSupplier ready,
    Runnable fetch,
    @Nullable Instant queuedAt,
    Role fallback) {

  FfvbRead(URI url, List<Target> targets, BooleanSupplier ready, Runnable fetch) {
    this(url, targets, ready, fetch, null, Role.SUPPLEMENT);
  }

  /** Entries and club sheets outside a competition admission age from the actual request. */
  static FfvbRead external(URI url, Instant queuedAt, boolean discovery) {
    return new FfvbRead(
        url,
        List.of(),
        () -> true,
        () -> {},
        queuedAt,
        discovery ? Role.DISCOVERY : Role.SUPPLEMENT);
  }

  enum Role {
    ACTIVE,
    MONITORING,
    DISCOVERY,
    SUPPLEMENT
  }

  record Priority(double delay, Role role, Instant due, URI url) {
    boolean precedes(Priority other, boolean fifth) {
      if (fifth) {
        boolean background = role != Role.ACTIVE;
        if (background != (other.role != Role.ACTIVE)) {
          return background;
        }
        if (background && !due.equals(other.due)) {
          return due.isBefore(other.due);
        }
      }
      if (delay != other.delay) {
        return delay > other.delay;
      }
      if (role != other.role) {
        return role.compareTo(other.role) < 0;
      }
      return due.equals(other.due) ? url.compareTo(other.url) < 0 : due.isBefore(other.due);
    }
  }

  Priority priority(Instant now, boolean fifth) {
    if (queuedAt != null) {
      int period = fallback == Role.DISCOVERY ? 360 : 1440;
      return new Priority(
          (double) Duration.between(queuedAt, now).toMillis() / period, fallback, queuedAt, url);
    }
    Role role = Role.SUPPLEMENT;
    double delay = 0;
    Instant due = now;
    Instant oldest = now;
    for (Target target : targets) {
      Role need = role(target);
      if (need.compareTo(role) < 0) {
        role = need;
      }
      if (target.dueAt() == null || target.intervalMinutes() == null) {
        continue;
      }
      Instant at = target.dueAt();
      double relative = (double) Duration.between(at, now).toMillis() / target.intervalMinutes();
      if (relative > delay || relative == delay && at.isBefore(due)) {
        delay = relative;
        due = at;
      }
      if (at.isBefore(oldest)) {
        oldest = at;
      }
    }
    return new Priority(delay, role, fifth && role != Role.ACTIVE ? oldest : due, url);
  }

  private static Role role(Target target) {
    if (Boolean.TRUE.equals(target.active())) {
      return Role.ACTIVE;
    }
    if (target.kind() == CollectionTargetKindEnum.DISCOVERY) {
      return Role.DISCOVERY;
    }
    return target.pointsFollowUp() ? Role.SUPPLEMENT : Role.MONITORING;
  }
}
