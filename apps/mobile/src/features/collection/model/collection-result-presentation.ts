import type {
  CollectionOutcomeEnum,
  CollectionResultPageResponse,
  CollectionResultResponse,
  CollectionStageEnum,
} from "../../../../.generated/schemas/index.zod";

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

export const reasonLabels = new Map([
  [
    "urn:blockout:acquisition:ffvb-unsupported-calendar-format",
    "Format FFVolley non pris en charge",
  ],
]);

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
