package com.blockout.collector.acquisition.application;

import java.util.concurrent.CancellationException;
import java.util.function.Supplier;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** Retains the result of one synchronous read for scopes that share it. */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class ProviderReadAttempt<T> {
  private final T value;
  @Getter private final @Nullable RuntimeException failure;

  /** Runs the read immediately so later consumers observe the same value or failure. */
  public static <T> ProviderReadAttempt<T> capture(Supplier<T> read) {
    try {
      return new ProviderReadAttempt<>(read.get(), null);
    } catch (CancellationException stopped) {
      throw stopped;
    } catch (RuntimeException failure) {
      return new ProviderReadAttempt<>(null, failure);
    }
  }

  /** Returns the original value or rethrows the original failure without reading again. */
  public T value() {
    if (failure != null) {
      throw failure;
    }
    return value;
  }
}
