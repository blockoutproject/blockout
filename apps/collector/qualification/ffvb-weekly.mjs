import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const score =
  /^(?:(?:0|[1-9]\d*)\/(?:0|[1-9]\d*)|[FP](?:\/[1-3FP])?|[1-3]\/[FP])$/;

function checkRead({ at, requests, scores }, matches) {
  assert(Number.isFinite(at) && at >= 0);
  assert(Number.isSafeInteger(requests) && requests >= 0);
  assert(Array.isArray(scores) && scores.length === matches);
  for (const value of scores) {
    assert(typeof value === "string");
    assert(requests > 0 || value === "unknown");
    assert(
      ["pending", "absent", "unknown"].includes(value) || score.test(value),
    );
  }
}

function coverage() {
  return {
    rounds: 0,
    weeklyAbsent: 0,
    weeklyUnknown: 0,
    calendarAbsent: 0,
    calendarUnknown: 0,
    bothPresent: 0,
    calendarResults: 0,
    sameResult: 0,
    differentResult: 0,
    weeklyPending: 0,
    calendarPending: 0,
  };
}

function timing() {
  return {
    changes: 0,
    unpaired: 0,
    earlier: 0,
    later: 0,
    overlapping: 0,
    minLagSeconds: null,
    maxLagSeconds: null,
  };
}

function observe(source, value, at) {
  if (value === "unknown" || value === "absent") return false;
  if (source.value !== value) {
    if (source.value !== undefined) source.changes++;
    source.previousAt = source.at;
    source.firstAt = at;
    source.value = value;
  }
  source.at = at;
  return true;
}

function recordLag(timing, weekly, calendar) {
  // Each transition lies between its last different read and its first new read.
  const lower = weekly.previousAt - calendar.firstAt;
  const upper = weekly.firstAt - calendar.previousAt;
  timing.unpaired--;
  timing.minLagSeconds = Math.min(timing.minLagSeconds ?? lower, lower);
  timing.maxLagSeconds = Math.max(timing.maxLagSeconds ?? upper, upper);
  if (lower > 0) timing.later++;
  else if (upper < 0) timing.earlier++;
  else timing.overlapping++;
}

function countCoverage(counts, weekly, calendar, bothPresent) {
  if (weekly === "absent") counts.weeklyAbsent++;
  if (weekly === "unknown") counts.weeklyUnknown++;
  if (calendar === "absent") counts.calendarAbsent++;
  if (calendar === "unknown") counts.calendarUnknown++;
  if (score.test(calendar)) counts.calendarResults++;
  if (!bothPresent) return;
  counts.bothPresent++;
  if (weekly === calendar) {
    if (weekly !== "pending") counts.sameResult++;
  } else if (weekly === "pending") counts.weeklyPending++;
  else if (calendar === "pending") counts.calendarPending++;
  else counts.differentResult++;
}

function compareMatch(report, counts, match, { weekly, calendar }, index) {
  const programmeResult = weekly.scores[index];
  const calendarResult = calendar.scores[index];

  const previous = match.calendar.value;
  const hasWeekly = observe(match.weekly, programmeResult, weekly.at);
  const hasCalendar = observe(match.calendar, calendarResult, calendar.at);
  countCoverage(
    counts,
    programmeResult,
    calendarResult,
    hasWeekly && hasCalendar,
  );

  if (hasCalendar && previous !== undefined && calendarResult !== previous) {
    if (calendarResult === "pending") report.calendarWithdrawals++;
    else {
      const timing =
        previous === "pending" ? report.appearances : report.corrections;
      timing.changes++;
      timing.unpaired++;
    }
  }

  if (!hasWeekly || !hasCalendar || programmeResult !== calendarResult) return;
  // A repeated score after an unseen correction must not reuse an old transition.
  if (
    calendarResult !== "pending" &&
    match.baseline &&
    match.weekly.changes === 1 &&
    match.calendar.changes === 1
  ) {
    const timing =
      match.baseline === "pending" ? report.appearances : report.corrections;
    recordLag(timing, match.weekly, match.calendar);
  }
  match.baseline = calendarResult;
  match.weekly.changes = match.calendar.changes = 0;
}

function compare({ budget, rounds }) {
  assert(Number.isSafeInteger(budget) && budget > 0);
  assert(Array.isArray(rounds) && rounds.length > 0);
  assert(Array.isArray(rounds[0].weekly.scores));
  const matches = rounds[0].weekly.scores.length;
  assert(matches > 0);
  const cost = { budget, weekly: 0, calendar: 0 };
  const report = {
    matches,
    weekChanges: 0,
    maxPairGapSeconds: null,
    repeatedOrder: 0,
    weeklyFirst: coverage(),
    calendarFirst: coverage(),
    appearances: timing(),
    corrections: timing(),
    calendarWithdrawals: 0,
    cost,
  };
  const roster = Array.from({ length: matches }, () => ({
    weekly: { changes: 0 },
    calendar: { changes: 0 },
  }));
  let previousWeek, previousOrder;
  let lastRead = -1;
  for (const round of rounds) {
    const { week, weekly, calendar } = round;
    assert(
      typeof week === "string" &&
        /^\d{4}-W(?:0[1-9]|[1-4]\d|5[0-3])$/.test(week),
    );
    checkRead(weekly, matches);
    checkRead(calendar, matches);
    const weeklyFirst = weekly.at < calendar.at;
    assert((weeklyFirst ? weekly : calendar).requests > 0);
    assert(
      weekly.at !== calendar.at && Math.min(weekly.at, calendar.at) > lastRead,
    );
    lastRead = Math.max(weekly.at, calendar.at);
    cost.weekly += weekly.requests;
    cost.calendar += calendar.requests;
    if (previousWeek && week !== previousWeek) {
      report.weekChanges++;
      for (const match of roster) match.baseline = undefined;
    }
    previousWeek = week;
    const order = weeklyFirst ? report.weeklyFirst : report.calendarFirst;
    if (order === previousOrder) report.repeatedOrder++;
    previousOrder = order;
    order.rounds++;
    if (weekly.requests && calendar.requests) {
      report.maxPairGapSeconds = Math.max(
        report.maxPairGapSeconds ?? 0,
        Math.abs(weekly.at - calendar.at),
      );
    } else {
      assert(round === rounds.at(-1));
    }
    roster.forEach((match, index) =>
      compareMatch(report, order, match, round, index),
    );
  }
  cost.total = cost.weekly + cost.calendar;
  assert(Number.isSafeInteger(cost.total));
  cost.overBudget = cost.total > budget;
  return report;
}

try {
  const report = compare(JSON.parse(readFileSync(0, "utf8")));
  console.log(JSON.stringify(report, null, 2));
  if (report.repeatedOrder || report.cost.overBudget) process.exitCode = 2;
} catch {
  // Never echo private input or parser diagnostics.
  console.error("Invalid FFVB comparison sample.");
  process.exitCode = 1;
}
