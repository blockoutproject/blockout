package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Grant;
import com.blockout.collector.acquisition.application.CollectionBackend.Publication;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CollectionBackendFailure;
import com.blockout.collector.acquisition.application.CompetitionPassage;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.acquisition.application.ProviderObservation;
import com.blockout.collector.acquisition.application.ProviderReadAttempt;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
import com.blockout.collector.acquisition.application.SportingObservation.CalendarTooLargeException;
import com.blockout.collector.acquisition.application.SportingObservation.Standings;
import com.blockout.collector.acquisition.ffvb.FfvbCalendar.Content;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** Groups only admitted scopes by complete URL. Decoded content lives for one read. */
@RequiredArgsConstructor
final class FfvbPassage implements CompetitionPassage {
  private final ProviderHttpClient http;
  private final PassageObservations observations;
  private final LongSupplier nextOrdinal;
  private final Clock clock;
  private final MeterRegistry meters;
  private final Set<Key> invalidRoles = new HashSet<>();

  boolean validStructure(Target target) {
    return !invalidRoles.contains(new Key(target));
  }

  private final Map<URI, List<Target>> pending = new LinkedHashMap<>();
  private final Map<UUID, Target> conditional = new HashMap<>();
  private final Map<Scope, Target> scopes = new HashMap<>();
  private final Map<SharedGroup, SharedEvidence> sharedGroups = new HashMap<>();

  private record Scope(
      String organizer, String season, String division, String tour, String group) {}

  private record SharedGroup(URI url, String group) {}

  /** A group seen on the shared page has comparable content only when admitted. */
  private record SharedEvidence(@Nullable Content content) {}

  @Override
  public void add(Target target) {
    scopes.put(
        new Scope(
            target.organizerReference(),
            target.seasonLabel(),
            target.competitionReference(),
            target.tourReference() == null ? "" : target.tourReference(),
            target.poolReference()),
        target);
    pending
        .computeIfAbsent(FfvbPage.complete(target.url()), ignored -> new ArrayList<>())
        .add(target);
  }

  @Override
  public void groupConditionalStandings(Target target) {
    conditional.put(target.poolId(), target);
  }

  @Override
  public void reuse(PageRead page) {
    List<Target> targets = pending.remove(page.url());
    FfvbCalendar calendar = read(() -> page, page.ordinal(), targets == null ? List.of() : targets);
    if (calendar == null) {
      return;
    }
    Map<String, String> fields = FfvbPage.fields(page.url());
    for (String group : calendar.groups()) {
      Scope scope =
          new Scope(
              fields.get("codent"),
              fields.get("saison"),
              fields.get("division"),
              fields.getOrDefault("tour", ""),
              group);
      SharedGroup key = new SharedGroup(page.url(), group);
      Target admitted = scopes.get(scope);
      if (admitted == null) {
        if (calendar.hasBothRoles(group)) {
          sharedGroups.put(key, new SharedEvidence(null));
        }
        continue;
      }
      // This URL is for comparison only. Publication still requires its own frozen target.
      Target view = admitted.toBuilder().url(page.url()).build();
      Content content = calendar.content(view);
      if (content != null) {
        sharedGroups.put(key, new SharedEvidence(content));
      }
    }
  }

  @Override
  public Optional<Publication> verifyPublication(UUID poolId, URI individual, URI shared) {
    SharedGroup key = new SharedGroup(shared, FfvbPage.fields(individual).get("poule"));
    SharedEvidence group = sharedGroups.remove(key);
    if (group == null) {
      return Optional.empty();
    }
    List<Target> targets = pending.get(individual);
    if (targets == null) {
      return Optional.of(new Publication(poolId, individual, shared, false));
    }
    Content content = group.content();
    if (content == null || targets.stream().anyMatch(target -> !poolId.equals(target.poolId()))) {
      return Optional.empty();
    }
    // Consume the already admitted read now. The ordinary pass cannot fetch or publish it again.
    pending.remove(individual);
    FfvbCalendar calendar = read(individual, targets);
    if (calendar == null || !content.equals(calendar.content(targets.getFirst()))) {
      return Optional.empty();
    }
    return Optional.of(new Publication(poolId, individual, shared, true));
  }

  /** One grant's read order and observation owner stay together, even across a shared CSV. */
  private record Role(
      Target target, long ordinal, Supplier<PassageObservations> observation, boolean optional) {
    PassageObservations owner() {
      return observation.get();
    }

    void fail(RuntimeException failure) {
      owner().acquisitionFailed(target, ordinal, failure);
    }
  }

  private record Deferred(Role role, Fixtures fixtures, Runnable onFinalChange) {}

  /** Only the continuation leaves this synchronous frame, never the source document. */
  private record Parsed(FfvbCalendar calendar, @Nullable Runnable continuation) {}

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
                        () -> owner.apply(grant.cycleId()),
                        grant.optional()))
            .toList();
    Parsed parsed = parse(() -> page(url, grants.getFirst().readOrdinal()), roles, confirm);
    return parsed == null ? null : parsed.continuation();
  }

  /** Direct consumers already own their scopes. Reuse the same decoder and complete each read. */
  @Override
  public void collect(boolean periodic, Predicate<Target> present) {
    pending.forEach(
        (url, targets) -> {
          List<Target> eligible = targets.stream().filter(present).toList();
          if (!eligible.isEmpty()) {
            read(url, eligible);
          }
        });
    pending.clear();
  }

  private PageRead page(URI url, long ordinal) {
    FfvbPage.calendarFields(url);
    return PageRead.read(http, url, () -> ordinal, clock, FfvbPage::parse);
  }

  private @Nullable FfvbCalendar read(URI url, List<Target> targets) {
    long ordinal = nextOrdinal.getAsLong();
    return read(() -> page(url, ordinal), ordinal, targets);
  }

  private @Nullable FfvbCalendar read(
      Supplier<PageRead> fetch, long ordinal, List<Target> targets) {
    List<Role> roles =
        targets.stream()
            .map(target -> new Role(target, ordinal, () -> observations, false))
            .toList();
    Parsed parsed = parse(fetch, roles, ignored -> {});
    if (parsed == null) {
      return null;
    }
    if (parsed.continuation() != null) {
      parsed.continuation().run();
    }
    return parsed.calendar();
  }

  private @Nullable Parsed parse(
      Supplier<PageRead> fetch, List<Role> roles, Consumer<List<UUID>> confirm) {
    PageRead read;
    FfvbCalendar calendar;
    try {
      read = fetch.get();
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
    return new Parsed(calendar, publish(calendar, read.observedAt(), roles, confirm));
  }

  /** Confirm the usable roles before handoff. A table must never hold a ready score. */
  private @Nullable Runnable publish(
      FfvbCalendar calendar, Instant at, List<Role> roles, Consumer<List<UUID>> confirm) {
    if (roles.isEmpty()) {
      return null;
    }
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
          deferred.add(
              new Deferred(role, calendar.fixtures(target), onFinalChange(role, at, calendar)));
        }
        return null;
      }
      Calendar facts = calendar.calendar(target, null);
      if (role.optional() && (!facts.acquisitionSuccessful() || facts.matches().isEmpty())) {
        return null;
      }
      Runnable changed = onFinalChange(role, at, calendar);
      return () -> role.owner().submitCalendar(target, role.ordinal(), facts, at, changed, null);
    } catch (FfvbAcquisitionException | CalendarTooLargeException invalid) {
      if (role.optional()) {
        return null;
      }
      invalidRoles.add(new Key(target));
      return () -> role.fail(invalid);
    }
  }

  private Runnable onFinalChange(Role role, Instant at, FfvbCalendar calendar) {
    Target table = conditional.remove(role.target().poolId());
    if (table == null) {
      return () -> {};
    }
    ProviderReadAttempt<Standings> standing =
        ProviderReadAttempt.capture(() -> calendar.standings(table));
    return () ->
        role.owner()
            .collectStandings(
                table, role.ordinal(), ignored -> new ProviderObservation<>(standing.value(), at));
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
      received = clock.instant();
      if (!form.action().equals(response.url())) {
        throw new FfvbAcquisitionException("Unexpected FFVB export destination");
      }
      export = context.read(response.body());
      outcome = "success";
    } catch (CancellationException | CollectionBackendFailure stopped) {
      outcome = "cancelled";
      throw stopped;
    } catch (RuntimeException failure) {
      if (failure instanceof PermitUnavailable refused && !refused.isExchangeStarted()) {
        outcome = "cancelled";
        throw refused;
      }
      finishExport(deferred, at, null, failure);
      return;
    } finally {
      meters.counter("collection.ffvb.export", "outcome", outcome).increment();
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
          .submitCalendar(
              role.target(), role.ordinal(), facts, observedAt, item.onFinalChange(), failure);
    }
  }
}
