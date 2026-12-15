package com.blockout.backend.sporting.application.service;

import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.backend.sporting.application.exception.SportingResourceNotFoundException;
import com.blockout.backend.sporting.application.model.MatchObservation;
import com.blockout.backend.sporting.application.model.ObservationOrder;
import com.blockout.backend.sporting.application.model.ObservationOutcome;
import com.blockout.backend.sporting.application.model.SportingClassification;
import com.blockout.backend.sporting.application.model.SportingPresentation.LogoObject;
import com.blockout.backend.sporting.application.model.SportingViews.TeamView;
import com.blockout.backend.sporting.application.port.SportingStore;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Accepts validated artwork for an authorized LNV team in the supplied observation order. */
@Service
@RequiredArgsConstructor
public class AcceptSourceImage {
  private final SportingStore store;
  private final CheckAcquisitionClassification acquisitionClassification;

  /**
   * Checks the participant and its provider before decoding. The write checks them again.
   *
   * @param teamId existing LNV participant
   * @throws SportingResourceNotFoundException when the authorized team no longer exists
   * @throws AccessDeniedException when the team belongs to a non-LNV source
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public void requireSource(UUID teamId) {
    requireLnvTeam(teamId);
  }

  /**
   * Publishes the uploaded source object and its metadata for the authorized participant.
   *
   * @param teamId already established LNV team
   * @param context exact admitted observation context
   * @param upload bounded candidate prepared outside this transaction
   * @param order observation order established at admission
   * @param poolId admitted parent pool
   * @param classification sporting classification at admission
   * @return accepted, unchanged, stale or currently ineligible outcome, or null pending upload
   * @throws SportingResourceNotFoundException when the authorized team no longer exists
   * @throws AccessDeniedException when the team belongs to a non-LNV source
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public ObservationOutcome acceptSource(
      UUID teamId,
      MatchObservation.Context context,
      LogoUpload upload,
      ObservationOrder order,
      UUID poolId,
      SportingClassification classification) {
    TeamView team = requireLnvTeam(teamId);
    ObservationOrder previous = store.sourceLogoOrder(teamId);
    ObservationOutcomeEnum status;
    if (previous != null && order.compareTo(previous) <= 0) {
      status =
          order.compareTo(previous) < 0
              ? ObservationOutcomeEnum.STALE
              : ObservationOutcomeEnum.UNCHANGED;
    } else if (!acquisitionClassification.acceptsObservation(poolId, classification)) {
      status = ObservationOutcomeEnum.REJECTED;
    } else {
      LogoObject current = store.sourceLogo(teamId).orElse(null);
      LogoObject accepted = upload.accept(current);
      if (accepted == null) {
        return null;
      }
      status =
          store.saveSourceLogo(teamId, accepted, order, context)
              ? ObservationOutcomeEnum.ACCEPTED
              : ObservationOutcomeEnum.UNCHANGED;
    }
    return new ObservationOutcome(team.nativeReference(), status, teamId, null, null, null);
  }

  private TeamView requireLnvTeam(UUID teamId) {
    TeamView team = store.team(teamId).orElseThrow(SportingResourceNotFoundException::new);
    if (team.provider() != CollectionProviderEnum.LNV) {
      throw new AccessDeniedException("Professional artwork is not permitted");
    }
    return team;
  }
}
