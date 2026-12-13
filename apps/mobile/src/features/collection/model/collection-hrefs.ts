import type {
  CollectionProviderEnum,
  CollectionResultSourceResponse,
} from "../../../../.generated/schemas/index.zod";
import type { CollectionResultCriteria } from "../api/collection-queries";
import type { ClubCollectionFamily } from "./collection-club-family";
import type { BilanSearchCriteria } from "./collection-route-params";
import type { SourceFilters } from "./source-catalogue";

type SourceAttribution = Pick<
  CollectionResultSourceResponse,
  "id" | "packId" | "poolId" | "phaseReference"
>;

/** An empty value removes a retained criterion on both setParams and dismissTo. */
export function sourceFilterParams({ status, scope }: SourceFilters) {
  return { status: status ?? "", scope: scope ?? "" };
}

export function collectionProviderHref(
  seasonId: string,
  provider: CollectionProviderEnum,
  sourceFilters?: SourceFilters,
) {
  return {
    pathname: "/collection/[seasonId]/controls/[provider]" as const,
    params: {
      seasonId,
      provider,
      ...(sourceFilters && {
        tab: "sources",
        ...sourceFilterParams(sourceFilters),
      }),
    },
  };
}

export function collectionBilanParams(criteria: CollectionResultCriteria) {
  return {
    ...bilanSearchParams(criteria),
    sourceId: criteria.sourceId ?? "",
    stage: criteria.stage ?? "",
  };
}

export function collectionBilanHref(
  seasonId: string,
  provider: CollectionProviderEnum,
  criteria?: CollectionResultCriteria,
) {
  return {
    pathname: "/collection/[seasonId]/controls/[provider]/bilan" as const,
    params: {
      seasonId,
      provider,
      ...(criteria && collectionBilanParams(criteria)),
    },
  };
}

export function collectionClubBilanHref(
  family: ClubCollectionFamily,
  criteria?: BilanSearchCriteria,
) {
  return {
    pathname: "/collection/clubs/[family]/bilan" as const,
    params: { family, ...(criteria && bilanSearchParams(criteria)) },
  };
}

/** DismissTo updates the retained Bilan. Empty values clear its criteria. */
function bilanSearchParams({ query, status }: BilanSearchCriteria) {
  return { query: query ?? "", status: status ?? "" };
}

/** A source route carries only the established binding and its optional catalogue focus. */
export function collectionSourceHref(
  seasonId: string,
  source: SourceAttribution,
) {
  const { id: sourceId, packId, poolId, phaseReference } = source;
  return {
    pathname: "/collection/[seasonId]/sources/[sourceId]" as const,
    params: {
      seasonId,
      sourceId,
      ...(packId ? { packId } : {}),
      ...(poolId ? { poolId } : {}),
      ...(phaseReference ? { phaseReference } : {}),
    },
  };
}
