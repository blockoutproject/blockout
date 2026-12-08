import type { PoolStandingsResponse } from "../../../../.generated/schemas/index.zod";
import { standingPointsColumn } from "./standing-columns";

/** Exact published display values; only a complete coherent numeric record supplies bar weights. */
export interface PublishedMapRecord {
  rank: number;
  points?: string;
  matches?: {
    played?: string;
    won?: string;
    lost?: string;
    proportion?: { won: number; lost: number };
  };
}

/**
 * The display rank follows the full published sequence. One exact team row owns the optional points
 * and match record, with no name matching, reordering or substitution of missing values.
 */
export function publishedMapRecord(
  table: PoolStandingsResponse | undefined,
  teamId: string,
): PublishedMapRecord | undefined {
  if (table?.availability !== "available") {
    return undefined;
  }
  const rowIndex = table.rows.findIndex((row) => row.team?.id === teamId);
  if (
    rowIndex < 0 ||
    table.rows.some((row, index) => index > rowIndex && row.team?.id === teamId)
  ) {
    return undefined;
  }
  const { statistics } = table.rows[rowIndex];

  function publishedValue(column: string | undefined) {
    const value = column ? statistics[column] : undefined;
    return value?.trim() ? value : undefined;
  }

  const standing = {
    rank: rowIndex + 1,
    points: publishedValue(standingPointsColumn(table.columns)),
  };
  const families = [
    ["Jou.", "Gag.", "Per."],
    ["Matchs / Joués", "Matchs / Gagnés", "Matchs / Perdus"],
  ].filter((columns) =>
    columns.some((column) => table.columns.includes(column)),
  );
  if (families.length !== 1) {
    return standing;
  }
  const values = families[0].map((column) =>
    table.columns.includes(column) ? publishedValue(column) : undefined,
  );
  const [played, won, lost] = values;
  const [matches, wins, losses] = values.map((value) =>
    /^\d+$/.test(value ?? "") ? Number(value) : Number.NaN,
  );
  const proportion =
    [matches, wins, losses].every(Number.isSafeInteger) &&
    matches > 0 &&
    wins + losses === matches
      ? { won: wins, lost: losses }
      : undefined;
  return { ...standing, matches: { played, won, lost, proportion } };
}
