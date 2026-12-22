import type {
  PoolSummaryResponse,
  SportingClassificationResponse,
  SportingIdentityResponse,
  TeamSummaryResponse,
} from "../../../.generated/schemas/index.zod";

/** The list supplies a season label only when the visible context needs it. */
export interface SportingEntityRowData {
  kind: "club" | "team" | "pool";
  identity: SportingIdentityResponse;
  city?: string;
  classification?: SportingClassificationResponse;
  seasonLabel?: string;
}

export function sportingTeamRowData(
  { team, classification }: TeamSummaryResponse,
  seasonLabel?: string,
): SportingEntityRowData {
  return { kind: "team", identity: team, classification, seasonLabel };
}

export function sportingPoolRowData(
  { pool, classification }: PoolSummaryResponse,
  seasonLabel?: string,
): SportingEntityRowData {
  return { kind: "pool", identity: pool, classification, seasonLabel };
}

/** UUID casing is immaterial to list position or deduplication. */
export function sportingEntityRowKey(item: SportingEntityRowData) {
  return item.identity.id.toLowerCase();
}
