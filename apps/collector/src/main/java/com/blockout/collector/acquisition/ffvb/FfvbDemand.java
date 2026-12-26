package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackend.Access;
import com.blockout.collector.acquisition.application.CollectionBackend.ControlWork;
import com.blockout.collector.acquisition.application.CollectionBackend.Fact;
import com.blockout.collector.acquisition.application.CollectionBackend.Facts;
import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.CollectionMetrics;
import com.blockout.collector.acquisition.ffvb.FfvbRead.Key;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Group;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Need;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.Plan;
import com.blockout.collector.acquisition.ffvb.FfvbSchedule.ReleasedExport;
import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.ExchangeHoldEnum;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Reads one complete decision for the dispatcher. Remember ages and failures, never permissions.
 */
final class FfvbDemand {
  private final CollectionBackend backend;
  private final MeterRegistry meters;
  private Map<Scope, Instant> firstSeen = Map.of();
  private final Map<Key, Failure> failures = new HashMap<>();
  private @Nullable ReleasedExport released;

  private volatile double lastSuccess = Double.NaN;
  private volatile double nextStart = Double.NaN;
  private volatile String suspension;

  FfvbDemand(CollectionBackend backend, MeterRegistry meters) {
    this.backend = backend;
    this.meters = meters;
    CollectionMetrics.record(
        () -> {
          Gauge.builder(
                  "collection.ffvb.admission.last.success.time", this, demand -> demand.lastSuccess)
              .description(
                  "Latest complete FFVB demand evaluation across all controls, in Unix time")
              .baseUnit("seconds")
              .register(meters);
          Gauge.builder("collection.ffvb.access.next.start.time", this, demand -> demand.nextStart)
              .description("Earliest possible FFVB start at the last access check, in Unix time")
              .baseUnit("seconds")
              .register(meters);
          for (String reason : List.of("reserved", "temporary", "review")) {
            Gauge.builder(
                    "collection.ffvb.access.suspended", this, demand -> demand.suspended(reason))
                .tag("reason", reason)
                .register(meters);
          }
        });
  }

  private double suspended(String reason) {
    String current = suspension;
    if (current == null) {
      return Double.NaN;
    }
    return reason.equals(current) ? 1 : 0;
  }

  /** An outstanding reservation or a review has no known automatic release time. */
  void access(Access access, Instant earliest) {
    if (access.reserved() || access.hold() == ExchangeHoldEnum.REVIEW) {
      suspension = access.reserved() ? "reserved" : access.hold().getValue();
      nextStart = Double.NaN;
      return;
    }
    suspension = access.hold() == null ? "" : access.hold().getValue();
    Instant retry = access.retryAfter();
    nextStart =
        retry != null && retry.isAfter(earliest)
            ? retry.getEpochSecond()
            : earliest.getEpochSecond();
  }

  /** Shared reads leave the individual link and round of each role unchanged. */
  private record Scope(Key role, URI link, String tour) {
    Scope(Target target) {
      this(new Key(target), target.url(), target.tourReference());
    }
  }

  /** The second consecutive failure isolates this scope until the menu is verified. */
  private record Failure(Scope scope, @Nullable Instant isolatedAt) {}

  void structure(Target target, boolean valid, Instant now) {
    Scope scope = new Scope(target);
    Failure previous = failures.get(scope.role());
    boolean sameScope = previous != null && previous.scope().equals(scope);
    if (sameScope && previous.isolatedAt() != null) {
      return;
    }
    if (valid) {
      failures.remove(scope.role());
    } else {
      failures.put(scope.role(), new Failure(scope, sameScope ? now : null));
    }
  }

  /** Discard retired scopes only for bindings present in this evaluation. */
  private Map<UUID, Instant> recheck(List<Fact> facts, Set<Scope> current) {
    if (failures.isEmpty()) {
      return Map.of();
    }
    Set<UUID> bindings = new HashSet<>();
    Map<UUID, Instant> verified = new HashMap<>();
    for (Fact fact : facts) {
      bindings.add(fact.target().sourceBindingId());
      if (fact.target().kind() == CollectionTargetKindEnum.DISCOVERY
          && fact.verified()
          && fact.lastVerifiedStart() != null) {
        verified.put(fact.target().sourceBindingId(), fact.lastVerifiedStart());
      }
    }
    failures
        .values()
        .removeIf(
            failure -> {
              UUID binding = failure.scope().role().binding();
              Instant last = verified.get(binding);
              Instant since = failure.isolatedAt();
              boolean requalified = since != null && last != null && !last.isBefore(since);
              return bindings.contains(binding)
                  && (!current.contains(failure.scope()) || requalified);
            });
    Map<UUID, Instant> pending = new HashMap<>();
    facts.removeIf(
        fact -> {
          Key role = new Key(fact.target());
          Failure failure = failures.get(role);
          if (failure == null || failure.isolatedAt() == null) {
            return false;
          }
          pending.merge(role.binding(), failure.isolatedAt(), (a, b) -> a.isBefore(b) ? a : b);
          return true;
        });
    return pending;
  }

  /** A shorter reservation cannot have covered the entire +5 through +15 minute window. */
  void released(UUID control, List<Grant> grants, Instant startedAt, Instant endedAt) {
    if (endedAt.isAfter(startedAt.plus(FfvbSchedule.POINTS_WINDOW.minus(FfvbSchedule.POINTS)))) {
      Set<Target> calendars =
          grants.stream().map(Grant::target).collect(Collectors.toUnmodifiableSet());
      released = new ReleasedExport(control, calendars, startedAt, endedAt);
    }
  }

  /** Failed reads leave the previous ages intact and publish no partial demand samples. */
  Map<UUID, Plan> evaluate(UUID incarnationId, List<ControlWork> controls, Instant now) {
    return evaluate(incarnationId, controls, now, null);
  }

  Map<UUID, Plan> evaluate(
      UUID incarnationId, List<ControlWork> controls, Instant now, @Nullable FfvbPilot pilot) {
    List<Fact> selected = List.of();
    // A missed or unconfirmed decision cannot renew the release opportunity.
    ReleasedExport last = released;
    released = null;
    Map<Scope, Instant> current = new HashMap<>();
    Map<UUID, Plan> plans = new LinkedHashMap<>();
    List<Fact> all = new ArrayList<>();
    for (ControlWork control : controls) {
      ReleasedExport previous = last != null && last.control().equals(control.id()) ? last : null;
      Duration window = previous == null ? FfvbSchedule.POINTS_WINDOW : FfvbSchedule.HALF_HOUR;
      List<Fact> facts = read(incarnationId, control, now, window);
      for (Fact fact : facts) {
        Scope scope = new Scope(fact.target());
        current.put(scope, firstSeen.getOrDefault(scope, now));
      }
      Map<UUID, Instant> recheck = recheck(facts, current.keySet());
      Plan plan =
          FfvbSchedule.plan(
              facts, now, target -> current.get(new Scope(target)), recheck, previous);
      if (pilot != null && pilot.getControlId().equals(control.id())) {
        selected = facts;
      }
      plans.put(control.id(), plan);
      all.addAll(facts);
    }
    firstSeen = current;
    CollectionMetrics.record(
        () -> {
          measure(all, plans.values(), now);
          lastSuccess = now.getEpochSecond();
        });
    if (pilot != null) {
      UUID id = pilot.getControlId();
      FfvbPilot.require(plans.containsKey(id));
      return Map.of(id, pilot.getScope().select(selected, plans.get(id)));
    }
    return plans;
  }

  private List<Fact> read(UUID incarnationId, ControlWork control, Instant now, Duration window) {
    // Cover the return to hourly monitoring and the pre-match check before the next minute poll.
    Instant from = now.minus(Duration.ofHours(6));
    Instant through = now.plus(Duration.ofMinutes(31));
    // The lower evidence bound is exclusive at database precision. Include the endpoint.
    Instant after = now.minus(window).minus(1, ChronoUnit.MICROS);
    Instant pointsThrough = now.minus(FfvbSchedule.POINTS);
    List<Fact> result = new ArrayList<>();
    Set<UUID> cursors = new HashSet<>();
    UUID cursor = null;
    do {
      Facts page =
          backend.facts(
              incarnationId,
              control.id(),
              control.revision(),
              from,
              through,
              after,
              pointsThrough,
              cursor);
      if (page == null) {
        throw new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null);
      }
      result.addAll(page.items());
      cursor = page.nextAfterId();
      if (cursor != null && (!cursors.add(cursor) || page.items().isEmpty())) {
        throw new CollectionBackendFailure(CollectionBackendFailure.Kind.UNCONFIRMED, null);
      }
    } while (cursor != null);
    return result;
  }

  private static String level(@Nullable CollectionSourceScopeEnum level) {
    return level == null ? "unknown" : level.getValue();
  }

  private static void keepEarliest(Map<Target, Need> earliest, Need need) {
    earliest.merge(need.target(), need, (a, b) -> a.due().isBefore(b.due()) ? a : b);
  }

  /** Only the first emitted request of a periodic page serves its due roles. */
  void started(Group group, @Nullable Instant start) {
    if (start == null) {
      return;
    }
    CollectionMetrics.record(
        () -> {
          Map<Target, Need> earliest = new HashMap<>();
          for (Need need : group.needs()) {
            if (need.target().kind() != CollectionTargetKindEnum.DISCOVERY) {
              keepEarliest(earliest, need);
            }
          }
          for (Need need : earliest.values()) {
            meters
                .timer(
                    "collection.ffvb.admission.start.delay",
                    "level",
                    level(group.level()),
                    "role",
                    need.target().kind().getValue())
                .record(Duration.between(need.due(), start));
          }
        });
  }

  /** Count a role once, at its oldest due reason, across every evaluated control and page. */
  private void measure(List<Fact> facts, Collection<Plan> plans, Instant now) {
    Map<Target, Need> earliest = new HashMap<>();
    Set<UUID> discovering = new HashSet<>();
    for (Plan plan : plans) {
      for (Need need : plan.needs()) {
        if (need.target().kind() == CollectionTargetKindEnum.DISCOVERY) {
          discovering.add(need.target().sourceBindingId());
        } else {
          keepEarliest(earliest, need);
        }
      }
    }
    for (Fact fact : facts) {
      if (fact.target().kind() == CollectionTargetKindEnum.DISCOVERY && fact.committed()) {
        discovering.add(fact.target().sourceBindingId());
      }
    }
    Map<String, List<Fact>> levels =
        facts.stream()
            .filter(fact -> !discovering.contains(fact.target().sourceBindingId()))
            .collect(Collectors.groupingBy(fact -> level(fact.level())));
    levels.forEach(
        (level, candidates) -> {
          long unresolved =
              candidates.stream()
                  .filter(
                      fact ->
                          fact.target().kind() == CollectionTargetKindEnum.STANDINGS
                              && fact.doubtSince() != null)
                  .count();
          meters.summary("collection.ffvb.standings.unresolved", "level", level).record(unresolved);
          for (CollectionTargetKindEnum kind :
              List.of(CollectionTargetKindEnum.CALENDAR, CollectionTargetKindEnum.STANDINGS)) {
            List<Fact> matching =
                candidates.stream().filter(fact -> fact.target().kind() == kind).toList();
            measureRole(Tags.of("level", level, "role", kind.getValue()), matching, earliest, now);
          }
        });
  }

  private void measureRole(Tags role, List<Fact> facts, Map<Target, Need> earliest, Instant now) {
    int missing = 0;
    List<Need> available = new ArrayList<>();
    List<Need> committed = new ArrayList<>();
    for (Fact fact : facts) {
      Instant verified = fact.lastVerifiedStart();
      if (verified == null || verified.isAfter(now)) {
        missing++;
      } else {
        meters
            .timer("collection.ffvb.acquisition.age", role)
            .record(Duration.between(verified, now));
      }
      Need need = earliest.get(fact.target());
      if (need != null) {
        (need.committed() ? committed : available).add(need);
      }
    }
    meters.summary("collection.ffvb.acquisition.missing", role).record(missing);
    recordDue(role.and("outcome", "available"), available, now);
    recordDue(role.and("outcome", "committed"), committed, now);
  }

  private void recordDue(Tags bucket, List<Need> needs, Instant now) {
    meters.summary("collection.ffvb.admission.due", bucket).record(needs.size());
    needs.stream()
        .map(Need::due)
        .min(Instant::compareTo)
        .ifPresent(
            oldest ->
                meters
                    .timer("collection.ffvb.admission.oldest.delay", bucket)
                    .record(Duration.between(oldest, now)));
  }
}
