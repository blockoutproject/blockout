package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectionBackend.ValidationWork;
import com.blockout.collector.acquisition.application.CollectorLifecycle.AdmittedCycle;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Group;
import com.blockout.collector.acquisition.ffvb.FfvbSourceDiscovery.Directory;
import com.blockout.collector.acquisition.ffvb.FfvbSourceDiscovery.Traversal;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One proposed read and only the state necessary to resume it at another authorized start. */
final class FfvbRead {
  final UUID control;
  final Group group;
  final Directory directory;
  final ValidationWork validation;
  final Instant due;
  AdmittedCycle candidate;
  List<Grant> initial;
  List<Target> afterMenu = List.of();
  UUID previous;
  FfvbExchange redirect;
  Traversal traversal;
  Runnable supplement;
  Instant periodicGetStartedAt;
  boolean done;

  FfvbRead(UUID control, Group group) {
    this(control, group, null, null, null);
  }

  FfvbRead(Directory directory) {
    this(null, null, directory, null, directory.due());
  }

  FfvbRead(ValidationWork candidate, Instant due) {
    this(null, null, null, candidate, due);
  }

  private FfvbRead(
      UUID control, Group group, Directory directory, ValidationWork validation, Instant due) {
    this.control = control;
    this.group = group;
    this.directory = directory;
    this.validation = validation;
    this.due = due;
  }

  /** A role has the same identity whether its page is individual or shared. */
  record Key(UUID binding, UUID scope, CollectionTargetKindEnum kind) {
    Key(Target target) {
      this(target.sourceBindingId(), target.scopeId(), target.kind());
    }

    Key(CollectionBackend.Role role) {
      this(role.sourceBindingId(), role.scopeId(), role.kind());
    }
  }

  /** Correlate transport failures without storing provider links or granting any rights. */
  UUID scopeKey() {
    return UUID.nameUUIDFromBytes(key().getBytes(StandardCharsets.UTF_8));
  }

  private String key() {
    if (group != null) {
      return group.reference();
    }
    return directory != null ? directory.url().toString() : validation.sourceBindingId().toString();
  }

  Priority priority(Instant now, boolean fifth) {
    if (supplement instanceof FfvbPassage.PendingExport export) {
      List<FfvbSchedule.Need> remaining =
          group.needs().stream()
              .filter(need -> export.keys().contains(new Key(need.target())))
              .toList();
      // A frozen calendar can outlive its points window. Only its mandatory CSV remains.
      if (remaining.isEmpty()) {
        return new Priority(
            0, Role.SUPPLEMENT, periodicGetStartedAt, URI.create(group.reference()));
      }
      return group.priority(now, fifth, remaining);
    }
    if (group != null) {
      return group.priority(now, fifth);
    }
    return new Priority(
        (double) Duration.between(due, now).toMillis() / 360,
        FfvbRead.Role.DISCOVERY,
        due,
        URI.create(key()));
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
}
