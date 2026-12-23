package com.blockout.backend.sporting.application.service;

import com.blockout.backend.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.StandingsPublicationStateEnum;
import com.blockout.backend.sporting.application.model.ObservationOrder;
import com.blockout.backend.sporting.application.model.ObservationOutcome;
import com.blockout.backend.sporting.application.model.SportingClassification;
import com.blockout.backend.sporting.application.model.SportingModelMapper;
import com.blockout.backend.sporting.application.model.SportingPublicationChange;
import com.blockout.backend.sporting.application.model.SportingViews;
import com.blockout.backend.sporting.application.model.StandingsObservation;
import com.blockout.backend.sporting.application.model.StandingsView;
import com.blockout.backend.sporting.application.port.SportingStore;
import com.blockout.backend.sporting.domain.TeamName;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Atomic official table replacement; absence and empty initial input preserve the last usable
 * table.
 */
@Service
@RequiredArgsConstructor
public class AcceptStandings {
  private final SportingStore store;
  private final SportingModelMapper mapper;
  private final CheckAcquisitionClassification acquisitionClassification;
  private final ApplicationEventPublisher events;

  /**
   * Accepts the authorized publication in read order against its frozen classification. Empty
   * initial input advances publication attribution without replacing retained table facts; ordinary
   * current collection may still accept a published empty table.
   *
   * @param poolId addressed admitted standings scope
   * @param observation structurally qualified table or positive absence evidence
   * @param order observation order established at admission
   * @param classification sporting classification at admission
   * @param reconstruction whether empty input must preserve the previous table
   * @return actual scope outcome without creating teams or restoring participation
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public ObservationOutcome accept(
      UUID poolId,
      StandingsObservation observation,
      ObservationOrder order,
      SportingClassification classification,
      boolean reconstruction) {
    SportingViews.PoolView pool = store.pool(poolId).orElseThrow();
    StandingsView previous = store.standings(poolId).orElse(null);
    if (previous != null) {
      int comparison =
          order.compareTo(new ObservationOrder(previous.cycleOrder(), previous.readOrdinal()));
      if (comparison < 0) {
        return ObservationOutcome.refused(pool.key().reference(), true);
      }
      if (comparison == 0) {
        return outcome(pool, false);
      }
    }
    if (!acquisitionClassification.acceptsObservation(poolId, classification)) {
      return ObservationOutcome.refused(pool.key().reference(), false);
    }
    Instant observed = observation.context().observedAt();
    Instant published = observation.context().providerPublishedAt();
    StandingsView.StandingsViewBuilder next =
        previous == null
            ? StandingsView.builder().poolId(poolId).columns(List.of()).rows(List.of())
            : previous.toBuilder();
    next.cycleOrder(order.cycleOrder())
        .readOrdinal(order.readOrdinal())
        .publicationState(observation.publicationState())
        .observedAt(observed)
        .providerPublishedAt(published);
    boolean officialTableChanged = false;
    boolean changed =
        previous == null || observation.publicationState() != previous.publicationState();
    if (observation.publicationState() == StandingsPublicationStateEnum.PUBLISHED
        && !(reconstruction && observation.rows().isEmpty())) {
      List<SportingViews.TeamView> participants = store.currentPoolTeams(poolId);
      List<StandingsView.Row> rows =
          observation.rows().stream()
              .map(row -> mapper.toRow(row, associate(row, participants)))
              .toList();
      boolean structureChanged =
          previous == null
              || !previous.tableAvailable()
              || !previous.columns().equals(observation.columns())
              || previous.rows().size() != rows.size();
      boolean tableChanged = structureChanged || !previous.rows().equals(rows);
      changed |= tableChanged;
      officialTableChanged =
          tableChanged
              && !reconstruction
              && !rows.isEmpty()
              && (structureChanged || officialRowsChanged(previous.rows(), rows));
      next.columns(observation.columns())
          .rows(rows)
          .tableObservedAt(observed)
          .tablePublishedAt(published);
    }
    store.saveStandings(next.build());
    if (changed) {
      store.recordSportingChange(poolId, observed);
    }
    if (officialTableChanged) {
      events.publishEvent(
          new SportingPublicationChange(
              pool.key().provider(),
              poolId,
              observation.context(),
              SportingPublicationChange.Kind.OFFICIAL_STANDINGS));
    }
    return outcome(pool, changed);
  }

  /** Compare source values in publication order, ignoring local changes of team association. */
  private boolean officialRowsChanged(
      List<StandingsView.Row> previous, List<StandingsView.Row> rows) {
    for (int index = 0; index < rows.size(); index++) {
      StandingsView.Row current = rows.get(index);
      if (!current.equals(mapper.toRow(previous.get(index), current.teamId()))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Links only one exact current participant; missing or ambiguous rows stay official but unlinked.
   *
   * @param row source row, never identity-creation authority
   * @param participants current scoped participants
   * @return exact identity, or null without unique evidence
   */
  private UUID associate(StandingsObservation.Row row, List<SportingViews.TeamView> participants) {
    List<UUID> matching =
        participants.stream()
            .filter(
                team ->
                    row.nativeTeamReference() != null
                        ? row.nativeTeamReference().equals(team.nativeReference())
                        : new TeamName(row.sourceName())
                            .comparisonKey()
                            .equals(team.comparisonName()))
            .map(SportingViews.TeamView::id)
            .toList();
    return matching.size() == 1 ? matching.getFirst() : null;
  }

  /**
   * Identifies the exact qualified pool without claiming a changed result for refreshed
   * attribution.
   *
   * @param pool qualified scope
   * @param changed whether table or publication meaning changed
   * @return safe synchronous outcome
   */
  private ObservationOutcome outcome(SportingViews.PoolView pool, boolean changed) {
    return new ObservationOutcome(
        pool.key().reference(),
        changed ? ObservationOutcomeEnum.ACCEPTED : ObservationOutcomeEnum.UNCHANGED,
        pool.id(),
        null,
        null,
        null);
  }
}
