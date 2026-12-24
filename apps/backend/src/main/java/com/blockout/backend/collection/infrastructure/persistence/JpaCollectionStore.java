package com.blockout.backend.collection.infrastructure.persistence;

import com.blockout.backend.collection.application.exception.CollectionConflictException;
import com.blockout.backend.collection.application.exception.CollectionNotFoundException;
import com.blockout.backend.collection.application.model.CollectionAttempt;
import com.blockout.backend.collection.application.model.CollectionExchange.Held;
import com.blockout.backend.collection.application.model.CollectionResult;
import com.blockout.backend.collection.application.model.CollectionState;
import com.blockout.backend.collection.application.model.InitialCoverage;
import com.blockout.backend.collection.application.model.RecordCollectionResult;
import com.blockout.backend.collection.application.port.CollectionStore;
import com.blockout.backend.generated.ingestion.model.CollectionFamilyEnum;
import com.blockout.backend.generated.ingestion.model.CollectionInterruptionReasonEnum;
import com.blockout.backend.generated.ingestion.model.CollectionModeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionOutcomeEnum;
import com.blockout.backend.generated.ingestion.model.CollectionPhaseEnum;
import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import com.blockout.backend.generated.ingestion.model.CollectionStageEnum;
import com.blockout.backend.generated.ingestion.model.CollectionTargetKindEnum;
import com.blockout.backend.generated.ingestion.model.SourceValidationStateEnum;
import com.blockout.backend.shared.pagination.PageOffset;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.hibernate.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Current-state JPA adapter; locks and mutations require the application-owned transaction.
 * Repositories cannot silently start an isolated write or release a lock before the use case
 * commits.
 */
@Repository
@RequiredArgsConstructor
class JpaCollectionStore implements CollectionStore {
  private static final int TARGET_INSERT_BATCH_SIZE = 32;
  private static final Logger CONTROL_LOCK_LOG =
      LoggerFactory.getLogger("blockout.collection.control.lock");

  private final EntityManager entityManager;
  private final CollectorRuntimeRepository runtimes;
  private final CollectionControlRepository controls;
  private final SourceBindingRepository sources;
  private final CollectionCycleRepository cycles;
  private final CollectionTargetRepository targets;
  private final CollectionPersistenceMapper mapper;
  private final CollectionResultRepository results;
  private final InitialCoverageRepository coverage;
  private final InitialCoveragePersistenceMapper coverageMapper;

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Control ensureSeasonControl(
      UUID seasonId, CollectionProviderEnum provider, boolean enabledOnCreate) {
    CollectionFamilyEnum family = mapper.competitionFamily(provider);
    CollectionControlEntity entity =
        controls
            .findBySeasonIdAndFamily(seasonId, family)
            .orElseGet(
                () ->
                    controls.saveAndFlush(
                        new CollectionControlEntity(seasonId, family, enabledOnCreate)));
    return mapper.toView(entity);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Control setInitialIntent(
      UUID id, UUID requestId, Set<UUID> sourceIds, Set<UUID> scopeIds) {
    CollectionControlEntity entity =
        controls.findById(id).orElseThrow(CollectionNotFoundException::new);
    entity.setRequestId(requestId);
    entity.setRequestedMode(CollectionModeEnum.INITIAL_IMPORT);
    entity.getSourceBindingIds().clear();
    entity.getSourceBindingIds().addAll(sourceIds);
    entity.getScopeIds().clear();
    entity.getScopeIds().addAll(scopeIds);
    controls.flush();
    return mapper.toView(entity);
  }

  /** {@inheritDoc} */
  @Override
  public InitialCoverage.Page initialCoverage(UUID seasonId, int page, int size) {
    Slice<InitialCoverageEntity> slice = coverage.coverage(seasonId, PageRequest.of(page, size));
    return new InitialCoverage.Page(
        slice.stream().map(coverageMapper::toView).toList(), page, slice.hasNext());
  }

  /** {@inheritDoc} */
  @Override
  public List<InitialCoverage> initialCoverage(Set<UUID> sourceIds, Set<UUID> scopeIds) {
    return coverage.findBySourceBindingIdInAndScopeIdIn(sourceIds, scopeIds).stream()
        .map(coverageMapper::toView)
        .toList();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<InitialCoverage> initialCoverage(
      UUID sourceId, UUID scopeId, CollectionStageEnum stage, CollectionPhaseEnum phase) {
    return coverage
        .findById(new InitialCoverageEntity.Key(sourceId, scopeId, stage, phase))
        .map(coverageMapper::toView);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void saveInitialCoverage(InitialCoverage value) {
    InitialCoverageEntity entity =
        coverage
            .findById(
                new InitialCoverageEntity.Key(
                    value.sourceBindingId(), value.scopeId(), value.stage(), value.phase()))
            .orElse(null);
    if (entity == null) {
      entityManager.persist(coverageMapper.toEntity(value));
    } else {
      coverageMapper.update(value, entity);
    }
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void finishInitialCoverage(UUID cycleId) {
    coverage.finishRequested(
        cycleId, InitialCoverage.Status.REQUESTED, InitialCoverage.Status.UNAVAILABLE);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CollectionState.Target> firstTarget(
      UUID cycleId, List<UUID> scopeIds, CollectionTargetKindEnum kind) {
    return scopeIds.isEmpty()
        ? Optional.empty()
        : targets
            .findFirstByCycleIdAndScopeIdInAndKindOrderByScopeIdAsc(
                cycleId, scopeIds, mapper.persistedKind(kind))
            .map(mapper::toView);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Cycle lockCycleForUpdate(UUID id) {
    return mapper.toView(
        cycles.findByIdForUpdate(id).orElseThrow(CollectionNotFoundException::new),
        runtime().incarnationId());
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CollectionResult> result(
      UUID controlId, UUID scopeId, CollectionStageEnum stage, CollectionPhaseEnum phase) {
    return results
        .findById(new CollectionResultEntity.Key(controlId, scopeId, stage, phase))
        .map(mapper::toView);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void saveResult(UUID controlId, CollectionResult result) {
    CollectionResultEntity.Key key =
        new CollectionResultEntity.Key(controlId, result.scopeId(), result.stage(), result.phase());
    CollectionResultEntity entity = results.findById(key).orElse(null);
    if (entity == null) {
      entityManager.persist(mapper.toEntity(controlId, result));
    } else {
      if (entity.getCycleOrder() < result.cycleOrder()) {
        // The result writer already holds the control row through commit.
        CollectionControlEntity owner = controls.getReferenceById(controlId);
        if (owner.getCurrentFastCycleId() != null) {
          results.retainCompletionEvidence(
              controlId,
              entity.getCycleOrder(),
              result.scopeId(),
              result.stage().name(),
              result.phase().name(),
              entity.getReadOrdinal(),
              entity.getOutcome().name());
        }
      }
      mapper.update(result, entity);
      // A newer attempt without a grant cannot inherit the prior read's departure.
      entity.setReadStartedAt(null);
    }
    if (result.phase() == CollectionPhaseEnum.ACQUISITION) {
      controls.recordAttempt(controlId, result.observedAt());
    }
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void retainCompletionEvidence(CollectionState.Cycle cycle, RecordCollectionResult result) {
    results.retainCompletionEvidence(
        cycle.controlId(),
        cycle.cycleOrder(),
        result.scopeId(),
        result.stage().name(),
        result.phase().name(),
        result.readOrdinal(),
        result.outcome().name());
  }

  /** {@inheritDoc} */
  @Override
  public List<CollectionResult> catalogResults(UUID seasonId, List<UUID> sourceIds) {
    return sourceIds.isEmpty()
        ? List.of()
        : results.catalogResults(seasonId, sourceIds).stream().map(mapper::toView).toList();
  }

  /** {@inheritDoc} */
  @Override
  public CollectionState.ResultPage results(
      UUID controlId, CollectionState.ResultFilters filters, long page, int size) {
    CollectionState.ResultSummary summary =
        results.summary(controlId).orElseThrow(CollectionNotFoundException::new);
    if (page > PageOffset.maxPage(size)) {
      return new CollectionState.ResultPage(List.of(), page, false, summary);
    }
    Slice<CollectionResultRepository.CurrentResult> slice =
        results.currentResults(
            controlId,
            filters.query(),
            filters.status() == null ? null : filters.status().name(),
            filters.sourceId(),
            filters.stage() == null ? null : filters.stage().name(),
            PageRequest.of((int) page, size));
    return new CollectionState.ResultPage(
        slice.stream().map(this::resultRow).toList(), page, slice.hasNext(), summary);
  }

  /** Keeps a catalogue link absent when the result has no established source binding. */
  private CollectionState.ResultRow resultRow(CollectionResultRepository.CurrentResult row) {
    CollectionResult result = mapper.toView(row);
    if (row.getSourceId() == null) {
      return new CollectionState.ResultRow(result, row.getScopeLabel(), null);
    }
    CollectionState.ResultSource source =
        new CollectionState.ResultSource(
            row.getSourceId(),
            CollectionState.Source.label(
                row.getSourceDisplayName(), row.getSourceProvider(), row.getOrganizerReference()),
            row.getPackId(),
            row.getPoolId(),
            row.getPhaseReference());
    String scopeLabel =
        result.stage() == CollectionStageEnum.DISCOVERY ? source.label() : row.getScopeLabel();
    return new CollectionState.ResultRow(result, scopeLabel, source);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void complete(CollectionState.Cycle cycle, Instant completedAt) {
    cycles.findById(cycle.id()).orElseThrow().setCompletedAt(completedAt);
    if (cycle.controlId() != null
        && results.successful(cycle.controlId(), cycle.id(), cycle.cycleOrder())) {
      controls.recordSuccess(cycle.controlId(), completedAt);
    }
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Cycle interrupt(
      CollectionState.Cycle cycle, Instant interruptedAt, CollectionInterruptionReasonEnum reason) {
    CollectionCycleEntity entity = cycles.findById(cycle.id()).orElseThrow();
    entity.setCompletedAt(interruptedAt);
    entity.setInterruptionReason(reason);
    return mapper.toView(entity, cycle.incarnationId());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Source lockAcceptedSource(CollectionState.Source source) {
    return saveSource(source.toBuilder().locked(true).acceptedUrl(source.candidateUrl()).build());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Source createSource(
      UUID seasonId,
      CollectionProviderEnum provider,
      String organizerReference,
      String candidateUrl) {
    return mapper.toView(
        sources.save(
            new SourceBindingEntity(seasonId, provider, organizerReference, candidateUrl)));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Source saveSource(CollectionState.Source source) {
    SourceBindingEntity entity = sources.findById(source.id()).orElseThrow();
    // Renewing interrupted pending intent only changes the version-excluded cycle pointer.
    if (entity.getValidationState() == SourceValidationStateEnum.PENDING
        && source.validationState() == SourceValidationStateEnum.PENDING
        && !Objects.equals(entity.getCurrentCycleId(), source.currentCycleId())) {
      entityManager.lock(entity, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
    }
    mapper.update(source, entity);
    // Expose the native collector revision in the returned immutable view.
    sources.flush();
    return mapper.toView(entity);
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasOrdinarySources(UUID seasonId, CollectionProviderEnum provider) {
    return !sources.ordinarySources(seasonId, provider, Limit.of(1)).isEmpty();
  }

  /** {@inheritDoc} */
  @Override
  public List<CollectionAttempt> attempts(UUID controlId, List<UUID> scopeIds) {
    return scopeIds.isEmpty() ? List.of() : results.attempts(controlId, scopeIds);
  }

  /** {@inheritDoc} */
  @Override
  public CollectionState.ControlScope controlScope(UUID id) {
    return controls.controlScope(id).orElseThrow(CollectionNotFoundException::new);
  }

  /** {@inheritDoc} */
  @Override
  public UUID sourceSeason(UUID id) {
    return sources.seasonScope(id).orElseThrow(CollectionNotFoundException::new).seasonId();
  }

  /** {@inheritDoc} */
  @Override
  public CollectionState.CycleScope cycleScope(UUID id) {
    return cycles.scope(id).orElseThrow(CollectionNotFoundException::new);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Cycle lockCycle(UUID id) {
    return mapper.toView(
        cycles.findByIdForShare(id).orElseThrow(CollectionNotFoundException::new),
        runtime().incarnationId());
  }

  /** {@inheritDoc} */
  @Override
  public CollectionState.Runtime runtime() {
    return mapper.toView(runtimes.findById(1).orElseThrow());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Runtime lockRuntime() {
    return mapper.toView(runtimes.findCurrentForShare());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Runtime lockRuntimeForReplacement() {
    return mapper.toView(runtimes.findCurrentForUpdate());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Runtime replaceRuntime(UUID incarnationId) {
    CollectorRuntimeEntity runtime = runtimes.findById(1).orElseThrow();
    runtime.setIncarnationId(incarnationId);
    // The registration response carries the new native collector revision.
    runtimes.flush();
    return mapper.toView(runtime);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CollectionState.Control> control(UUID id) {
    return controls.findById(id).map(mapper::toView);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Control lockControl(UUID id) {
    return mapper.toView(requireLockedControl(id));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void lockControlRow(UUID id) {
    requireLockedControl(id);
  }

  private CollectionControlEntity requireLockedControl(UUID id) {
    boolean diagnose = CONTROL_LOCK_LOG.isInfoEnabled();
    long startedAt = diagnose ? System.nanoTime() : 0;
    try {
      return controls.findByIdForUpdate(id).orElseThrow(CollectionNotFoundException::new);
    } finally {
      if (diagnose) {
        logSlowControlLock(System.nanoTime() - startedAt);
      }
    }
  }

  private static void logSlowControlLock(long elapsedNanos) {
    if (elapsedNanos >= TimeUnit.SECONDS.toNanos(1)
        && RequestContextHolder.getRequestAttributes()
            instanceof ServletRequestAttributes attributes
        && attributes.getRequest().getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)
            instanceof String route) {
      CONTROL_LOCK_LOG
          .atInfo()
          .addKeyValue("operation", "collection_control_lock")
          .addKeyValue("http_route", route)
          .addKeyValue("lock_duration_ms", TimeUnit.NANOSECONDS.toMillis(elapsedNanos))
          .log("Slow collection control lock");
    }
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Control setControlIntent(
      UUID id, boolean enabled, UUID requestId, CollectionModeEnum mode) {
    CollectionControlEntity entity =
        controls.findById(id).orElseThrow(CollectionNotFoundException::new);
    entity.setEnabled(enabled);
    entity.setRequestId(requestId);
    entity.setRequestedMode(mode);
    if (requestId == null) {
      entity.getSourceBindingIds().clear();
      entity.getScopeIds().clear();
    }
    // Return the revision of this accepted intent, including collection changes.
    controls.flush();
    return mapper.toView(entity);
  }

  /** {@inheritDoc} */
  @Override
  public List<CollectionState.Control> controls() {
    return controls.findAllByOrderById().stream().map(mapper::toView).toList();
  }

  /** {@inheritDoc} */
  @Override
  public List<CollectionState.Control> controls(UUID seasonId) {
    return controls.findBySeasonIdOrderById(seasonId).stream().map(mapper::toView).toList();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CollectionState.Source> source(UUID id) {
    return sources.findById(id).map(mapper::toView);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CollectionState.Source> source(
      UUID seasonId, CollectionProviderEnum provider, String organizerReference) {
    return sources
        .findBySeasonIdAndProviderAndOrganizerReference(seasonId, provider, organizerReference)
        .map(mapper::toView);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CollectionState.LaunchedSource> launchedSource(
      UUID seasonId, CollectionProviderEnum provider, String organizerReference) {
    return sources.launchedSource(seasonId, provider, organizerReference);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Source lockSource(UUID id) {
    return mapper.toView(
        sources.findByIdForUpdate(id).orElseThrow(CollectionNotFoundException::new));
  }

  /** {@inheritDoc} */
  @Override
  public List<CollectionState.Source> sources(UUID seasonId) {
    return sources.findBySeasonIdOrderByProviderAscOrganizerReferenceAscIdAsc(seasonId).stream()
        .map(mapper::toView)
        .toList();
  }

  /** {@inheritDoc} */
  @Override
  public List<CollectionState.Source> ordinarySources(
      UUID seasonId, CollectionProviderEnum provider) {
    return sources.ordinarySources(seasonId, provider, Limit.unlimited()).stream()
        .map(mapper::toView)
        .toList();
  }

  /** {@inheritDoc} */
  @Override
  public List<CollectionState.Source> pendingValidations() {
    return sources.pendingValidations().stream().map(mapper::toView).toList();
  }

  /** {@inheritDoc} */
  @Override
  public List<UUID> runningValidationCycleIds(UUID incarnationId) {
    return cycles.runningValidationCycleIds(incarnationId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CollectionState.Cycle> cycle(UUID id) {
    UUID current = runtime().incarnationId();
    return cycles.findById(id).map(cycle -> mapper.toView(cycle, current));
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, CollectionState.Cycle> cycles(List<UUID> ids) {
    if (ids.isEmpty()) {
      return Map.of();
    }
    UUID current = runtime().incarnationId();
    return cycles.findByIdIn(ids).stream()
        .collect(
            Collectors.toUnmodifiableMap(
                CollectionCycleEntity::getId, cycle -> mapper.toView(cycle, current)));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public CollectionState.Cycle createCycle(
      CollectionState.StartCycle command,
      CollectionModeEnum mode,
      CollectionState.Candidate candidate,
      Instant now) {
    CollectionCycleEntity cycle = new CollectionCycleEntity(command, mode, candidate, now);
    try {
      // Resolve unique context conflicts here while the entire admission can still roll back.
      cycles.saveAndFlush(cycle);
    } catch (DataIntegrityViolationException exception) {
      throw new CollectionConflictException("invalid-cycle-context");
    }
    return mapper.toView(cycle, command.incarnationId());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void startControl(CollectionState.Control control, CollectionState.Cycle cycle) {
    CollectionControlEntity entity = controls.findById(control.id()).orElseThrow();
    entity.setCurrentCycleId(cycle.id());
    entity.setCurrentFastCycleId(null);
    entity.setLastStartedAt(cycle.startedAt());
    entity.setRequestId(null);
    entity.setRequestedMode(null);
    entity.getSourceBindingIds().clear();
    entity.getScopeIds().clear();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void startFastControl(CollectionState.Control control, CollectionState.Cycle cycle) {
    CollectionControlEntity entity = controls.findById(control.id()).orElseThrow();
    entity.setCurrentFastCycleId(cycle.id());
    entity.setLastStartedAt(cycle.startedAt());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void setValidationCycle(CollectionState.Source source, UUID cycleId) {
    sources.findById(source.id()).orElseThrow().setCurrentCycleId(cycleId);
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean validationUnsent(long cycleOrder) {
    return cycles.getReferenceById(cycleOrder).isValidationUnsent();
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void markValidationSent(long cycleOrder) {
    cycles.getReferenceById(cycleOrder).setValidationUnsent(false);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void discardCycle(UUID id) {
    if (id != null) {
      cycles.deleteById(id);
    }
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void addTargets(UUID cycleId, List<CollectionState.Target> values) {
    if (values.isEmpty()) {
      return;
    }
    // Snapshot inserts are queued until flush in the admission session.
    entityManager.unwrap(Session.class).setJdbcBatchSize(TARGET_INSERT_BATCH_SIZE);
    for (CollectionState.Target value : values) {
      entityManager.persist(newTarget(cycleId, value));
    }
  }

  /** {@inheritDoc} */
  @Override
  public CollectionState.SnapshotPage targets(UUID cycleId, int page, int size) {
    Slice<CollectionTargetEntity> slice =
        targets.findByCycleIdAndAdditionalFalseOrderByKindAscScopeIdAsc(
            cycleId, PageRequest.of(page, size));
    return new CollectionState.SnapshotPage(
        slice.getContent().stream().map(mapper::toView).toList(), slice.hasNext());
  }

  @Override
  public List<Held> exchangeRoles(UUID cycleId, Set<UUID> scopes) {
    return targets.exchangeRoles(cycleId, scopes).stream().map(mapper::toHeld).toList();
  }

  @Override
  public long nextReadOrdinal(UUID cycleId) {
    return targets.nextReadOrdinal(cycleId);
  }

  @Override
  public boolean reservedReference(UUID cycleId, String reference) {
    return reference != null
        && targets.existsByCycleIdAndReferenceAndReservationIdIsNotNull(cycleId, reference);
  }

  @Override
  public List<Held> reservationRoles(UUID reservationId) {
    return targets.findByReservationId(reservationId).stream().map(mapper::toHeld).toList();
  }

  private CollectionTargetEntity newTarget(UUID cycleId, CollectionState.Target target) {
    CollectionTargetEntity row = mapper.toEntity(target);
    row.setCycleId(cycleId);
    if (target.afterFinalScoreOnly()) {
      row.setKind(CollectionTargetEntity.Kind.STANDINGS_AFTER_FINAL_SCORE);
    }
    // Admission creates new snapshot keys. Merge would read each assigned key unnecessarily.
    return row;
  }

  private CollectionTargetEntity.Key key(UUID cycleId, CollectionState.Target target) {
    return new CollectionTargetEntity.Key(
        cycleId,
        target.scopeId(),
        target.afterFinalScoreOnly()
            ? CollectionTargetEntity.Kind.STANDINGS_AFTER_FINAL_SCORE
            : mapper.persistedKind(target.kind()));
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void addGrant(Held role) {
    CollectionTargetEntity row = newTarget(role.cycleId(), role.target());
    row.setAdditional(true);
    grant(row, role);
    entityManager.persist(row);
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void saveGrant(Held role) {
    CollectionTargetEntity row =
        targets
            .findById(key(role.cycleId(), role.target()))
            .orElseThrow(CollectionConflictException::invalidContext);
    grant(row, role);
  }

  private void grant(CollectionTargetEntity row, Held role) {
    entityManager.unwrap(Session.class).setJdbcBatchSize(TARGET_INSERT_BATCH_SIZE);
    row.setReservationId(role.reservationId());
    row.setReadOrdinal(role.readOrdinal());
    row.setOptional(role.optional());
    row.setReference(role.reservationId() == null ? null : role.reference());
    row.setStartedAt(role.startedAt());
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public Instant requireRead(
      CollectionState.Cycle cycle, CollectionState.Target target, long readOrdinal) {
    CollectionTargetEntity row = targets.getReferenceById(key(cycle.id(), target));
    if (row.getReadOrdinal() == null
        && !cycles.getReferenceById(cycle.cycleOrder()).isRequiresGrant()) {
      return null;
    }
    if (row.getReservationId() == null
        || row.getStartedAt() == null
        || !Objects.equals(row.getReadOrdinal(), readOrdinal)) {
      throw CollectionConflictException.invalidContext();
    }
    return row.getStartedAt();
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void recordRead(
      CollectionState.Cycle cycle,
      CollectionState.Target target,
      RecordCollectionResult command,
      Instant startedAt) {
    CollectionResultEntity acquisition = phase(cycle, command, CollectionPhaseEnum.ACQUISITION);
    if (acquisition == null) {
      return;
    }
    // The cycle can rotate before the next selection, including after a failed attempt.
    // The individual link owns the evidence, even when transport used a verified alternative.
    if (!Objects.equals(acquisition.getReadReference(), target.url())) {
      acquisition.setReadReference(target.url());
      acquisition.setLastVerifiedStart(null);
    }
    acquisition.setReadStartedAt(startedAt);
    if (acquisition.getOutcome() != CollectionOutcomeEnum.FAILED) {
      CollectionResultEntity integration = phase(cycle, command, CollectionPhaseEnum.INTEGRATION);
      if (integration == null) {
        return;
      }
      if (acquisition.getOutcome() == CollectionOutcomeEnum.SUCCESS
          && integration.getOutcome() == CollectionOutcomeEnum.SUCCESS) {
        acquisition.setLastVerifiedStart(startedAt);
      }
    }
    CollectionTargetEntity row = targets.getReferenceById(key(cycle.id(), target));
    row.setReservationId(null);
    row.setReference(null);
  }

  private CollectionResultEntity phase(
      CollectionState.Cycle cycle, RecordCollectionResult command, CollectionPhaseEnum phase) {
    return results
        .findById(
            new CollectionResultEntity.Key(
                cycle.controlId(), command.scopeId(), command.stage(), phase))
        .filter(
            row ->
                row.getCycleOrder() == cycle.cycleOrder()
                    && row.getReadOrdinal() == command.readOrdinal())
        .orElse(null);
  }

  /** {@inheritDoc} */
  @Override
  public List<CollectionState.UnfinishedPublicationTarget> unfinishedPublicationTargets(
      CollectionState.Cycle cycle, Set<CollectionTargetKindEnum> kinds) {
    Set<CollectionTargetEntity.Kind> retained = EnumSet.noneOf(CollectionTargetEntity.Kind.class);
    for (CollectionTargetKindEnum kind : kinds) {
      retained.add(mapper.persistedKind(kind));
    }
    if (kinds.contains(CollectionTargetKindEnum.STANDINGS)) {
      retained.add(CollectionTargetEntity.Kind.STANDINGS_AFTER_FINAL_SCORE);
    }
    return targets
        .unfinishedPublicationTargets(cycle.id(), cycle.controlId(), cycle.cycleOrder(), retained)
        .stream()
        .map(
            target ->
                new CollectionState.UnfinishedPublicationTarget(
                    target.scopeId(),
                    mapper.activeKind(target.kind()),
                    target.url(),
                    target.aliasUrl()))
        .toList();
  }

  @Override
  public List<CollectionState.FfvbPublication> ffvbPublications(List<UUID> bindings) {
    return entityManager
        .createQuery(
            """
        SELECT p.sourceBindingId, p.poolId, p.individualUrl, p.sharedUrl
        FROM FfvbPublicationEntity p WHERE p.sourceBindingId IN :bindings
        """,
            CollectionState.FfvbPublication.class)
        .setParameter("bindings", bindings)
        .getResultList();
  }

  @Override
  public void replaceFfvbPublications(UUID binding, Set<CollectionState.FfvbPublication> proofs) {
    entityManager
        .createQuery("DELETE FROM FfvbPublicationEntity p WHERE p.sourceBindingId = :binding")
        .setParameter("binding", binding)
        .executeUpdate();
    for (CollectionState.FfvbPublication proof : proofs) {
      entityManager.persist(new FfvbPublicationEntity(proof));
    }
  }

  @Override
  public void revokeFfvbPublication(UUID binding, UUID pool, String url) {
    entityManager
        .createQuery(
            """
        DELETE FROM FfvbPublicationEntity p
        WHERE p.sourceBindingId = :binding AND p.poolId = :pool AND p.sharedUrl = :url
        """)
        .setParameter("binding", binding)
        .setParameter("pool", pool)
        .setParameter("url", url)
        .executeUpdate();
  }

  /** {@inheritDoc} */
  @Override
  public List<CollectionState.PoolReservation> poolReservations(UUID cycleId) {
    return targets.poolReservations(cycleId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CollectionState.Target> target(
      UUID cycleId, UUID scopeId, CollectionTargetKindEnum kind) {
    if (kind == CollectionTargetKindEnum.STANDINGS) {
      return targets
          .findByCycleIdAndScopeIdAndKindIn(
              cycleId,
              scopeId,
              List.of(
                  CollectionTargetEntity.Kind.STANDINGS,
                  CollectionTargetEntity.Kind.STANDINGS_AFTER_FINAL_SCORE))
          .map(mapper::toView);
    }
    return targets
        .findById(new CollectionTargetEntity.Key(cycleId, scopeId, mapper.persistedKind(kind)))
        .map(mapper::toView);
  }
}
