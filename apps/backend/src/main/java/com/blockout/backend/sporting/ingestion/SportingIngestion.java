package com.blockout.backend.sporting.ingestion;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.service.CollectionCycleAccess;
import com.blockout.backend.collection.application.service.CollectionCycleAccess.AdmittedScope;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.shared.image.ImageObjects;
import com.blockout.backend.shared.image.ImageObjects.Category;
import com.blockout.backend.shared.image.ImageObjects.Change;
import com.blockout.backend.sporting.application.exception.SportingResourceNotFoundException;
import com.blockout.backend.sporting.application.model.CalendarObservation;
import com.blockout.backend.sporting.application.model.CatalogObservation;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.MatchObservation.Context;
import com.blockout.backend.sporting.application.model.ObservationOrder;
import com.blockout.backend.sporting.application.model.ObservationOutcome;
import com.blockout.backend.sporting.application.model.SportingClassification;
import com.blockout.backend.sporting.application.model.SportingPresentation.ClubObservation;
import com.blockout.backend.sporting.application.model.SportingPresentation.Image;
import com.blockout.backend.sporting.application.model.SportingPresentation.LocalityObservation;
import com.blockout.backend.sporting.application.model.StandingsObservation;
import com.blockout.backend.sporting.application.service.AcceptCatalog;
import com.blockout.backend.sporting.application.service.AcceptClubDetails;
import com.blockout.backend.sporting.application.service.AcceptClubLocality;
import com.blockout.backend.sporting.application.service.AcceptMatchObservation;
import com.blockout.backend.sporting.application.service.AcceptMatchObservation.MatchAcceptance;
import com.blockout.backend.sporting.application.service.AcceptMatchObservation.Scope;
import com.blockout.backend.sporting.application.service.AcceptSourceImage;
import com.blockout.backend.sporting.application.service.AcceptStandings;
import com.blockout.backend.sporting.application.service.LogoUpload;
import com.blockout.backend.sporting.application.service.ReadSportingAcquisition;
import java.net.URI;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Holds the collection scope through each sporting commit and authorizes its follow-up read. */
@Service
@Transactional
@RequiredArgsConstructor
public class SportingIngestion {
  private final CollectionCycleAccess cycles;
  private final ReadSportingAcquisition sporting;
  private final AcceptMatchObservation matches;
  private final AcceptCatalog catalogs;
  private final AcceptStandings tables;
  private final AcceptClubDetails clubs;
  private final AcceptClubLocality localities;
  private final AcceptSourceImage images;
  private final ImageObjects objects;
  private final TransactionTemplate transactions;

  /** Opens a calendar with the order of its admitted cycle and original read. */
  public ObservationOrder begin(UUID poolId, Context context) {
    var admission = calendar(poolId, context);
    ObservationOrder order = context.order(admission.cycle().cycleOrder());
    matches.begin(poolId, order);
    return order;
  }

  /** Rechecks the calendar role for each match's independent commit. */
  public ObservationOutcome accept(
      UUID poolId, Context context, ObservationOrder order, CalendarObservation.Match candidate) {
    var admission = calendar(poolId, context);
    MatchAcceptance result = matches.accept(poolId, context, order, candidate, scope(admission));
    return grantFollowUp(admission, result);
  }

  /** Rechecks the calendar role before completing its source coverage. */
  public boolean finish(
      UUID poolId,
      Context context,
      ObservationOrder order,
      Set<String> presentReferences,
      boolean empty) {
    var admission = calendar(poolId, context);
    return matches.finish(poolId, context, order, presentReferences, empty, scope(admission));
  }

  /**
   * Resolves the match's immutable parent before the fence, leaving mutable facts to acceptance.
   */
  public ObservationOutcome detail(MatchObservation observation) {
    UUID matchId = observation.matchId();
    UUID poolId = sporting.matchPoolId(matchId).orElseThrow(SportingResourceNotFoundException::new);
    Context context = observation.context();
    AdmittedScope<Target> admission =
        cycles.requireDetail(context.cycleId(), matchId, poolId, context.readOrdinal());
    MatchAcceptance result =
        matches.detail(
            observation, context.order(admission.cycle().cycleOrder()), scope(admission));
    return grantFollowUp(admission, result);
  }

  /** Admits a catalog for its exact seasonal binding. */
  public ObservationOutcome.Catalog catalog(UUID sourceId, CatalogObservation observation) {
    AdmittedScope<Source> admission =
        cycles.requireCatalogSource(
            observation.context().cycleId(), sourceId, observation.context().readOrdinal());
    var source = admission.scope();
    var binding =
        new CatalogObservation.Binding(
            source.id(), source.seasonId(), source.provider(), source.organizerReference());
    return catalogs.accept(
        binding,
        observation,
        observation.context().order(admission.cycle().cycleOrder()),
        reconstruction(admission));
  }

  /** Holds the exact standings role while F02 checks the current classification. */
  public ObservationOutcome standings(UUID poolId, StandingsObservation observation) {
    Context context = observation.context();
    var admission =
        cycles.requireTarget(
            context.cycleId(), poolId, CollectionTargetKindEnum.STANDINGS, context.readOrdinal());
    return tables.accept(
        poolId,
        observation,
        context.order(admission.cycle().cycleOrder()),
        classification(admission.scope()),
        reconstruction(admission));
  }

  /** Applies a source sheet under its admitted club role. */
  public ObservationOutcome club(UUID clubId, ClubObservation observation) {
    return clubs.accept(
        clubId,
        observation,
        clubOrder(clubId, observation.context(), CollectionTargetKindEnum.CLUB_SHEET));
  }

  /** Validates the point before resolving its exact geocoding role. */
  public ObservationOutcome locality(UUID clubId, LocalityObservation observation) {
    localities.validate(observation);
    return localities.accept(
        clubId,
        observation,
        clubOrder(clubId, observation.context(), CollectionTargetKindEnum.GEOCODING));
  }

  /** The original observation and its server-selected parent, reauthorized at every write. */
  public record SourceTarget(UUID teamId, Context context, UUID poolId) {}

  /** Selects the team's admitted calendar once, before the controller decodes the upload. */
  public SourceTarget requireSource(UUID teamId, Context context) {
    AdmittedScope<Target> admission =
        cycles.requireTeamLogo(context.cycleId(), sporting.teamPools(teamId));
    images.requireSource(teamId);
    return new SourceTarget(teamId, context, admission.scope().poolId());
  }

  /**
   * Rechecks the original parent after decoding and again after any upload. A team can join another
   * admitted phase during either step without changing the observation's scope.
   */
  @Transactional(propagation = Propagation.NEVER)
  public ObservationOutcome acceptSource(SourceTarget source, Image image) {
    try (Change change = objects.change()) {
      LogoUpload upload = new LogoUpload(change, image);
      ObservationOutcome accepted = transactions.execute(status -> acceptLogo(source, upload));
      if (accepted != null) {
        return accepted;
      }
      upload.upload(Category.TEAMS);
      return transactions.execute(status -> acceptLogo(source, upload));
    }
  }

  private ObservationOutcome acceptLogo(SourceTarget source, LogoUpload upload) {
    Context context = source.context();
    AdmittedScope<Target> admission = calendar(source.poolId(), context);
    if (!sporting.teamPools(source.teamId()).contains(source.poolId())) {
      throw CollectionConflictException.invalidContext();
    }
    return images.acceptSource(
        source.teamId(),
        context,
        upload,
        context.order(admission.cycle().cycleOrder()),
        source.poolId(),
        classification(admission.scope()));
  }

  private AdmittedScope<Target> calendar(UUID poolId, Context context) {
    return cycles.requireTarget(
        context.cycleId(), poolId, CollectionTargetKindEnum.CALENDAR, context.readOrdinal());
  }

  private ObservationOrder clubOrder(UUID clubId, Context context, CollectionTargetKindEnum kind) {
    AdmittedScope<Target> admission =
        cycles.requireTarget(context.cycleId(), clubId, kind, context.readOrdinal());
    return context.order(admission.cycle().cycleOrder());
  }

  private Scope scope(AdmittedScope<Target> admission) {
    Target target = admission.scope();
    return new Scope(classification(target), target.provider(), reconstruction(admission));
  }

  private SportingClassification classification(Target target) {
    return new SportingClassification(target.divisionId(), target.format(), target.gender());
  }

  private boolean reconstruction(AdmittedScope<?> admission) {
    return admission.cycle().mode() == CollectionModeEnum.INITIAL_IMPORT;
  }

  private ObservationOutcome grantFollowUp(
      AdmittedScope<Target> admission, MatchAcceptance result) {
    var followUp = result.followUp();
    if (followUp == null) {
      return result.outcome();
    }
    URI url =
        cycles.admitSportingFollowUp(
            admission, result.outcome().resourceId(), followUp.poolId(), followUp.detailUrl());
    return result.outcome().withSportingDetailFollowUpUrl(url);
  }
}
