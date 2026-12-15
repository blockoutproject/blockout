import { ApiError } from "@/shared/api/api-fetch";

/** Schedule conflicts and stale targets are distinct from transport failures. */
export function announcementFailure(error: unknown) {
  if (
    error instanceof ApiError &&
    (error.status === 409 || error.status === 404)
  ) {
    return error.problem?.type ===
      "urn:blockout:problem:announcement-schedule-conflict"
      ? "Ces dates chevauchent une autre annonce."
      : "La diffusion a changé. Actualisez les données.";
  }
}
