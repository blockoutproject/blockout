import { calendarRows } from "../model/calendar-rows";
import { simultaneousMatchDay } from "../test-support/consultation-data";

it("keeps server day order, tied and untimed matches and each pool's date-local reveal key", () => {
  // Given
  const day = simultaneousMatchDay("completed");
  const [group] = day.pools;
  const [first, second] = group.matches;
  const untimed = {
    ...first,
    id: "00000000-0000-4000-8000-000000000005",
    schedule: { ...first.schedule, instant: undefined },
  };
  group.matches.push(untimed);
  const poolId = "00000000-0000-4000-8000-bcdefabcdefa";
  const otherPoolMatch = {
    ...first,
    id: "00000000-0000-4000-8000-000000000006",
    pool: { ...first.pool, pool: { ...first.pool.pool, id: poolId } },
  };
  day.pools.push({ poolId, matches: [otherPoolMatch] });
  const earlier = {
    ...untimed,
    id: "00000000-0000-4000-8000-000000000007",
    schedule: { ...untimed.schedule, localDate: "2026-10-15" },
  };

  // When
  const rows = calendarRows([
    day,
    {
      date: earlier.schedule.localDate,
      pools: [{ poolId: group.poolId, matches: [earlier] }],
    },
  ]);

  // Then
  expect(
    rows.map((row) => (row.kind === "date" ? row.date : row.match.id)),
  ).toEqual([
    day.date,
    first.id,
    second.id,
    untimed.id,
    otherPoolMatch.id,
    earlier.schedule.localDate,
    earlier.id,
  ]);
  const matches = rows.filter((row) => row.kind === "match");
  expect(matches.map((row) => [row.first, row.last])).toEqual([
    [true, false],
    [false, false],
    [false, true],
    [true, true],
    [true, true],
  ]);
  const cardKeys = matches.map((row) => row.groupKey);
  expect(cardKeys[0]).toBe(cardKeys[1]);
  expect(cardKeys[1]).toBe(cardKeys[2]);
  expect(new Set(cardKeys).size).toBe(3);
  expect(
    rows
      .filter((row) => row.kind === "date")
      .map((row) => [row.date, row.groupKey]),
  ).toEqual([
    [day.date, cardKeys[0]],
    [earlier.schedule.localDate, cardKeys[4]],
  ]);
  expect(new Set(rows.map((row) => row.key)).size).toBe(rows.length);
});
