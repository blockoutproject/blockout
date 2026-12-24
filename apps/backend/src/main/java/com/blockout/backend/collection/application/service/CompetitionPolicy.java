package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.RecordCollectionResult;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.service.FreezeCollectionTargets.Passage;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionSourceScopeEnum;
import java.net.URI;
import java.util.UUID;

/** Source decisions for qualified competition work. Only the admission service freezes targets. */
abstract class CompetitionPolicy {
  static CompetitionPolicy forProvider(CollectionProviderEnum provider) {
    return switch (provider) {
      case FFVB -> FfvbCollectionPolicy.INSTANCE;
      case LNV -> LnvCollectionPolicy.INSTANCE;
    };
  }

  /** New readers select their periodic work. The phase reader retains its fixed grid. */
  boolean collectorSelected() {
    return true;
  }

  FollowUpReservations reservations(CollectionStore store, Cycle primary) {
    throw CollectionConflictException.invalidContext();
  }

  /** Selects work from bounded owner pages, including associated match detail reads. */
  abstract void select(Passage passage);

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
