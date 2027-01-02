import { useConsultationQueries } from "./api/use-consultation-queries";

/** Invalidates the addressed public detail after a known missing follow target; no projection graph is edited. */
export function useSportingTargetAvailability() {
  return useConsultationQueries().rejectTarget;
}
