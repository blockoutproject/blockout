import type { QueryClient, QueryKey } from "@tanstack/react-query";

/**
 * Only update the representation that was submitted. Query's structural sharing
 * preserves its reference through an unchanged refresh. A failed read still needs
 * its own recovery, and a newer representation keeps its ordinary invalidation.
 */
export function captureCurrentRead(client: QueryClient, queryKey: QueryKey) {
  const submitted = client.getQueryData(queryKey);
  return () => {
    const current = client.getQueryState(queryKey);
    return (
      submitted != null &&
      current?.status === "success" &&
      current.data === submitted
    );
  };
}
