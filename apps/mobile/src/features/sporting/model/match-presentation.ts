import type { MatchSummaryResponse } from "../../../../.generated/schemas/index.zod";

/** Maps accepted result precision to the existing body statuses without inferring a live state. */
export function matchStatusLabel(match: MatchSummaryResponse): string {
  if (match.result?.state === "final") {
    return "Terminé";
  }
  if (match.result?.state === "provisional") {
    return "Score provisoire";
  }
  if (match.result?.state === "unconfirmed") {
    return "Résultat non confirmé";
  }
  return match.category === "completed" ? "Résultat indisponible" : "À venir";
}

/** A single published total still identifies its side. Leave both absent for notation-only results. */
export function matchScoreLabel(result: MatchSummaryResponse["result"]) {
  const { homeSets, awaySets } = result ?? {};
  if (homeSets !== undefined || awaySets !== undefined) {
    return `${homeSets ?? "indisponible"} à ${awaySets ?? "indisponible"}`;
  }
}
