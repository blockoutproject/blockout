const matchLabels = ["J", "G", "P"];
const visibleLabels = ["Pts", ...matchLabels];
const matchColumnFamilies: [played: string, won: string, lost: string][] = [
  ["Jou.", "Gag.", "Per."],
  ["Matchs / Joués", "Matchs / Gagnés", "Matchs / Perdus"],
];

/** Projects published points and match-count aliases to their compact presentation labels. */
export function standingColumnLabel(column: string): string {
  if (column === "Points") {
    return "Pts";
  }
  for (const family of matchColumnFamilies) {
    const index = family.indexOf(column);
    if (index >= 0) {
      return matchLabels[index];
    }
  }
  return column;
}

/** The map needs one unambiguous family in played, won, lost order, even for partial rows. */
export function standingMatchColumns(columns: readonly string[]) {
  const families = matchColumnFamilies.filter((family) =>
    family.some((column) => columns.includes(column)),
  );
  if (families.length !== 1) {
    return undefined;
  }
  return families[0].map((column) =>
    columns.includes(column) ? column : undefined,
  );
}

/** Only an explicitly published points column occupies the points rail, independently of source order. */
export function standingPointsColumn(
  columns: readonly string[],
): string | undefined {
  return columns.find((column) => standingColumnLabel(column) === "Pts");
}

/** Selects display columns only; original column keys, values and query data remain untouched. */
export function standingVisibleColumns(columns: readonly string[]): string[] {
  return columns.filter((column) =>
    visibleLabels.includes(standingColumnLabel(column)),
  );
}
