package com.blockout.collector.acquisition.application;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import com.blockout.collector.generated.ingestion.model.CollectionCycleStateEnum;
import com.blockout.collector.generated.ingestion.model.CollectionModeEnum;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.support.CronTrigger;

/** Admitted cycle responses and scheduled callbacks used by collector orchestration tests. */
public final class CollectionCycleFixture {
  private CollectionCycleFixture() {}

  /** Finds the unique poll with this cadence, independently of other registered triggers. */
  public static Runnable poll(TaskScheduler timer, String expression) {
    ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
    verify(timer).schedule(callback.capture(), eq(CronTrigger.forLenientExecution(expression)));
    return callback.getValue();
  }

  /**
   * Correlates a running periodic control response to the lifecycle's admission request.
   *
   * @param command explicit control admission whose identities remain unchanged
   * @return running control response with cycle order 1 without a candidate or completion time
   */
  static CollectionBackend.Cycle runningControl(CollectionBackend.StartCycle command) {
    return runningControl(command, CollectionModeEnum.PERIODIC);
  }

  /** Preserves the control request identity with the mode admitted by the backend. */
  static CollectionBackend.Cycle runningControl(
      CollectionBackend.StartCycle command, CollectionModeEnum mode) {
    return new CollectionBackend.Cycle(
        command.cycleId(),
        command.incarnationId(),
        command.controlId(),
        command.sourceBindingId(),
        1,
        mode,
        CollectionCycleStateEnum.RUNNING,
        null);
  }

  /**
   * Correlates a running validation response with the scenario's exact candidate.
   *
   * @param command explicit candidate admission whose identities remain unchanged
   * @param candidate scenario-owned source configuration frozen by admission
   * @return running candidate response with cycle order 1 and no control mode
   */
  static CollectionBackend.Cycle runningCandidate(
      CollectionBackend.StartCycle command, CollectionBackend.Candidate candidate) {
    return new CollectionBackend.Cycle(
        command.cycleId(),
        command.incarnationId(),
        command.controlId(),
        command.sourceBindingId(),
        1,
        null,
        CollectionCycleStateEnum.RUNNING,
        candidate);
  }
}
