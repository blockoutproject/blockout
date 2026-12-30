import type {
  MatchDayResponse,
  MatchSummaryResponse,
} from "../../../../.generated/schemas/index.zod";

/** Native list cells preserve server grouping while each encounter remains independently virtualized. */
export type CalendarRow =
  | { kind: "date"; key: string; date: string; groupKey: string }
  | {
      kind: "match";
      key: string;
      /** The date-local card may span several independently recycled match cells. */
      groupKey: string;
      match: MatchSummaryResponse;
      first: boolean;
      last: boolean;
    };

/** Preserve the received order and reveal each sticky date with its first pool. */
export function calendarRows(days: readonly MatchDayResponse[]): CalendarRow[] {
  const rows: CalendarRow[] = [];
  for (const day of days) {
    day.pools.forEach((group, poolIndex) => {
      const groupKey = `${day.date}:${group.poolId.toLowerCase()}`;
      if (poolIndex === 0) {
        rows.push({
          kind: "date",
          key: `date:${day.date}`,
          date: day.date,
          groupKey,
        });
      }
      group.matches.forEach((match, index) => {
        rows.push({
          kind: "match",
          key: `match:${match.id}`,
          groupKey,
          match,
          first: index === 0,
          last: index === group.matches.length - 1,
        });
      });
    });
  }
  return rows;
}
