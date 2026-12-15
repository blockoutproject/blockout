import { ApiError } from "@/shared/api/api-fetch";

/** Refresh after acknowledgement or a business refusal. A lost response leaves reads stale for manual recovery. */
export function contributionRefetchType(error: unknown) {
  if (!error) {
    return "active";
  }
  return error instanceof ApiError &&
    error.kind === "http" &&
    error.status !== 408 &&
    error.status !== 429 &&
    (error.status ?? 0) < 500
    ? "active"
    : "none";
}
