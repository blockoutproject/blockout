package com.blockout.collector.acquisition.ffvb;

import com.blockout.collector.acquisition.application.CollectionBackend.Target;
import com.blockout.collector.acquisition.application.CompetitionPassage;
import com.blockout.collector.acquisition.application.DiscoverSeasonSources.PageRead;
import com.blockout.collector.acquisition.application.FfvbAcquisition;
import com.blockout.collector.acquisition.application.FfvbAcquisition.Resource;
import com.blockout.collector.acquisition.application.FfvbAcquisitionException;
import com.blockout.collector.acquisition.application.FfvbPassageActivity;
import com.blockout.collector.acquisition.application.PassageObservations;
import com.blockout.collector.acquisition.application.ProviderObservation;
import com.blockout.collector.acquisition.application.PublicationReads;
import com.blockout.collector.acquisition.application.SportingObservation;
import com.blockout.collector.generated.ingestion.model.CollectionTargetKindEnum;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;

/** Groups admitted FFVB roles by physical publication for one passage. */
public final class FfvbPublications implements CompetitionPassage {
  private final FfvbAcquisition reader;
  private final PassageObservations observations;
  private final Runnable requireActive;
  private final LongSupplier nextOrdinal;
  private final Map<URI, Publication> publications = new LinkedHashMap<>();
  private final Map<UUID, Target> conditionalStandings = new LinkedHashMap<>();

  @RequiredArgsConstructor
  private static final class Publication {
    private final URI url;
    private List<Target> scopes = new ArrayList<>();
    private Resource reused;
    private long ordinal;

    private boolean fast() {
      return scopes.stream().anyMatch(FfvbPublications::fast);
    }
  }

  /** One shared read and its original order, for submission on the passage thread. */
  private record Read(
      List<Target> scopes, long ordinal, Resource resource, RuntimeException failure) {}

  /**
   * Creates the FFVB selection and keeps provider reads under the admitted passage's guard.
   *
   * @param reader shared FFVB reader
   * @param observations original evidence and observation submissions
   * @param requireActive current collector guard
   * @param nextOrdinal pre-read order allocator for the admitted passage
   */
  public FfvbPublications(
      FfvbAcquisition reader,
      PassageObservations observations,
      Runnable requireActive,
      LongSupplier nextOrdinal) {
    this.reader = reader;
    this.observations = observations;
    this.requireActive = requireActive;
    this.nextOrdinal = nextOrdinal;
  }

  @Override
  public void add(Target target) {
    if (target.kind() == CollectionTargetKindEnum.DETAILS) {
      return;
    }
    try {
      URI publication = FfvbPage.completeCalendarUrl(target.url());
      publications.computeIfAbsent(publication, Publication::new).scopes.add(target);
    } catch (URISyntaxException invalid) {
      throw new FfvbAcquisitionException("Invalid FFVB acquisition URL");
    }
  }

  @Override
  public void conditionalStandings(Target target) {
    conditionalStandings.put(target.poolId(), target);
  }

  /** Returns whether the frozen selection includes a fast FFVB calendar. */
  public boolean hasFastCalendar() {
    return publications.values().stream().anyMatch(Publication::fast);
  }

  /**
   * Uses a qualified page read by discovery, keeping its ordinal.
   *
   * @param page synchronous discovery read
   */
  @Override
  public void reuse(PageRead page) {
    Publication publication = publications.get(page.url());
    if (publication == null || publication.reused != null) {
      return;
    }
    Resource resource = reader.fromPage(page.document(), page.url(), page.observedAt());
    if (supplemental(publication.scopes)) {
      publication.reused = resource;
      publication.ordinal = page.ordinal();
    } else {
      publications.remove(page.url());
      submit(prepare(publication.scopes, page.ordinal(), resource));
    }
  }

  /**
   * Dispatches fast publications first and delays points-only work until ordinary reads finish.
   *
   * @param periodic whether simultaneous supplier reads are allowed
   * @param present selects scopes still present after catalogue reconciliation
   */
  @Override
  public void collect(boolean periodic, Predicate<Target> present) {
    List<Publication> fast = new ArrayList<>();
    List<Publication> ordinary = new ArrayList<>();
    List<Publication> followUps = new ArrayList<>();
    for (Publication publication : publications.values()) {
      publication.scopes = publication.scopes.stream().filter(present).toList();
      if (publication.scopes.isEmpty()) {
        continue;
      }
      if (publication.fast()) {
        fast.add(publication);
      } else if (supplemental(publication.scopes)) {
        followUps.add(publication);
      } else {
        ordinary.add(publication);
      }
    }
    publications.clear();
    fast.addAll(ordinary);
    int width = periodic ? FfvbPassageActivity.MAX_CONCURRENT_READS : 1;
    PublicationReads.collect(
        fast, width, publication -> () -> ready(publication), true, requireActive);
    PublicationReads.collect(
        followUps, width, publication -> () -> ready(publication), true, requireActive);
  }

  private Runnable ready(Publication publication) {
    Read read = read(publication);
    return () -> submit(read);
  }

  private Read read(Publication publication) {
    Resource reused = publication.reused;
    if (reused != null) {
      publication.reused = null;
      return prepare(publication.scopes, publication.ordinal, reused);
    }
    long ordinal = nextOrdinal.getAsLong();
    Resource resource;
    try {
      resource = reader.read(publication.url);
    } catch (RuntimeException failure) {
      return new Read(publication.scopes, ordinal, null, failure);
    }
    return prepare(publication.scopes, ordinal, resource);
  }

  private Read prepare(List<Target> scopes, long ordinal, Resource resource) {
    requireActive.run();
    resource.prepareExport(scopes);
    return new Read(
        scopes.stream().sorted(Comparator.comparing(t -> !fast(t))).toList(),
        ordinal,
        resource,
        null);
  }

  private void submit(Read read) {
    if (read.failure() != null) {
      requireActive.run();
      read.scopes()
          .forEach(
              target -> observations.acquisitionFailed(target, read.ordinal(), read.failure()));
      return;
    }
    for (Target target : read.scopes()) {
      requireActive.run();
      if (target.kind() == CollectionTargetKindEnum.CALENDAR) {
        calendar(target, read.resource(), read.ordinal());
      } else {
        observations.collectStandings(target, read.ordinal(), read.resource()::standings);
      }
    }
  }

  private void calendar(Target target, Resource resource, long ordinal) {
    ProviderObservation<SportingObservation.Calendar> read;
    try {
      read = resource.calendar(target);
    } catch (RuntimeException failure) {
      observations.acquisitionFailed(target, ordinal, failure);
      return;
    }
    observations.submitCalendar(
        target,
        ordinal,
        read.observation(),
        read.observedAt(),
        () -> {
          Target table = conditionalStandings.get(target.poolId());
          if (table != null) {
            requireActive.run();
            observations.collectStandings(table, ordinal, resource::standings);
          }
        });
  }

  private static boolean supplemental(List<Target> scopes) {
    return scopes.stream().allMatch(Target::pointsFollowUp);
  }

  private static boolean fast(Target target) {
    return target.kind() == CollectionTargetKindEnum.CALENDAR && target.fastWindow();
  }
}
