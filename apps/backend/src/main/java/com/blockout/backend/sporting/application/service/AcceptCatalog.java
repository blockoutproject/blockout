package com.blockout.backend.sporting.application.service;

import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.ObservationOutcomeEnum;
import com.blockout.backend.sporting.application.exception.SportingConflictException;
import com.blockout.backend.sporting.application.model.CatalogObservation;
import com.blockout.backend.sporting.application.model.ObservationOrder;
import com.blockout.backend.sporting.application.model.ObservationOutcome;
import com.blockout.backend.sporting.application.model.PoolKey;
import com.blockout.backend.sporting.application.port.SportingStore;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Applies ordered pool discovery to one authorized source and season. */
@Service
@RequiredArgsConstructor
public class AcceptCatalog {
  private final SportingStore store;

  /**
   * Validates submitted identities within the admitted source binding before advancing its read
   * evidence. Newer complete observations reconcile the entire binding across its packs and
   * competitions. Newer partial observations can add newly qualified pools while preserving all
   * known entries. Empty initial imports advance evidence only.
   *
   * @param binding exact admitted source-season binding
   * @param observation complete or partial discovery with safe qualified references
   * @param order observation order established at admission
   * @param reconstruction whether empty input must preserve previous membership
   * @return one positional outcome per submitted element, including duplicates
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public ObservationOutcome.Catalog accept(
      CatalogObservation.Binding binding,
      CatalogObservation observation,
      ObservationOrder order,
      boolean reconstruction) {
    Map<PoolKey, CatalogObservation.Pool> unique = new LinkedHashMap<>();
    for (CatalogObservation.Pool candidate : observation.pools()) {
      if (binding.provider() == CollectionProviderEnum.LNV
          && (!binding.organizerReference().equals(candidate.competitionReference())
              || !binding.organizerReference().equals(candidate.packReference()))) {
        throw new SportingConflictException("identity-conflict", List.of());
      }
      PoolKey key = key(binding, candidate);
      CatalogObservation.Pool previous = unique.putIfAbsent(key, candidate);
      if (previous != null && !previous.equals(candidate)) {
        throw new SportingConflictException("identity-conflict", List.of());
      }
    }
    Map<String, String> labels = observation.phaseLabels();
    if (labels != null && !labels.isEmpty()) {
      // LNV groups can share a phase label, but discovery must attest each named phase.
      Set<String> phaseReferences =
          unique.keySet().stream().map(PoolKey::reference).collect(Collectors.toSet());
      if (binding.provider() != CollectionProviderEnum.LNV
          || !phaseReferences.containsAll(labels.keySet())) {
        throw new SportingConflictException("identity-conflict", List.of());
      }
    }
    ObservationOrder previous = store.catalogOrder(binding.id());
    int precedence = previous == null ? 1 : order.compareTo(previous);
    if (precedence < 0) {
      return new ObservationOutcome.Catalog(
          observation.pools().stream()
              .map(pool -> ObservationOutcome.refused(pool.poolReference(), true))
              .toList(),
          false);
    }
    boolean authoritative =
        precedence > 0
            && observation.complete()
            && !(observation.pools().isEmpty() && reconstruction);
    Map<CatalogObservation.Pool, ObservationOutcome> outcomes = new HashMap<>();
    for (Map.Entry<PoolKey, CatalogObservation.Pool> entry : unique.entrySet()) {
      CatalogObservation.Pool candidate = entry.getValue();
      PoolKey key = entry.getKey();
      UUID knownId = authoritative ? null : store.pool(key).map(pool -> pool.id()).orElse(null);
      boolean acceptPresence = authoritative || (precedence > 0 && knownId == null);
      UUID id = acceptPresence ? store.acceptCatalogPool(key, candidate) : knownId;
      outcomes.put(
          candidate,
          id == null
              ? ObservationOutcome.refused(candidate.poolReference(), false)
              : new ObservationOutcome(
                  candidate.poolReference(),
                  acceptPresence
                      ? ObservationOutcomeEnum.ACCEPTED
                      : ObservationOutcomeEnum.UNCHANGED,
                  id,
                  null,
                  null,
                  null));
    }
    if (precedence > 0) {
      Set<UUID> presentIds =
          authoritative
              ? outcomes.values().stream()
                  .map(ObservationOutcome::resourceId)
                  .collect(Collectors.toSet())
              : Set.of();
      store.finishCatalog(binding, presentIds, authoritative, order, observation);
    }
    return new ObservationOutcome.Catalog(
        observation.pools().stream().map(outcomes::get).toList(), authoritative);
  }

  /**
   * Builds identity exclusively within the backend-authorized source and canonical season.
   *
   * @param binding authorized binding
   * @param pool native contextual reference
   * @return compound key without guessed tour/group components
   */
  private PoolKey key(CatalogObservation.Binding binding, CatalogObservation.Pool pool) {
    return new PoolKey(
        binding.provider(),
        binding.seasonId(),
        binding.organizerReference(),
        pool.competitionReference(),
        pool.tourReference(),
        pool.groupReference(),
        pool.poolReference());
  }
}
