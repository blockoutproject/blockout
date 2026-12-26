package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Publication;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.CollectionMetrics;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.acquisition.application.ProviderObservation;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
import com.blockout.collector.acquisition.application.SportingObservation.CalendarTooLargeException;
import com.blockout.collector.acquisition.application.SportingObservation.Standings;
import com.blockout.collector.acquisition.ffvb.FfvbCalendar.ExportContext;
import com.blockout.collector.acquisition.ffvb.FfvbCalendar.Fixtures;
import com.blockout.collector.acquisition.ffvb.FfvbPage.ExportForm;
import com.blockout.collector.acquisition.ffvb.FfvbRead.Key;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.StandingsPublicationStateEnum;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** Groups only admitted scopes by complete URL. Decoded content lives for one read. */
@RequiredArgsConstructor
final class FfvbPassage {
  private final ProviderHttpClient http;
  private final Clock clock;
  private final MeterRegistry meters;
  private final Map<Key, FfvbComparison> comparisons;
  private final Set<Key> invalidRoles = new HashSet<>();

  boolean validStructure(Target target) {
    return !invalidRoles.contains(new Key(target));
  }

  /** One grant's read order and observation owner stay together, even across a shared CSV. */
  private record Role(Target target, long ordinal, PassageObservations owner, boolean optional) {
    void fail(RuntimeException failure) {
      owner.acquisitionFailed(target, ordinal, failure);
    }
  }

  private record CalendarRead(Role role, Fixtures fixtures, Instant receivedAt) {}

  /**
   * Read one admitted page, release unused optional roles, then deliver independent observations.
   * The returned continuation performs at most one CSV read, with a new transport reservation.
   */
  @Nullable PendingExport begin(
      URI url,
      List<Grant> grants,
      Set<UUID> points,
      Function<UUID, PassageObservations> owner,
      Consumer<List<UUID>> confirm) {
    // The grant retains its individual context. Only the reserved GET may use the verified alias.
    List<Role> roles =
        grants.stream()
            .map(
                grant ->
                    new Role(
                        grant.target().toBuilder()
                            .url(url)
                            .pointsFollowUp(
                                grant.target().kind() == CollectionTargetKindEnum.CALENDAR
                                    && points.contains(grant.target().scopeId()))
                            .build(),
                        grant.readOrdinal(),
                        owner.apply(grant.cycleId()),
                        grant.optional()))
            .toList();
    PageRead read;
    FfvbCalendar calendar;
    try {
      FfvbPage.calendarFields(url);
      read = PageRead.read(http, url, grants.getFirst()::readOrdinal, clock, FfvbPage::parse);
      calendar = new FfvbCalendar(read.document(), read.url());
    } catch (CancellationException | CollectionBackendFailure stopped) {
      throw stopped;
    } catch (RuntimeException failure) {
      if (failure instanceof PermitUnavailable refused && !refused.isExchangeStarted()) {
        throw refused;
      }
      if (failure instanceof FfvbAcquisitionException) {
        roles.stream()
            .filter(role -> !role.optional())
            .forEach(role -> invalidRoles.add(new Key(role.target())));
      }
      confirm.accept(
          roles.stream().filter(Role::optional).map(role -> role.target().scopeId()).toList());
      roles.stream().filter(role -> !role.optional()).forEach(role -> role.fail(failure));
      return null;
    }
    return publish(calendar, read.observedAt(), roles, confirm);
  }

  /** Confirm the usable roles before handoff. A table must never hold a ready score. */
  private @Nullable PendingExport publish(
      FfvbCalendar calendar, Instant at, List<Role> roles, Consumer<List<UUID>> confirm) {
    Set<UUID> pools =
        roles.stream()
            .filter(role -> !role.optional())
            .map(role -> role.target().poolId())
            .collect(Collectors.toSet());
    CollectionMetrics.record(
        () ->
            meters
                .counter(
                    "collection.ffvb.publication", "grouped", Boolean.toString(pools.size() > 1))
                .increment());
    List<Runnable> calendars = new ArrayList<>();
    List<Runnable> tables = new ArrayList<>();
    List<CalendarRead> deferred = new ArrayList<>();
    List<UUID> unused = new ArrayList<>();
    for (Role role : roles) {
      Runnable delivery =
          role.optional() && !pools.contains(role.target().poolId())
              ? null
              : prepare(role, at, calendar, deferred);
      if (delivery != null) {
        (role.target().kind() == CollectionTargetKindEnum.CALENDAR ? calendars : tables)
            .add(delivery);
      } else if (role.optional()) {
        unused.add(role.target().scopeId());
      }
    }
    confirm.accept(List.copyOf(unused));
    calendars.forEach(Runnable::run);
    tables.forEach(Runnable::run);
    return supplement(calendar, at, deferred);
  }

  private @Nullable Runnable prepare(
      Role role, Instant at, FfvbCalendar calendar, List<CalendarRead> deferred) {
    Target target = role.target();
    try {
      if (target.kind() == CollectionTargetKindEnum.STANDINGS) {
        Standings table = calendar.standings(target);
        if (role.optional()
            && table.publicationState() != StandingsPublicationStateEnum.PUBLISHED) {
          return null;
        }
        FfvbComparison candidate = comparison(target);
        Publication proof = candidate == null ? null : candidate.compare(target, table);
        return delivery(
            role,
            proof,
            proof != null,
            evidence ->
                role.owner()
                    .collectStandings(
                        target,
                        role.ordinal(),
                        ignored -> new ProviderObservation<>(table, at),
                        evidence));
      }
      if (target.kind() != CollectionTargetKindEnum.CALENDAR) {
        throw new FfvbAcquisitionException("Unsupported FFVB calendar role");
      }
      CalendarRead read = new CalendarRead(role, calendar.fixtures(target), at);
      // Keep attributable neighbors even when the page cannot account for every fixture.
      if (read.fixtures().incompleteStructure()) {
        invalidRoles.add(new Key(target));
      }
      if (read.fixtures().needsExport()) {
        if (!role.optional()) {
          deferred.add(read);
        }
        return null;
      }
      return calendarDelivery(read, at, null, null);
    } catch (FfvbAcquisitionException | CalendarTooLargeException invalid) {
      if (role.optional()) {
        return null;
      }
      invalidRoles.add(new Key(target));
      return () -> role.fail(invalid);
    }
  }

  private @Nullable FfvbComparison comparison(Target target) {
    FfvbComparison candidate = comparisons.get(new Key(target));
    return candidate != null && candidate.individual().equals(target.url()) ? candidate : null;
  }

  /** Decide once from the complete evidence available for this role, immediately before handoff. */
  private @Nullable Runnable calendarDelivery(
      CalendarRead read,
      Instant at,
      @Nullable FfvbExport export,
      @Nullable RuntimeException failure) {
    Role role = read.role();
    Fixtures fixtures = read.fixtures();
    Calendar facts = fixtures.calendar(export);
    if (role.optional() && (!facts.acquisitionSuccessful() || facts.matches().isEmpty())) {
      return null;
    }
    FfvbComparison candidate = comparison(role.target());
    Publication proof =
        candidate == null
            ? null
            : candidate.compare(role.target(), fixtures, export, facts.acquisitionSuccessful());
    Instant observedAt = export != null && export.contributesTo(facts) ? at : read.receivedAt();
    return delivery(
        role,
        proof,
        candidate != null && facts.acquisitionSuccessful(),
        evidence ->
            role.owner()
                .submitCalendar(
                    role.target(), role.ordinal(), facts, observedAt, () -> {}, failure, evidence));
  }

  /** Optional observations can expose a conflict, but cannot confirm or spend a comparison. */
  private Runnable delivery(
      Role role,
      @Nullable Publication proof,
      boolean completed,
      Consumer<@Nullable Publication> submit) {
    return () -> {
      boolean conflict = proof != null && !proof.compared();
      if (conflict || completed && !role.optional()) {
        comparisons.remove(new Key(role.target()));
      }
      if (conflict) {
        role.owner()
            .acquisitionFailed(
                role.target(),
                role.ordinal(),
                new FfvbAcquisitionException("Contradictory FFVB publications"),
                proof);
      } else {
        submit.accept(role.optional() ? null : proof);
      }
    };
  }

  private @Nullable PendingExport supplement(
      FfvbCalendar calendar, Instant at, List<CalendarRead> deferred) {
    if (deferred.isEmpty()) {
      return null;
    }
    String reason = exportReason(deferred);
    ExportForm form = calendar.exportForm();
    if (form == null) {
      countExport(reason, "unavailable");
      finishExport(
          deferred,
          at,
          null,
          new FfvbAcquisitionException("No qualified FFVB results export form"));
      return null;
    }
    ExportContext context = calendar.exportContext();
    return new PendingExport(
        deferred.stream()
            .map(read -> new Key(read.role().target()))
            .collect(Collectors.toUnmodifiableSet()),
        () -> export(form, context, at, deferred, reason),
        () -> {
          countExport(reason, "cancelled");
          finishExport(deferred, at, null, new PermitUnavailable(null));
        });
  }

  /** An independent access restriction can end this GET without ever starting its export. */
  record PendingExport(Set<Key> keys, Runnable fetch, Runnable retainHtml) implements Runnable {
    boolean requires(Target target) {
      return keys.contains(new Key(target));
    }

    @Override
    public void run() {
      fetch.run();
    }
  }

  private static String exportReason(List<CalendarRead> deferred) {
    for (CalendarRead item : deferred) {
      if (item.role().target().pointsFollowUp()
          && item.fixtures().rows().stream().anyMatch(FfvbFacts.Row::needsPoints)) {
        return "identity_and_points";
      }
    }
    return "identity";
  }

  private void countExport(String reason, String outcome) {
    CollectionMetrics.record(
        () ->
            meters
                .counter("collection.ffvb.export", "reason", reason, "outcome", outcome)
                .increment());
  }

  /** One shared attempt. Missing support must not discard independently attributable HTML rows. */
  private void export(
      ExportForm form,
      ExportContext context,
      Instant at,
      List<CalendarRead> deferred,
      String reason) {
    String outcome = "failed";
    FfvbExport export;
    Instant received;
    try {
      ProviderResponse response = http.postExport(form.action(), form.fields(), FfvbPage.CHARSET);
      received = response.observedAt(clock);
      if (!form.action().equals(response.url())) {
        throw new FfvbAcquisitionException("Unexpected FFVB export destination");
      }
      CollectionMetrics.record(
          () ->
              meters.timer("collection.ffvb.export.delay").record(Duration.between(at, received)));
      export = context.read(response.body());
      outcome = "success";
    } catch (CancellationException | CollectionBackendFailure stopped) {
      // A permitted redirect leaves the same export pending for another turn.
      outcome = stopped instanceof FfvbRequestBudget.NextHop ? null : "cancelled";
      throw stopped;
    } catch (RuntimeException failure) {
      RuntimeException diagnostic = failure;
      if (failure instanceof PermitUnavailable refused && !refused.isExchangeStarted()) {
        if (!(refused.getCause() instanceof UncheckedIOException routeFailure)) {
          outcome = "cancelled";
          throw refused;
        }
        // A confirmed route failure leaves the original GET valid for partial delivery.
        diagnostic = routeFailure;
      }
      finishExport(deferred, at, null, diagnostic);
      return;
    } finally {
      if (outcome != null) {
        countExport(reason, outcome);
      }
    }
    finishExport(deferred, received, export, null);
  }

  private void finishExport(
      List<CalendarRead> deferred,
      Instant observedAt,
      @Nullable FfvbExport export,
      @Nullable RuntimeException failure) {
    for (CalendarRead item : deferred) {
      Runnable delivery;
      try {
        delivery = calendarDelivery(item, observedAt, export, failure);
      } catch (FfvbAcquisitionException | CalendarTooLargeException invalid) {
        item.role().fail(invalid);
        continue;
      }
      if (delivery != null) {
        delivery.run();
      }
    }
  }
}
