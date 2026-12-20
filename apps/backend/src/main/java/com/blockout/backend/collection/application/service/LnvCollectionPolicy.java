package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.PoolReservation;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.RecordCollectionResult;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.service.FreezeCollectionTargets.Candidate;
import com.blockout.backend.collection.application.service.FreezeCollectionTargets.Passage;
import com.blockout.backend.collection.application.service.FreezeCollectionTargets.PointsWindow;
import com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.sporting.application.model.AcquisitionReference;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** LNV phase pages and individual match details can independently supply a score change. */
final class LnvCollectionPolicy extends CompetitionPolicy {
  static final LnvCollectionPolicy INSTANCE = new LnvCollectionPolicy();

  @Override
  CompetitionSchedule schedule(CompetitionScheduleProperties schedules) {
    return schedules.lnv();
  }

  @Override
  URI sportingFollowUp(Target admitted, UUID matchId, URI qualifiedUrl) {
    return switch (admitted.kind()) {
      case CALENDAR -> qualifiedUrl;
      case DETAILS -> matchId.equals(admitted.matchId()) ? URI.create(admitted.url()) : null;
      default -> null;
    };
  }

  @Override
  void validateSportingAttempt(RecordCollectionResult command) {
    if (command.stage() != CollectionStageEnum.DETAILS
        || command.phase() != CollectionPhaseEnum.ACQUISITION) {
      throw CollectionConflictException.invalidContext();
    }
  }

  /** All selected pools and exact page URLs remain owned until the primary ends. */
  @Override
  FollowUpReservations reservations(CollectionStore store, Cycle primary) {
    Set<UUID> pools = new HashSet<>();
    Set<URI> publications = new HashSet<>();
    for (PoolReservation reservation : store.poolReservations(primary.id())) {
      pools.add(reservation.poolId());
      if (reservation.url() != null) {
        publications.add(URI.create(reservation.url()));
      }
    }
    return new FollowUpReservations(
        store.unfinishedPublicationTargets(primary, Set.of(CollectionTargetKindEnum.DISCOVERY)),
        target ->
            !pools.contains(target.poolId()) && !publications.contains(URI.create(target.url())));
  }

  @Override
  void select(Passage passage) {
    passage.pools(references -> selectPhases(passage, references));
  }

  private void selectPhases(Passage passage, List<AcquisitionReference> references) {
    Set<UUID> detailPools =
        references.stream()
            .map(AcquisitionReference::poolId)
            .collect(Collectors.toCollection(HashSet::new));
    List<Candidate> pools = passage.candidates(references);
    Set<UUID> blocked = new HashSet<>();
    Set<UUID> dueCalendars = new HashSet<>();
    List<Target> due = new ArrayList<>();
    for (Candidate pool : pools) {
      Target target = pool.target();
      if (!pool.free()) {
        blocked.add(target.poolId());
        // A shared calendar does not block an independent detail, but a reserved table does.
        if (target.kind() == CollectionTargetKindEnum.STANDINGS) {
          detailPools.remove(target.poolId());
        }
      } else if (passage.due(target, false)) {
        due.add(target);
        if (target.kind() == CollectionTargetKindEnum.CALENDAR) {
          dueCalendars.add(target.poolId());
        }
      }
    }
    if (passage.overlapping()) {
      dueCalendars.removeAll(blocked);
      due.removeIf(target -> !dueCalendars.contains(target.poolId()));
    }
    passage.retain(due);

    Set<UUID> scores = new HashSet<>(dueCalendars);
    passage.details(
        detailPools,
        passage.overlapping() ? passage.points() : PointsWindow.ALL,
        details -> selectDetails(passage, details, scores));
    if (passage.periodic() && !scores.isEmpty()) {
      for (Target target : due) {
        if (target.kind() == CollectionTargetKindEnum.STANDINGS) {
          scores.remove(target.poolId());
        }
      }
      passage.retain(
          pools.stream()
              .map(Candidate::target)
              .filter(
                  target ->
                      target.kind() == CollectionTargetKindEnum.STANDINGS
                          && scores.contains(target.poolId()))
              .map(target -> target.toBuilder().afterFinalScoreOnly(true).build())
              .toList());
    }
  }

  private void selectDetails(Passage passage, List<Candidate> details, Set<UUID> scores) {
    List<Target> selected = new ArrayList<>();
    for (Candidate detail : details) {
      Target target = detail.target();
      if (!detail.free()) {
        continue;
      }
      boolean points =
          passage.missingPointsDue(
              detail.reference().missingSetPointsSince(),
              detail.attempt() == null ? null : detail.attempt().lastSportingDetailAttemptAt());
      if (passage.overlapping() && !points) {
        continue;
      }
      if (passage.due(target, false)) {
        selected.add(target);
      } else if (points) {
        selected.add(target.toBuilder().pointsFollowUp(true).build());
      } else {
        continue;
      }
      scores.add(target.poolId());
    }
    passage.retain(selected);
  }
}
