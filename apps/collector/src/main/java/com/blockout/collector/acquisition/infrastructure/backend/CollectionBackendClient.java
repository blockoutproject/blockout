package com.blockout.collector.acquisition.infrastructure.backend;

import com.blockout.collector.acquisition.application.CollectionBackend;
import com.blockout.collector.acquisition.application.CollectionBackendFailure.Stage;
import com.blockout.collector.generated.ingestion.api.CollectionApi;
import com.blockout.collector.generated.ingestion.api.CollectorOperationsApi;
import com.blockout.collector.generated.ingestion.model.CollectionCycleStateEnum;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Native generated backend adapter; the existing ApiClient owns OAuth, decoding and no-retry HTTP.
 */
@Component
@RequiredArgsConstructor
public class CollectionBackendClient implements CollectionBackend {
  private final CollectorOperationsApi api;
  private final CollectionApi sources;

  /** {@inheritDoc} */
  @Override
  public Work work(UUID incarnationId) {
    return BackendExchange.once(
        Stage.WORK, null, () -> mapper.toView(api.getCollectionWork(incarnationId)));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Instant> runningCycleStartedAt(UUID cycleId, UUID incarnationId) {
    return BackendExchange.once(
        Stage.CYCLE,
        cycleId,
        () -> {
          var cycle = api.getCollectionCycle(cycleId);
          if (!cycleId.equals(cycle.getId())
              || !incarnationId.equals(cycle.getIncarnationId())
              || cycle.getState() != CollectionCycleStateEnum.RUNNING) {
            return Optional.empty();
          }
          return Optional.ofNullable(cycle.getStartedAt()).map(OffsetDateTime::toInstant);
        });
  }

  /** {@inheritDoc} */
  @Override
  public void observeSource(SourceProposal proposal) {
    BackendExchange.once(() -> sources.observeCollectionSeasonSource(mapper.toDto(proposal)));
  }

  private final CollectionBackendMapper mapper;

  /** {@inheritDoc} */
  @Override
  public Runtime current() {
    return BackendExchange.once(() -> mapper.toView(api.getCollectorRuntime()));
  }

  /** {@inheritDoc} */
  @Override
  public Runtime register(long revision, UUID incarnationId) {
    return BackendExchange.once(
        () -> mapper.toView(api.registerCollectorRuntime(mapper.toDto(revision, incarnationId))));
  }

  /** {@inheritDoc} */
  @Override
  public Cycle admit(StartCycle command) {
    return BackendExchange.once(
        () -> mapper.toView(api.startCollectionCycle(mapper.toDto(command))));
  }

  /** {@inheritDoc} */
  @Override
  public TargetPage targets(UUID cycleId, long page) {
    return BackendExchange.once(
        Stage.TARGETS,
        cycleId,
        () -> mapper.toView(api.listCollectionCycleTargets(cycleId, page, 50)));
  }

  /** {@inheritDoc} */
  @Override
  public void record(UUID cycleId, Result result) {
    BackendExchange.once(() -> api.recordCollectionResult(cycleId, mapper.toDto(result)));
  }

  /** {@inheritDoc} */
  @Override
  public void complete(UUID cycleId, Instant completedAt) {
    BackendExchange.once(
        Stage.COMPLETE,
        cycleId,
        () -> api.completeCollectionCycle(cycleId, mapper.toDto(completedAt)));
  }

  /** {@inheritDoc} */
  @Override
  public void interrupt(UUID cycleId, UUID incarnationId, Instant interruptedAt) {
    BackendExchange.once(
        Stage.INTERRUPT,
        cycleId,
        () ->
            api.interruptCollectionCycle(
                cycleId, mapper.toInterruption(incarnationId, interruptedAt)));
  }

  /** {@inheritDoc} */
  @Override
  public void validate(UUID sourceBindingId, Validation result) {
    BackendExchange.once(
        Stage.VALIDATE,
        result.cycleId(),
        () -> api.submitCollectionSourceValidation(sourceBindingId, mapper.toDto(result)));
  }
}
