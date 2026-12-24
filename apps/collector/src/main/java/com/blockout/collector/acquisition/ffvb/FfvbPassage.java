package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Publication;
import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CompetitionPassage;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderException.PermitUnavailable;
import com.blockout.collector.acquisition.application.ProviderObservation;
import com.blockout.collector.acquisition.application.ProviderReadAttempt;
import com.blockout.collector.acquisition.application.ProviderResponse;
import com.blockout.collector.acquisition.application.SportingObservation.Calendar;
import com.blockout.collector.acquisition.ffvb.FfvbCalendar.Content;
import com.blockout.collector.acquisition.ffvb.FfvbPage.ExportForm;
import com.blockout.collector.acquisition.infrastructure.provider.ProviderHttpClient;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.collector.generated.ingestion.model.FfvbComparisonEnum;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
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
  private final FfvbRequestBudget budget;
  private final List<FfvbRead> work = new ArrayList<>();
  private final Set<UUID> discovering = ConcurrentHashMap.newKeySet();
  private boolean periodic;
  private boolean fast;
  private final Map<URI, List<Target>> pending = Collections.synchronizedMap(new LinkedHashMap<>());
  private final Map<UUID, Target> conditional = new ConcurrentHashMap<>();
  private final Map<Scope, Target> scopes = new HashMap<>();
  private final Map<SharedGroup, SharedEvidence> sharedGroups = new ConcurrentHashMap<>();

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
    List<Target> targets = claim(page.url());
    FfvbCalendar calendar = publish(page, targets == null ? List.of() : targets);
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

  /** Remove a page used during discovery before dispatch waits for its next turn. */
  private @Nullable List<Target> claim(URI url) {
    List<Target> group = pending.remove(url);
    if (group != null) {
      budget.served(work, group);
    }
    return group;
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
      return Optional.of(
          new Publication(
              poolId,
              individual,
              shared,
              FfvbComparisonEnum.NOT_COMPARED,
              FfvbComparisonEnum.NOT_COMPARED));
    }
    Content content = group.content();
    if (content == null || targets.stream().anyMatch(target -> !poolId.equals(target.poolId()))) {
      return Optional.empty();
    }
    // Consume the already admitted read now. The ordinary pass cannot fetch or publish it again.
    claim(individual);
    FfvbCalendar calendar = budget.forPage(individual, targets, () -> read(individual, targets));
    if (calendar == null || !content.equals(calendar.content(targets.getFirst()))) {
      return Optional.empty();
    }
    return Optional.of(
        new Publication(
            poolId,
            individual,
            shared,
            FfvbComparisonEnum.CONFIRMED,
            FfvbComparisonEnum.CONFIRMED));
  }

  @Override
  public void discover(Target target, Runnable read) {
    discovering.add(target.sourceBindingId());
    work.add(
        new FfvbRead(
            target.url(),
            List.of(target),
            () -> true,
            () -> {
              read.run();
              discovering.remove(target.sourceBindingId());
            }));
  }

  @Override
  public void collect(boolean periodic, Predicate<Target> present) {
    this.periodic = periodic;
    if (!periodic) {
      work.forEach(job -> job.fetch().run());
      pending.forEach((url, targets) -> collect(url, targets, present));
      return;
    }
    pending.forEach(
        (url, targets) -> {
          UUID binding = targets.getFirst().sourceBindingId();
          work.add(
              new FfvbRead(
                  url,
                  targets,
                  () -> binding == null || !discovering.contains(binding),
                  () -> {
                    // Discovery may already have consumed this exact page or compared its
                    // individual link.
                    if (pending.remove(url) != null) {
                      collect(url, targets, present);
                    }
                  }));
        });
    fast =
        pending.values().stream()
            .flatMap(List::stream)
            .anyMatch(
                target ->
                    target.kind() == CollectionTargetKindEnum.CALENDAR
                        && target.fastWindowEndsAt() != null);
    if (fast) {
      budget.fastPassage(true);
    }
    budget.dispatch(work, budget.concurrency());
  }

  private void collect(URI url, List<Target> targets, Predicate<Target> present) {
    List<Target> eligible = targets.stream().filter(present).toList();
    if (!eligible.isEmpty()) {
      read(url, eligible);
    }
  }

  @Override
  public void finish() {
    if (fast) {
      budget.fastPassage(false);
      fast = false;
    }
  }

  private @Nullable FfvbCalendar read(URI url, List<Target> targets) {
    long ordinal = nextOrdinal.getAsLong();
    PageRead page;
    try {
      FfvbPage.calendarFields(url);
      page = PageRead.read(http, url, () -> ordinal, clock, FfvbPage::parse);
    } catch (CancellationException stopped) {
      throw stopped;
    } catch (RuntimeException failure) {
      // The transport counted the refusal. Only an attempted read can consume a periodic
      // deadline or invalidate the evidence for a shared page.
      if (periodic
          && failure instanceof PermitUnavailable refused
          && !refused.isExchangeStarted()) {
        return null;
      }
      targets.forEach(target -> observations.acquisitionFailed(target, ordinal, failure));
      return null;
    }
    return publish(page, targets);
  }

  private @Nullable FfvbCalendar publish(PageRead page, List<Target> targets) {
    FfvbCalendar calendar;
    try {
      calendar = new FfvbCalendar(page.document(), page.url());
    } catch (RuntimeException failure) {
      targets.forEach(target -> observations.acquisitionFailed(target, page.ordinal(), failure));
      return null;
    }
    if (targets.isEmpty()) {
      return calendar;
    }
    boolean grouped = targets.stream().map(Target::poolId).distinct().limit(2).count() > 1;
    meters.counter("collection.ffvb.publication", "grouped", Boolean.toString(grouped)).increment();
    List<Target> deferred = new ArrayList<>();
    for (Target target : targets) {
      if (target.kind() != CollectionTargetKindEnum.CALENDAR) {
        continue;
      }
      try {
        if (calendar.needsExport(target)) {
          deferred.add(target);
          continue;
        }
      } catch (RuntimeException failure) {
        observations.acquisitionFailed(target, page.ordinal(), failure);
        continue;
      }
      submit(target, page, calendar, null);
    }
    for (Target target : targets) {
      if (target.kind() == CollectionTargetKindEnum.STANDINGS) {
        standings(target, page, calendar);
      }
    }
    if (!deferred.isEmpty()) {
      ProviderReadAttempt<ProviderObservation<FfvbExport>> attempt =
          ProviderReadAttempt.capture(
              () -> budget.forPage(page.url(), deferred, () -> export(calendar)));
      deferred.forEach(target -> submit(target, page, calendar, attempt));
    }
    return calendar;
  }

  private void submit(
      Target target,
      PageRead page,
      FfvbCalendar calendar,
      @Nullable ProviderReadAttempt<ProviderObservation<FfvbExport>> supplement) {
    RuntimeException supplementFailure = supplement == null ? null : supplement.getFailure();
    ProviderObservation<FfvbExport> export =
        supplement == null || supplementFailure != null ? null : supplement.value();
    Calendar facts;
    try {
      facts = calendar.calendar(target, export == null ? null : export.observation());
    } catch (RuntimeException failure) {
      observations.acquisitionFailed(target, page.ordinal(), failure);
      return;
    }
    observations.submitCalendar(
        target,
        page.ordinal(),
        facts,
        export == null ? page.observedAt() : export.observedAt(),
        () -> {
          Target table = conditional.remove(target.poolId());
          if (table != null) {
            standings(table, page, calendar);
          }
        },
        supplementFailure);
  }

  private void standings(Target target, PageRead page, FfvbCalendar calendar) {
    observations.collectStandings(
        target,
        page.ordinal(),
        scope -> new ProviderObservation<>(calendar.standings(scope), page.observedAt()));
  }

  /** One shared attempt. Missing support must not discard independently attributable HTML rows. */
  private ProviderObservation<FfvbExport> export(FfvbCalendar calendar) {
    String outcome = "unavailable";
    try {
      ExportForm form = calendar.exportForm();
      if (form == null) {
        throw new FfvbAcquisitionException("No qualified FFVB results export form");
      }
      outcome = "failed";
      ProviderResponse response = http.postExport(form.action(), form.fields(), FfvbPage.CHARSET);
      Instant received = clock.instant();
      if (!form.action().equals(response.url())) {
        throw new FfvbAcquisitionException("Unexpected FFVB export destination");
      }
      FfvbExport export = calendar.readExport(response.body());
      outcome = "success";
      return new ProviderObservation<>(export, received);
    } catch (CancellationException stopped) {
      outcome = "cancelled";
      throw stopped;
    } finally {
      meters.counter("collection.ffvb.export", "outcome", outcome).increment();
    }
  }
}
