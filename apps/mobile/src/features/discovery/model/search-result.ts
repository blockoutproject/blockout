import {
  sportingEntityCardKey,
  sportingPoolCardData,
  sportingTeamCardData,
  type SportingEntityCardData,
} from "@/features/sporting/entity-card-data";
import { uniquePageRows } from "@/shared/query/infinite-pages";
import type { DiscoveryPage } from "../api/discovery-queries";

function searchResults(page: DiscoveryPage): SportingEntityCardData[] {
  switch (page.resource) {
    case "club":
      return page.response.clubs.map(({ club, city }) => ({
        kind: "club",
        identity: club,
        city,
      }));
    case "team":
      return page.response.teams.map(sportingTeamCardData);
    case "pool":
      return page.response.pools.map(sportingPoolCardData);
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
    sportingEntityCardKey,
  );
}
