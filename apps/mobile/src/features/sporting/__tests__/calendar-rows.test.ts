import type { MatchDayResponse } from "../../../../.generated/schemas/index.zod";
import { calendarRows } from "../model/calendar-rows";
import { matchDetail, sportingId } from "../test-support/consultation-data";

it("keeps encounters addressable and joins each date-local pool card under its sticky date", () => {
  // Given
  const first = matchDetail().match;
  const second = { ...first, id: "00000000-0000-4000-8000-000000000002" };
  const third = { ...first, id: "00000000-0000-4000-8000-000000000003" };
  const otherPoolId = "00000000-0000-4000-8000-000000000005";
  const otherPoolMatch = {
    ...first,
    id: "00000000-0000-4000-8000-000000000006",
    pool: { ...first.pool, pool: { ...first.pool.pool, id: otherPoolId } },
  };
  const nextDayMatch = { ...first, id: "00000000-0000-4000-8000-000000000004" };
  const days: MatchDayResponse[] = [
    {
      date: "2026-10-26",
      pools: [
        { poolId: sportingId, matches: [first, second, third] },
        { poolId: otherPoolId, matches: [otherPoolMatch] },
      ],
    },
    {
      date: "2026-10-27",
      pools: [{ poolId: sportingId, matches: [nextDayMatch] }],
    },
  ];

  // When
  const rows = calendarRows(days, false);
  const stackedRows = calendarRows(days, true);

  // Then
  expect(rows.map((row) => row.kind)).toEqual([
    "date",
    "match",
    "space",
    "match",
    "space",
    "match",
    "space",
    "match",
    "date",
    "match",
  ]);
  expect(
    rows.filter((row) => row.kind === "match").map((row) => row.match.id),
  ).toEqual([
    first.id,
    second.id,
    third.id,
    otherPoolMatch.id,
    nextDayMatch.id,
  ]);
  expect(
    rows
      .filter((row) => row.kind === "match")
      .map((row) => [row.first, row.last]),
  ).toEqual([
    [true, false],
    [false, false],
    [false, true],
    [true, true],
    [true, true],
  ]);
  const cardKeys = rows
    .filter((row) => row.kind === "match")
    .map((row) => row.groupKey);
  expect(cardKeys[0]).toBe(cardKeys[1]);
  expect(cardKeys[1]).toBe(cardKeys[2]);
  expect(new Set(cardKeys).size).toBe(3);
  expect(
    rows
      .filter((row) => row.kind === "date")
      .map((row) => [row.date, row.groupKey]),
  ).toEqual([
    ["2026-10-26", cardKeys[0]],
    ["2026-10-27", cardKeys[4]],
  ]);
  expect(new Set(rows.map((row) => row.key)).size).toBe(rows.length);
  expect(stackedRows).toEqual(rows.filter((row) => row.kind !== "space"));
});
