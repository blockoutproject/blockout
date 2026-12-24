package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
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
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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

  private record Deferred(Role role, Fixtures fixtures) {}

  /**
   * Read one admitted page, release unused optional roles, then deliver independent observations.
   * The returned continuation performs at most one CSV read, with a new transport reservation.
   */
  @Nullable Runnable begin(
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
  private @Nullable Runnable publish(
      FfvbCalendar calendar, Instant at, List<Role> roles, Consumer<List<UUID>> confirm) {
    Set<UUID> pools =
        roles.stream()
            .filter(role -> !role.optional())
            .map(role -> role.target().poolId())
            .collect(Collectors.toSet());
    meters
        .counter("collection.ffvb.publication", "grouped", Boolean.toString(pools.size() > 1))
        .increment();
    List<Runnable> calendars = new ArrayList<>();
    List<Runnable> tables = new ArrayList<>();
    List<Deferred> deferred = new ArrayList<>();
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
      Role role, Instant at, FfvbCalendar calendar, List<Deferred> deferred) {
    Target target = role.target();
    try {
      if (target.kind() == CollectionTargetKindEnum.STANDINGS) {
        Standings table = calendar.standings(target);
        if (role.optional()
            && table.publicationState() != StandingsPublicationStateEnum.PUBLISHED) {
          return null;
        }
        return () ->
            role.owner()
                .collectStandings(
                    target, role.ordinal(), ignored -> new ProviderObservation<>(table, at));
      }
      if (target.kind() != CollectionTargetKindEnum.CALENDAR) {
        throw new FfvbAcquisitionException("Unsupported FFVB calendar role");
      }
      if (calendar.needsExport(target)) {
        if (!role.optional()) {
          deferred.add(new Deferred(role, calendar.fixtures(target)));
        }
        return null;
      }
      Calendar facts = calendar.calendar(target, null);
      if (role.optional() && (!facts.acquisitionSuccessful() || facts.matches().isEmpty())) {
        return null;
      }
      return () -> role.owner().submitCalendar(target, role.ordinal(), facts, at, () -> {}, null);
    } catch (FfvbAcquisitionException | CalendarTooLargeException invalid) {
      if (role.optional()) {
        return null;
      }
      invalidRoles.add(new Key(target));
      return () -> role.fail(invalid);
    }
  }

  private @Nullable Runnable supplement(
      FfvbCalendar calendar, Instant at, List<Deferred> deferred) {
    if (deferred.isEmpty()) {
      return null;
    }
    ExportForm form = calendar.exportForm();
    if (form == null) {
      meters.counter("collection.ffvb.export", "outcome", "unavailable").increment();
      finishExport(
          deferred,
          at,
          null,
          new FfvbAcquisitionException("No qualified FFVB results export form"));
      return null;
    }
    ExportContext context = calendar.exportContext();
    return () -> export(form, context, at, deferred);
  }

  /** One shared attempt. Missing support must not discard independently attributable HTML rows. */
  private void export(ExportForm form, ExportContext context, Instant at, List<Deferred> deferred) {
    String outcome = "failed";
    FfvbExport export;
    Instant received;
    try {
      ProviderResponse response = http.postExport(form.action(), form.fields(), FfvbPage.CHARSET);
      received = response.observedAt(clock);
      if (!form.action().equals(response.url())) {
        throw new FfvbAcquisitionException("Unexpected FFVB export destination");
      }
      export = context.read(response.body());
      outcome = "success";
    } catch (CancellationException | CollectionBackendFailure stopped) {
      // A permitted redirect leaves the same export pending for another turn.
      outcome = stopped instanceof FfvbRequestBudget.NextHop ? null : "cancelled";
      throw stopped;
    } catch (RuntimeException failure) {
      if (failure instanceof PermitUnavailable refused && !refused.isExchangeStarted()) {
        outcome = "cancelled";
        throw refused;
      }
      finishExport(deferred, at, null, failure);
      return;
    } finally {
      if (outcome != null) {
        meters.counter("collection.ffvb.export", "outcome", outcome).increment();
      }
    }
    finishExport(deferred, received, export, null);
  }

  private static void finishExport(
      List<Deferred> deferred,
      Instant observedAt,
      @Nullable FfvbExport export,
      @Nullable RuntimeException failure) {
    for (Deferred item : deferred) {
      Role role = item.role();
      Calendar facts;
      try {
        facts = item.fixtures().calendar(export);
      } catch (RuntimeException invalid) {
        role.fail(invalid);
        continue;
      }
      role.owner()
          .submitCalendar(role.target(), role.ordinal(), facts, observedAt, () -> {}, failure);
    }
  }
}
