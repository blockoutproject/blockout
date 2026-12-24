package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionResult;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.FfvbPublication;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.RecordCollectionResult;
import com.blockout.backend.collection.application.model.RecordCollectionResult.Publication;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import com.blockout.backend.sporting.application.port.SportingStore.FfvbPool;
import com.blockout.backend.sporting.application.service.ReadSportingAcquisition;
import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.apache.hc.core5.http.NameValuePair;
import org.apache.hc.core5.net.URIBuilder;
import org.springframework.stereotype.Component;

/** A successful comparison can establish sharing. An unchanged pair can only retain it. */
@Component
@RequiredArgsConstructor
class FfvbPublicationEvidence {
  private final CollectionStore store;
  private final ReadSportingAcquisition reads;

  void record(Cycle cycle, UUID season, Target target, RecordCollectionResult command) {
    boolean ffvb = target.provider() == CollectionProviderEnum.FFVB;
    boolean catalogue = ffvb && command.stage() == CollectionStageEnum.DISCOVERY;
    if (!command.sharedPublications().isEmpty()) {
      if (!catalogue
          || command.phase() != CollectionPhaseEnum.INTEGRATION
          || command.outcome() != CollectionOutcomeEnum.SUCCESS
          || command.obtainedCount() == null
          || command.sharedPublications().size() > command.obtainedCount()
          || command.rejectedCount() != null && command.rejectedCount() != 0) {
        throw CollectionConflictException.invalidContext();
      }
      CollectionResult acquired =
          store
              .result(
                  cycle.controlId(),
                  target.scopeId(),
                  CollectionStageEnum.DISCOVERY,
                  CollectionPhaseEnum.ACQUISITION)
              .orElseThrow(CollectionConflictException::invalidContext);
      if (acquired.cycleOrder() != cycle.cycleOrder()
          || acquired.readOrdinal() != command.readOrdinal()
          || acquired.outcome() != CollectionOutcomeEnum.SUCCESS) {
        throw CollectionConflictException.invalidContext();
      }
      replace(season, target, command.sharedPublications());
    } else if (catalogue
        && (command.phase() == CollectionPhaseEnum.INTEGRATION
            || command.outcome() != CollectionOutcomeEnum.SUCCESS)) {
      store.replaceFfvbPublications(target.sourceBindingId(), Set.of());
    } else if (ffvb
        && target.aliasUrl() != null
        && command.outcome() != CollectionOutcomeEnum.SUCCESS) {
      store.revokeFfvbPublication(target.sourceBindingId(), target.poolId(), target.url());
    }
  }

  private void replace(UUID season, Target target, List<Publication> submitted) {
    UUID binding = target.sourceBindingId();
    Set<UUID> ids = new HashSet<>();
    for (Publication pair : submitted) {
      if (!ids.add(pair.poolId())) {
        throw CollectionConflictException.invalidContext();
      }
    }
    Map<UUID, FfvbPool> pools =
        reads.ffvbPools(season, Set.of(target.organizerReference()), ids, Set.of());
    Set<FfvbPublication> previous = Set.copyOf(store.ffvbPublications(List.of(binding)));
    Set<FfvbPublication> current = new HashSet<>();
    for (Publication pair : submitted) {
      FfvbPool pool = pools.get(pair.poolId());
      if (pool == null || !matches(target, pair, pool)) {
        throw CollectionConflictException.invalidContext();
      }
      FfvbPublication proof =
          new FfvbPublication(
              binding, pair.poolId(), pool.calendarUrl(), pair.sharedUrl().toString());
      if (pair.compared() || previous.contains(proof)) {
        current.add(proof);
      }
    }
    if (!previous.equals(current)) {
      store.replaceFfvbPublications(binding, current);
    }
  }

  private static boolean matches(Target target, Publication pair, FfvbPool pool) {
    if (!pair.individualUrl().toString().equals(pool.calendarUrl())) {
      return false;
    }
    Map<String, String> group = fields(target, pair.sharedUrl());
    Map<String, String> single = fields(target, pair.individualUrl());
    String division = pool.key().competitionReference();
    return pool.key().reference().equals(single.get("poule"))
        && single.getOrDefault("division", "").isBlank()
        && division.equals(single.get("coddiv"))
        && division.equals(group.get("division"))
        && division.equals(group.getOrDefault("coddiv", division))
        && group.getOrDefault("tour", "").equals(single.getOrDefault("tour", ""))
        && group.getOrDefault("poule", "").isBlank();
  }

  /** Sharing never authorizes a different origin, season, organizer or filtered calendar. */
  private static Map<String, String> fields(Target target, URI uri) {
    if (!"https".equalsIgnoreCase(uri.getScheme())
        || !"www.ffvbbeach.org".equalsIgnoreCase(uri.getHost())
        || uri.getPort() != -1 && uri.getPort() != 443
        || uri.getUserInfo() != null
        || uri.getFragment() != null
        || !"/ffvbapp/resu/vbspo_calendrier.php".equals(uri.getRawPath())) {
      throw CollectionConflictException.invalidContext();
    }
    Map<String, String> fields = new HashMap<>();
    for (NameValuePair field : new URIBuilder(uri).getQueryParams()) {
      if (field.getValue() == null || fields.put(field.getName(), field.getValue()) != null) {
        throw CollectionConflictException.invalidContext();
      }
    }
    if (!target.seasonLabel().equals(fields.get("saison"))
        || !target.organizerReference().equals(fields.get("codent"))
        || !"COMPLET".equals(fields.get("calend"))
        || !fields.getOrDefault("equipe", "").isEmpty()
        || !fields.getOrDefault("rech_equipe", "").isEmpty()) {
      throw CollectionConflictException.invalidContext();
    }
    return fields;
  }
}
