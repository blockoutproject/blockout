package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionResult;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.RecordCollectionResult;
import com.blockout.backend.collection.application.model.RecordCollectionResult.Publication;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.sporting.application.port.SportingStore.FfvbPool;
import com.blockout.backend.sporting.application.service.ReadSportingAcquisition;
import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.apache.hc.core5.http.NameValuePair;
import org.apache.hc.core5.net.URIBuilder;
import org.springframework.stereotype.Component;

/** Discovery identifies pairs. A sporting read changes only its own role of a known pair. */
@Component
@RequiredArgsConstructor
class FfvbPublicationEvidence {
  private final CollectionStore store;
  private final ReadSportingAcquisition reads;

  void record(Cycle cycle, UUID season, Target target, RecordCollectionResult command) {
    List<Publication> submitted = command.sharedPublications();
    if (submitted.isEmpty()) {
      return;
    }
    if (target.provider() != CollectionProviderEnum.FFVB) {
      throw CollectionConflictException.invalidContext();
    }
    switch (command.stage()) {
      case DISCOVERY -> {
        requireIntegrated(cycle, command);
        if (command.obtainedCount() == null || submitted.size() > command.obtainedCount()) {
          throw CollectionConflictException.invalidContext();
        }
        qualify(season, target, submitted);
        store.recordFfvbPublications(target.sourceBindingId(), submitted);
      }
      case CALENDAR, STANDINGS -> recordRole(cycle, target, command);
      default -> throw CollectionConflictException.invalidContext();
    }
  }

  private void recordRole(Cycle cycle, Target target, RecordCollectionResult command) {
    Publication pair = command.sharedPublications().getFirst();
    if (command.sharedPublications().size() != 1
        || !pair.poolId().equals(target.poolId())
        || !pair.individualUrl().toString().equals(target.url())
        || pair.compared() == pair.contradicted()) {
      throw CollectionConflictException.invalidContext();
    }
    if (pair.compared()) {
      requireIntegrated(cycle, command);
    } else if (command.phase() != CollectionPhaseEnum.ACQUISITION
        || command.outcome() != CollectionOutcomeEnum.FAILED) {
      throw CollectionConflictException.invalidContext();
    }
    store.updateFfvbRole(target.sourceBindingId(), pair, command.stage());
  }

  private void requireIntegrated(Cycle cycle, RecordCollectionResult command) {
    if (command.phase() != CollectionPhaseEnum.INTEGRATION
        || command.outcome() != CollectionOutcomeEnum.SUCCESS
        || command.rejectedCount() != null && command.rejectedCount() != 0) {
      throw CollectionConflictException.invalidContext();
    }
    CollectionResult acquired =
        store
            .result(
                cycle.controlId(),
                command.scopeId(),
                command.stage(),
                CollectionPhaseEnum.ACQUISITION)
            .orElseThrow(CollectionConflictException::invalidContext);
    if (acquired.cycleOrder() != cycle.cycleOrder()
        || acquired.readOrdinal() != command.readOrdinal()
        || acquired.outcome() != CollectionOutcomeEnum.SUCCESS) {
      throw CollectionConflictException.invalidContext();
    }
  }

  private void qualify(UUID season, Target target, List<Publication> submitted) {
    Set<UUID> ids = new HashSet<>();
    for (Publication pair : submitted) {
      if (pair.contradicted() || !ids.add(pair.poolId())) {
        throw CollectionConflictException.invalidContext();
      }
    }
    Map<UUID, FfvbPool> pools =
        reads.ffvbPools(season, Set.of(target.organizerReference()), ids, Set.of());
    for (Publication pair : submitted) {
      FfvbPool pool = pools.get(pair.poolId());
      if (pool == null || !matches(target, pair, pool)) {
        throw CollectionConflictException.invalidContext();
      }
    }
  }

  private static boolean matches(Target target, Publication pair, FfvbPool pool) {
    if (!pair.individualUrl().toString().equals(pool.calendarUrl())) {
      return false;
    }
    Map<String, String> group = fields(target, pair.sharedUrl());
    Map<String, String> single = fields(target, pair.individualUrl());
    String division = pool.key().competitionReference();
    String tour = Objects.requireNonNullElse(pool.key().tourReference(), "");
    return pool.key().reference().equals(single.get("poule"))
        && single.getOrDefault("division", "").isBlank()
        && division.equals(single.get("coddiv"))
        && division.equals(group.get("division"))
        && division.equals(group.getOrDefault("coddiv", division))
        && tour.equals(single.getOrDefault("tour", ""))
        && tour.equals(group.getOrDefault("tour", ""))
        && (tour.isBlank() || pool.key().reference().equals(pool.key().groupReference()))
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
