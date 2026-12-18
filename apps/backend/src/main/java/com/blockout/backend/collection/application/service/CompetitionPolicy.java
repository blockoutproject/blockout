package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.RecordCollectionResult;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.service.FreezeCollectionTargets.Passage;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionSourceScopeEnum;
import com.blockout.backend.sporting.application.model.AcquisitionReference;
import java.net.URI;
import java.util.List;
import java.util.UUID;

/** Source decisions for qualified competition work. Only the admission service freezes targets. */
abstract class CompetitionPolicy {
  private static final CompetitionPolicy FFVB = new FfvbCollectionPolicy();
  private static final CompetitionPolicy LNV = new LnvCollectionPolicy();

  static CompetitionPolicy forProvider(CollectionProviderEnum provider) {
    return switch (provider) {
      case FFVB -> FFVB;
      case LNV -> LNV;
    };
  }

  abstract CompetitionSchedule schedule(CompetitionScheduleProperties schedules);

  abstract FollowUpReservations reservations(CollectionStore store, Cycle primary);

  /** Selects from one bounded owner page, including any associated match detail reads. */
  abstract void select(Passage passage, List<AcquisitionReference> references);

  Target forRead(Target target) {
    return target;
  }

  CollectionSourceScopeEnum sourceScope(CollectionSourceScopeEnum proposed) {
    return null;
  }

  URI sportingFollowUp(Target admitted, UUID matchId, URI qualifiedUrl) {
    return null;
  }

  void validateSportingAttempt(RecordCollectionResult command) {
    throw CollectionConflictException.invalidContext();
  }

  /**
   * A qualified failure code identifies its source even in historical evidence without a target.
   */
  static boolean structuralFailure(URI reasonType) {
    return FfvbCollectionPolicy.UNSUPPORTED_CALENDAR_FORMAT.equals(reasonType);
  }
}
