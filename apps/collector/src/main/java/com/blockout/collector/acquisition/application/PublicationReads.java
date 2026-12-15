package com.blockout.collector.acquisition.application;

import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Bounded concurrent supplier reads with submissions on the passage thread. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PublicationReads {

  /**
   * Prepares publication reads in dispatch order and consumes them as they finish.
   *
   * @param publications ordered provider publications
   * @param width maximum concurrent reads for this selection
   * @param prepareRead allocates any dispatch-time context and returns the supplier read
   * @param refillBeforeSubmitting whether another read can start before applying a ready result
   * @param requireActive guard checked on the reader and passage threads before submission
   * @param <T> provider publication work
   */
  public static <T> void collect(
      List<T> publications,
      int width,
      Function<T, Supplier<Runnable>> prepareRead,
      boolean refillBeforeSubmitting,
      Runnable requireActive) {
    if (width == 1 || publications.size() <= 1) {
      publications.forEach(publication -> prepareRead.apply(publication).get().run());
      return;
    }
    try (ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor()) {
      ExecutorCompletionService<Runnable> completed = new ExecutorCompletionService<>(readers);
      Iterator<Supplier<Runnable>> pending = publications.stream().map(prepareRead).iterator();
      try {
        for (int i = 0; i < width && pending.hasNext(); i++) {
          dispatch(completed, pending.next(), requireActive);
        }
        for (int i = 0; i < publications.size(); i++) {
          Runnable submit = completed.take().get();
          requireActive.run();
          if (refillBeforeSubmitting && pending.hasNext()) {
            dispatch(completed, pending.next(), requireActive);
          }
          submit.run();
          if (!refillBeforeSubmitting && pending.hasNext()) {
            dispatch(completed, pending.next(), requireActive);
          }
        }
      } finally {
        readers.shutdownNow();
      }
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      CancellationException cancelled =
          new CancellationException("Publication collection interrupted");
      cancelled.initCause(stopped);
      throw cancelled;
    } catch (ExecutionException failed) {
      if (failed.getCause() instanceof CancellationException stopped) {
        throw stopped;
      }
      throw new IllegalStateException("Publication reader failed", failed.getCause());
    }
  }

  /** The passage thread cannot see a reader's interruption once a failure becomes a submission. */
  private static void dispatch(
      ExecutorCompletionService<Runnable> completed,
      Supplier<Runnable> read,
      Runnable requireActive) {
    completed.submit(
        () -> {
          Runnable submission = read.get();
          requireActive.run();
          return submission;
        });
  }
}
