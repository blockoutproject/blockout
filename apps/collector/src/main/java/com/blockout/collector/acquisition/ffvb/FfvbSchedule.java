package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Fact;
import com.blockout.collector.acquisition.application.CollectionBackend.Role;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** One evaluation of a complete control. Only a verified start discharges a due check. */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
final class FfvbSchedule {
  private static final Duration SWEEP = Duration.ofHours(6);
  private static final Duration MONITOR = Duration.ofHours(1);
  static final Duration HALF_HOUR = Duration.ofMinutes(30);
  private static final Duration FAST = Duration.ofMinutes(4);
  private static final Duration SLOW = Duration.ofMinutes(10);
  static final Duration POINTS = Duration.ofMinutes(5);
  static final Duration POINTS_WINDOW = Duration.ofMinutes(15);

  private final Instant now;
  private final Function<Target, Instant> firstSeen;
  private final @Nullable ReleasedExport released;
  private final List<Need> needs = new ArrayList<>();
  private @Nullable Instant nextDue;

  /** Evidence for one decision after a required export. It grants no right to fetch. */
  record ReleasedExport(UUID control, Set<Target> calendars, Instant startedAt, Instant endedAt) {
    boolean blocked(Fact fact, Instant due, Instant end) {
      return fact.verified()
          && fact.readStartedAt() != null
          && startedAt.isAfter(fact.missingSetPointsSince())
          && startedAt.isBefore(due)
          && endedAt.isAfter(end)
          && calendars.contains(fact.target());
    }
  }

  /** The proposed initial scope omits optional rights and outstanding transfers. */
  record Plan(
      List<Role> selection, List<Group> groups, List<Need> needs, @Nullable Instant nextDue) {}

  /** One reason for service. Several reasons can refer to the same calendar or table. */
  record Need(Target target, Instant due, Duration period, FfvbRead.Role role, boolean committed) {}

  /** One qualified reference, with independent roles and no implicit rights over other pools. */
  record Group(
      String reference,
      List<Role> roles,
      List<Need> needs,
      Set<UUID> points,
      @Nullable CollectionSourceScopeEnum level) {
    FfvbRead.Priority priority(Instant now, boolean fifth) {
      return priority(now, fifth, needs);
    }

    FfvbRead.Priority priority(Instant now, boolean fifth, List<Need> remaining) {
      FfvbRead.Role category = FfvbRead.Role.SUPPLEMENT;
      Instant oldest = remaining.getFirst().due();
      Instant due = oldest;
      double delay = 0;
      for (Need need : remaining) {
        if (need.role().compareTo(category) < 0) {
          category = need.role();
        }
        if (need.due().isBefore(oldest)) {
          oldest = need.due();
        }
        double score =
            (double) Duration.between(need.due(), now).toMillis() / need.period().toMinutes();
        if (score > delay || score == delay && need.due().isBefore(due)) {
          delay = score;
          due = need.due();
        }
      }
      return new FfvbRead.Priority(
          delay,
          category,
          fifth && category != FfvbRead.Role.ACTIVE ? oldest : due,
          URI.create(reference));
    }
  }

  /** The reader retains first sight of previously unserved roles across repeated evaluations. */
  static Plan plan(
      List<Fact> facts,
      Instant now,
      Function<Target, Instant> firstSeen,
      Map<UUID, Instant> recheck,
      @Nullable ReleasedExport released) {
    return new FfvbSchedule(now, firstSeen, released).evaluate(facts, recheck);
  }

  private Plan evaluate(List<Fact> facts, Map<UUID, Instant> recheck) {
    Set<UUID> discovering = new HashSet<>();
    for (Fact fact : facts) {
      if (fact.target().kind() == CollectionTargetKindEnum.DISCOVERY) {
        boolean due = catalogue(fact, recheck.get(fact.target().sourceBindingId()));
        if (fact.committed() || due) {
          discovering.add(fact.target().sourceBindingId());
        }
      }
    }
    for (Fact fact : facts) {
      if (fact.target().kind() != CollectionTargetKindEnum.DISCOVERY
          && !discovering.contains(fact.target().sourceBindingId())) {
        pool(fact);
      }
    }
    return FfvbScheduleGroups.plan(facts, needs, nextDue);
  }

  private Instant first(Fact fact) {
    return fact.firstEligibleAt() == null ? firstSeen.apply(fact.target()) : fact.firstEligibleAt();
  }

  private boolean catalogue(Fact fact, Instant recheck) {
    Instant last = fact.lastVerifiedStart();
    Instant due = last == null ? first(fact) : nextSweep(fact.target().scopeId(), last);
    if (recheck != null && recheck.isBefore(due)) {
      due = recheck;
    }
    if (!fact.verified() && fact.readStartedAt() != null) {
      Instant attempted = fact.readStartedAt();
      Instant retry =
          Instant.ofEpochSecond(
              (Math.floorDiv(attempted.getEpochSecond(), HALF_HOUR.toSeconds()) + 1)
                  * HALF_HOUR.toSeconds());
      if (retry.isAfter(now)) {
        wakeAt(retry);
        return false;
      }
      if (due.isAfter(attempted)) {
        due = attempted;
      }
    }
    return offer(fact, due, SWEEP, FfvbRead.Role.DISCOVERY);
  }

  /** Bind each recurring catalogue to a stable position in the six-hour sweep. */
  private static Instant nextSweep(UUID binding, Instant last) {
    long minute = Math.floorDiv(last.getEpochSecond(), 60);
    long delay = Math.floorMod(binding.hashCode() - minute - 1, SWEEP.toMinutes()) + 1;
    return Instant.ofEpochSecond((minute + delay) * 60);
  }

  private void pool(Fact fact) {
    boolean calendar = fact.target().kind() == CollectionTargetKindEnum.CALENDAR;
    Instant last = fact.lastVerifiedStart();
    Duration period =
        calendar && fact.verified() && !fact.hasFixtures() ? Duration.ofDays(1) : MONITOR;
    offer(fact, last == null ? first(fact) : last.plus(period), period, FfvbRead.Role.MONITORING);
    if (calendar) {
      for (Instant start : fact.pendingStarts()) {
        fixture(fact, start);
      }
      for (Instant change : fact.finalChanges()) {
        check(fact, change.plus(FAST), FAST);
      }
      points(fact);
    } else if (fact.doubtSince() != null) {
      Instant since = fact.doubtSince();
      check(fact, since.plus(FAST), FAST);
      check(fact, since.plus(Duration.ofMinutes(12)), Duration.ofMinutes(8));
      check(fact, since.plus(HALF_HOUR), Duration.ofMinutes(18));
    }
  }

  private void check(Fact fact, Instant due, Duration period) {
    if (fact.lastVerifiedStart() == null || fact.lastVerifiedStart().isBefore(due)) {
      offer(fact, due, period, FfvbRead.Role.ACTIVE);
    }
  }

  private void fixture(Fact fact, Instant start) {
    Instant last = fact.lastVerifiedStart();
    Instant fast = start.plus(Duration.ofMinutes(45));
    Instant slower = start.plus(Duration.ofHours(3));
    Instant end = start.plus(Duration.ofHours(5));
    if (now.isBefore(fast)) {
      if (last == null || !last.isAfter(start.minus(MONITOR))) {
        offer(fact, start.minus(HALF_HOUR), MONITOR, FfvbRead.Role.MONITORING);
      }
      wakeAt(fast);
    } else if (now.isBefore(end)) {
      boolean rapid = now.isBefore(slower);
      Instant entry = rapid ? fast : slower;
      Duration period = rapid ? FAST : SLOW;
      offer(
          fact,
          last == null || last.isBefore(entry) ? entry : last.plus(period),
          period,
          FfvbRead.Role.ACTIVE);
      wakeAt(rapid ? slower : end);
    } else if (last == null || last.isBefore(end)) {
      offer(fact, end, MONITOR, FfvbRead.Role.MONITORING);
    }
  }

  private void points(Fact fact) {
    Instant missing = fact.missingSetPointsSince();
    if (missing == null) {
      return;
    }
    Instant due = missing.plus(POINTS);
    // An actual attempt consumes this one opportunity, even if the transfer fails.
    if (fact.readStartedAt() != null && !fact.readStartedAt().isBefore(due)) {
      return;
    }
    Instant end = missing.plus(POINTS_WINDOW);
    if (released != null && released.blocked(fact, due, end)) {
      end = missing.plus(HALF_HOUR);
    }
    if (!now.isAfter(end)) {
      offer(fact, due, POINTS, FfvbRead.Role.SUPPLEMENT);
    }
  }

  private boolean offer(Fact fact, Instant due, Duration period, FfvbRead.Role role) {
    if (due.isAfter(now)) {
      wakeAt(due);
      return false;
    }
    needs.add(new Need(fact.target(), due, period, role, fact.committed()));
    return true;
  }

  private void wakeAt(Instant at) {
    if (nextDue == null || at.isBefore(nextDue)) {
      nextDue = at;
    }
  }
}
