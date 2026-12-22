import {
  sportingEntityRowKey,
  sportingPoolRowData,
  sportingTeamRowData,
  type SportingEntityRowData,
} from "@/features/sporting/entity-row-data";
import { uniquePageRows } from "@/shared/query/infinite-pages";
import type { DiscoveryPage } from "../api/discovery-queries";

function searchResults(page: DiscoveryPage): SportingEntityRowData[] {
  switch (page.resource) {
    case "club":
      return page.response.clubs.map(({ club, city }) => ({
        kind: "club",
        identity: club,
        city,
      }));
    case "team":
      return page.response.teams.map((summary) =>
        sportingTeamRowData(summary, summary.season.label),
      );
    case "pool":
      return page.response.pools.map((summary) =>
        sportingPoolRowData(summary, summary.season.label),
      );
  }
}

/**
 * A repeated UUID keeps its first position and latest accepted summary, including intentional absence.
 * UUID casing is immaterial; equal names never merge distinct identities. This is a render-time projection.
 */
export function uniqueSearchResults(
  pages: readonly DiscoveryPage[] | undefined,
) {
  return uniquePageRows(
    (pages ?? []).flatMap(searchResults),
    sportingEntityRowKey,
  );
}
