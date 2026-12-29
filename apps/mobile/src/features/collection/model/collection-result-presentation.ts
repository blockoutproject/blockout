import type {
  CollectionOutcomeEnum,
  CollectionResultPageResponse,
  CollectionResultResponse,
  CollectionStageEnum,
} from "../../../../.generated/schemas/index.zod";

import type { StatusBadgeTone } from "@/shared/components/status-badge";
import { uniquePageRows } from "@/shared/query/infinite-pages";

export const outcomeLabels: Record<CollectionOutcomeEnum, string> = {
  success: "Réussie",
  partial: "Partielle",
  failed: "Échouée",
  unconfirmed: "Non confirmée",
};

export const stageLabels: Record<CollectionStageEnum, string> = {
  discovery: "Découverte",
  calendar: "Calendrier",
  details: "Détails",
  standings: "Classement",
  logo: "Logo",
  "club-sheet": "Fiche club",
  geocoding: "Géocodage",
};

const reasonLabels = new Map([
  [
    "urn:blockout:acquisition:ffvb-unsupported-calendar-format",
    "Format FFVolley non pris en charge",
  ],
]);

const outcomeTones = {
  success: "success",
  partial: "warning",
  failed: "error",
  unconfirmed: "warning",
} satisfies Record<CollectionOutcomeEnum, StatusBadgeTone>;

// These fixed collector reasons also appear on results retained before this presentation.
const geocodingBadgeByReason = new Map<
  string,
  { label: string; tone: StatusBadgeTone }
>([
  ["IGN location: empty", { label: "Aucun point trouvé", tone: "neutral" }],
  ["IGN location: ambiguous", { label: "Résultats ambigus", tone: "warning" }],
  ["IGN location: located", { label: "Localisé", tone: "success" }],
]);

/** Recognized geocoding findings replace the generic success badge and its raw reason. */
export function collectionResultFeedback({
  stage,
  phase,
  outcome,
  reason,
  reasonType,
}: CollectionResultResponse) {
  if (
    stage === "geocoding" &&
    phase === "acquisition" &&
    outcome === "success" &&
    reason
  ) {
    const finding = geocodingBadgeByReason.get(reason);
    if (finding) {
      return { ...finding, reason: undefined };
    }
  }
  return {
    label: outcomeLabels[outcome],
    tone: outcomeTones[outcome],
    reason: (reasonType && reasonLabels.get(reasonType)) || reason,
  };
}

/** A control's current result keeps the same identity across successive observations. */
export function collectionResultKey(result: CollectionResultResponse) {
  return `${result.scopeId}/${result.stage}/${result.phase}`;
}

/** Offset pages can overlap when a result moves. Keep its first position and latest admitted representation. */
export function collectionResultRows(
  pages: readonly CollectionResultPageResponse[] | undefined,
) {
  return uniquePageRows(
    pages?.flatMap(({ items }) => items) ?? [],
    collectionResultKey,
  );
}
