package com.blockout.backend.collection.application.service;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.model.CollectionAttempt;
import com.blockout.backend.collection.application.model.CollectionExchange.Fact;
import com.blockout.backend.collection.application.model.CollectionExchange.Held;
import com.blockout.backend.collection.application.model.CollectionExchange.Key;
import com.blockout.backend.collection.application.model.CollectionExchange.Page;
import com.blockout.backend.collection.application.model.CollectionExchange.Role;
import com.blockout.backend.collection.application.model.CollectionState.Control;
import com.blockout.backend.collection.application.model.CollectionState.Cycle;
import com.blockout.backend.collection.application.model.CollectionState.FfvbPublication;
import com.blockout.backend.collection.application.model.CollectionState.SnapshotPage;
import com.blockout.backend.collection.application.model.CollectionState.Source;
import com.blockout.backend.collection.application.model.CollectionState.Target;
import com.blockout.backend.collection.application.model.CollectionWorkMapper;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.collection.application.service.FreezeCollectionTargets.AttemptKey;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.sporting.application.model.AcquisitionReference;
import com.blockout.backend.sporting.application.model.AcquisitionWindow;
import com.blockout.backend.sporting.application.model.SportingViews.CollectionSeasonView;
import com.blockout.backend.sporting.application.service.ReadCollectionSeasons;
import com.blockout.backend.sporting.application.service.ReadSportingAcquisition;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Current authorized references and evidence, without selecting deadlines or granting reads. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class CollectionFacts {
  private static final int PAGE_SIZE = 200;

  private final CollectionStore store;
  private final CollectorRuntimeAccess runtime;
  private final ReadCollectionSeasons seasons;
  private final ProviderAccessProperties profiles;
  private final ReadSportingAcquisition sporting;
  private final CollectionWorkMapper mapper;
  private final FreezeCollectionTargets targets;
  private final FfvbChecks checks;

  /** The first page includes source catalogues. The cursor never splits roles for a pool. */
  @Transactional
  public Page page(
      UUID incarnationId,
      UUID controlId,
      long revision,
      UUID afterId,
      Instant readFrom,
      Instant readThrough,
      Instant missingPointsAfter,
      Instant missingPointsThrough) {
    runtime.requireCurrent(incarnationId);
    Control control =
        store.control(controlId).orElseThrow(CollectionConflictException::invalidContext);
    CollectionRevision.requireRevision(revision, control.revision());
    if (control.seasonId() == null
        || readFrom == null
        || readThrough == null
        || readThrough.isBefore(readFrom)
        || missingPointsThrough.isBefore(missingPointsAfter)) {
      throw CollectionConflictException.invalidContext();
    }
    CollectionSeasonView season = seasons.collectionState(control.seasonId());
    Map<String, Source> bindings = bindings(control, season);
    if (bindings.isEmpty()) {
      return new Page(List.of(), null);
    }
    FfvbSharing sharing = sharing(bindings, season);
    List<AcquisitionReference> references =
        !CollectionLifecycle.activeOrSeasonless(season)
            ? List.of()
            : sporting.acquisitionPools(
                season.id(),
                control.competitionProvider(),
                bindings.keySet(),
                false,
                new AcquisitionWindow(
                    readFrom, Duration.between(readFrom, readThrough), Duration.ZERO),
                afterId,
                missingPointsAfter,
                missingPointsThrough,
                sharing.sharedWithPoints());
    List<UUID> pools = references.stream().map(AcquisitionReference::poolId).distinct().toList();
    List<UUID> scopes = new ArrayList<>(pools);
    if (afterId == null) {
      bindings.values().forEach(binding -> scopes.add(binding.id()));
    }
    Map<AttemptKey, CollectionAttempt> attempts = targets.readAttempts(control, scopes);
    Map<UUID, FfvbChecks.Pending> pending = pools.isEmpty() ? Map.of() : checks.pending(pools);
    Set<Key> committed = new HashSet<>();
    Set<UUID> scopeIds = Set.copyOf(scopes);
    collectCommitted(control.currentCycleId(), scopeIds, committed);
    collectCommitted(control.currentFastCycleId(), scopeIds, committed);
    List<Fact> items = new ArrayList<>();
    if (afterId == null) {
      for (Source source : bindings.values()) {
        Target target = mapper.toDiscoveryTarget(source, season);
        items.add(fact(target, source, null, targets.attempt(target, attempts), null, committed));
      }
    }
    for (AcquisitionReference reference : references) {
      Source source = bindings.get(reference.poolKey().organizerReference());
      Target target = sharing.withAlias(mapper.toTarget(reference, source, season));
      items.add(
          fact(
              target,
              source,
              reference,
              targets.attempt(target, attempts),
              pending.get(reference.poolId()),
              committed));
    }
    return new Page(List.copyOf(items), pools.size() == PAGE_SIZE ? pools.getLast() : null);
  }

  private void collectCommitted(UUID cycleId, Set<UUID> scopes, Set<Key> committed) {
    if (cycleId != null && !scopes.isEmpty()) {
      for (Held role : store.exchangeRoles(cycleId, scopes)) {
        if (role.reservationId() != null) {
          committed.add(new Key(role.target()));
        }
      }
    }
  }

  private static Fact fact(
      Target target,
      Source source,
      AcquisitionReference pool,
      CollectionAttempt attempt,
      FfvbChecks.Pending pending,
      Set<Key> committed) {
    if (attempt != null && !Objects.equals(target.url(), attempt.readReference())) {
      attempt = null;
    }
    return new Fact(
        FreezeCollectionTargets.withAttempt(target, attempt),
        source.scope(),
        pool == null ? source.validatedAt() : null,
        attempt == null ? null : attempt.readStartedAt(),
        attempt == null ? null : attempt.lastVerifiedStart(),
        attempt != null && attempt.complete(),
        pool != null && pool.hasFixtures(),
        pool == null ? List.of() : pool.pendingStarts().stream().sorted().toList(),
        pool == null ? null : pool.missingSetPointsSince(),
        pending == null ? List.of() : pending.finalChanges().stream().sorted().toList(),
        pending == null ? null : pending.doubtSince(),
        committed.contains(new Key(target)));
  }

  /** Only required roles count towards the initial scope. Supplements can be granted later. */
  void freeze(Cycle cycle, Control control, CollectionSeasonView season, List<Role> selection) {
    List<Target> selected = resolve(control, season, selection);
    List<Target> required = new ArrayList<>();
    for (int i = 0; i < selected.size(); i++) {
      if (!selection.get(i).optional()) {
        required.add(selected.get(i));
      }
    }
    store.addTargets(cycle.id(), required);
  }

  /** A retry can only acknowledge the same initial obligations, never later grants. */
  void requireSameSelection(UUID cycleId, List<Role> roles) {
    Map<Key, Target> snapshot = new HashMap<>();
    for (int page = 0; ; page++) {
      SnapshotPage batch = store.targets(cycleId, page, PAGE_SIZE);
      for (Target target : batch.items()) {
        snapshot.put(new Key(target), target);
      }
      if (!batch.hasNext()) {
        break;
      }
    }
    List<Role> required = roles.stream().filter(role -> !role.optional()).toList();
    if (required.isEmpty() || required.size() != snapshot.size()) {
      throw CollectionConflictException.invalidContext();
    }
    match(required, snapshot);
  }

  /** Revalidate the exact proposed subset under the caller's control and season guards. */
  List<Target> resolve(Control control, CollectionSeasonView season, List<Role> roles) {
    if (roles.isEmpty() || roles.stream().anyMatch(Objects::isNull)) {
      throw CollectionConflictException.invalidContext();
    }
    Set<UUID> requested = new HashSet<>();
    for (Role role : roles) {
      if (role.scopeId() == null || role.sourceBindingId() == null) {
        throw CollectionConflictException.invalidContext();
      }
      requested.add(role.sourceBindingId());
    }
    Map<String, Source> bindings = bindings(control, season);
    bindings.values().removeIf(source -> !requested.contains(source.id()));
    Map<Key, Target> candidates = new HashMap<>();
    for (Source source : bindings.values()) {
      Target target = mapper.toDiscoveryTarget(source, season);
      candidates.put(new Key(target), target);
    }
    List<UUID> pools =
        roles.stream()
            .filter(role -> role.kind() != CollectionTargetKindEnum.DISCOVERY)
            .map(Role::scopeId)
            .distinct()
            .toList();
    if (!pools.isEmpty() && !bindings.isEmpty() && CollectionLifecycle.activeOrSeasonless(season)) {
      for (int start = 0; start < pools.size(); start += PAGE_SIZE) {
        Set<UUID> ids = Set.copyOf(pools.subList(start, Math.min(start + PAGE_SIZE, pools.size())));
        for (AcquisitionReference reference :
            sporting.selectedPools(
                season.id(), control.competitionProvider(), bindings.keySet(), ids)) {
          Source source = bindings.get(reference.poolKey().organizerReference());
          Target target = mapper.toTarget(reference, source, season);
          candidates.put(new Key(target), target);
        }
      }
      FfvbSharing.qualifySelected(publications(bindings), candidates);
    }
    return match(roles, candidates);
  }

  private static List<Target> match(List<Role> roles, Map<Key, Target> candidates) {
    List<Target> selected = new ArrayList<>();
    Set<Link> required = new HashSet<>();
    for (Role role : roles) {
      Target target = candidates.remove(new Key(role.scopeId(), role.kind()));
      if (target == null
          || !target.sourceBindingId().equals(role.sourceBindingId())
          || role.reference() == null
          || (!role.reference().equals(target.url())
              && !role.reference().equals(target.aliasUrl()))) {
        throw CollectionConflictException.invalidContext();
      }
      if (!role.optional()) {
        required.add(new Link(role.scopeId(), role.reference()));
      }
      selected.add(target);
    }
    for (Role role : roles) {
      if (role.optional() && !required.contains(new Link(role.scopeId(), role.reference()))) {
        throw CollectionConflictException.invalidContext();
      }
    }
    return List.copyOf(selected);
  }

  private List<FfvbPublication> publications(Map<String, Source> bindings) {
    return store.ffvbPublications(bindings.values().stream().map(Source::id).toList());
  }

  private FfvbSharing sharing(Map<String, Source> bindings, CollectionSeasonView season) {
    List<FfvbPublication> proofs = publications(bindings);
    Set<UUID> pools = proofs.stream().map(FfvbPublication::poolId).collect(Collectors.toSet());
    Set<String> sharedUrls =
        proofs.stream().map(FfvbPublication::sharedUrl).collect(Collectors.toSet());
    return new FfvbSharing(
        proofs,
        pools.isEmpty()
            ? Map.of()
            : sporting.ffvbPools(season.id(), bindings.keySet(), pools, sharedUrls));
  }

  private Map<String, Source> bindings(Control control, CollectionSeasonView season) {
    if (season == null
        || !season.id().equals(control.seasonId())
        || !control.enabled()
        || control.competitionProvider() == null
        || !profiles.minimumSpacing().containsKey(control.competitionProvider())) {
      throw CollectionConflictException.invalidContext();
    }
    CollectionLifecycle.requireOpen(season);
    Map<String, Source> bindings = new LinkedHashMap<>();
    for (Source source : store.ordinarySources(season.id(), control.competitionProvider())) {
      if (source.locked()) {
        bindings.put(source.organizerReference(), source);
      }
    }
    return bindings;
  }

  private record Link(UUID scopeId, String reference) {}
}
