import type { PoolSummaryResponse } from "../../../../.generated/schemas/index.zod";

/** Preserve a phase already printed in the published name. */
function additionalPhase({ pool, phaseName }: PoolSummaryResponse) {
  return phaseName && !pool.name.endsWith(phaseName) ? phaseName : undefined;
}

export function poolLabel(pool: PoolSummaryResponse): string {
  return [pool.pool.name, additionalPhase(pool)].filter(Boolean).join(" - ");
}

export function poolSubtitle(pool: PoolSummaryResponse): string {
  return [pool.competitionName, additionalPhase(pool)]
    .filter(Boolean)
    .join(" - ");
}
