import type {
  PoolSummaryResponse,
  SportingClassificationResponse,
  SportingIdentityResponse,
  TeamSummaryResponse,
} from "../../../.generated/schemas/index.zod";

/** Each list supplies the season label only when the row needs it. */
export interface SportingRowData {
  kind: "club" | "team" | "pool";
  identity: SportingIdentityResponse;
  city?: string;
  classification?: SportingClassificationResponse;
  season?: string;
}

export function teamRow(
  { team, classification }: TeamSummaryResponse,
  season?: string,
): SportingRowData {
  return { kind: "team", identity: team, classification, season };
}

export function poolRow(
  { pool, classification }: PoolSummaryResponse,
  season?: string,
): SportingRowData {
  return { kind: "pool", identity: pool, classification, season };
}

/** UUID casing is immaterial to list position or deduplication. */
export function sportingRowKey(item: SportingRowData) {
  return item.identity.id.toLowerCase();
}
