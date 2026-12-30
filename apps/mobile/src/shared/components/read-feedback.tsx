import type { UseQueryResult } from "@tanstack/react-query";
import type { ReactNode } from "react";
import { ErrorState, type ErrorStateProps } from "./state-card";
import { useExplicitRead } from "./use-explicit-read";

/** Native Query metadata; data, failures and request lifetimes remain with the query owner. */
export type ReadFeedbackQuery = Pick<
  UseQueryResult,
  "isPending" | "isError" | "refetch" | "isFetching"
> &
  Partial<Pick<UseQueryResult, "isEnabled" | "errorUpdatedAt">>;

/** Required-read feedback; the owner chooses its scope and preserves authorized data and children separately. */
export interface ReadFeedbackProps {
  /** The known content supplies its shape; its owner places pending content in the normal content flow. */
  loadingContent: ReactNode;
  query: ReadFeedbackQuery;
  /** A successful response may report required content unavailable without becoming a transport error. */
  failed?: boolean;
  errorMessage?: Pick<ErrorStateProps, "title" | "description">;
  /**
   * The owner supplies a safe explicit read, including when automatic fetching is disabled.
   * Omitted consumers use this enabled query's refetch.
   */
  onRetry?: () => Promise<unknown>;
}

/**
 * Keeps a first failed read visible when Query returns to pending during recovery.
 * Query retains errorUpdatedAt across that fetch; a new key starts with its own native metadata.
 */
export function hasReadError(query: ReadFeedbackQuery): boolean {
  return query.isError || (query.isPending && !!query.errorUpdatedAt);
}

/**
 * Uses structural loading only for an active first read and retains Error through its explicit Retry.
 * Only the gesture's promise combined with actual fetching makes the button busy; background and paused reads do not.
 * Owners key this component by their read context when the same mounted region changes resource or criteria.
 */
export function ReadFeedback({
  query,
  loadingContent,
  failed = false,
  errorMessage,
  onRetry,
}: Readonly<ReadFeedbackProps>) {
  // Observe fetch changes before the gesture so Query notifies a card mounted after a failure.
  const fetching = query.isFetching;
  const error = failed || hasReadError(query);
  const {
    requested: retryRequested,
    progressing: retrying,
    read: retry,
  } = useExplicitRead(async () => {
    try {
      await (onRetry ? onRetry() : query.refetch());
    } catch {
      // A rejected read remains the owner's failure and keeps this card available.
    }
  }, fetching);

  if (query.isEnabled === false && !onRetry) {
    return error ? <ErrorState {...errorMessage} /> : null;
  }
  if (!error && !retryRequested) {
    return query.isPending && fetching ? loadingContent : null;
  }
  return (
    <ErrorState
      {...errorMessage}
      onRetry={() => void retry()}
      retrying={retrying}
    />
  );
}
