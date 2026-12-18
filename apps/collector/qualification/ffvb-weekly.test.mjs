import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

const script = fileURLToPath(new URL("ffvb-weekly.mjs", import.meta.url));

function run(input) {
  return spawnSync(process.execPath, [script], {
    input: JSON.stringify(input),
    encoding: "utf8",
    env: {},
  });
}

function compare(rounds, budget = 30, expectedStatus = 0) {
  const result = run({ budget, rounds });
  assert.equal(result.status, expectedStatus, result.stderr);
  return JSON.parse(result.stdout);
}

function pair(index, weekly, calendar, week = "2026-W51") {
  return {
    week,
    weekly: { at: 10 * index + (index % 2), requests: 1, scores: weekly },
    calendar: {
      at: 10 * index + 1 - (index % 2),
      requests: 2,
      scores: calendar,
    },
  };
}

test("times a first result and a late correction once each from the last different reads", () => {
  const report = compare([
    pair(0, ["pending"], ["pending"]),
    pair(1, ["3/1"], ["3/1"]),
    pair(2, ["3/1"], ["3/1"]),
    pair(3, ["3/1"], ["3/2"]),
    pair(4, ["3/2"], ["3/2"]),
    pair(5, ["3/2"], ["3/2"]),
  ]);

  assert.deepEqual(report.appearances, {
    changes: 1,
    unpaired: 0,
    earlier: 0,
    later: 0,
    overlapping: 1,
    minLagSeconds: -10,
    maxLagSeconds: 10,
  });
  assert.deepEqual(report.corrections, {
    changes: 1,
    unpaired: 0,
    earlier: 0,
    later: 1,
    overlapping: 0,
    minLagSeconds: 1,
    maxLagSeconds: 19,
  });
  assert.equal(report.calendarFirst.differentResult, 1);
  assert.equal(report.weeklyFirst.sameResult, 2);
  assert.equal(report.maxPairGapSeconds, 1);
});

test("separates weekly leads from unresolved results and counts every known slot by order", () => {
  const report = compare([
    pair(0, ["pending", "pending"], ["pending", "pending"]),
    pair(1, ["F/P", "absent"], ["pending", "3/2"]),
    pair(2, ["F/P", "unknown"], ["pending", "unknown"]),
    pair(3, ["F/P", "pending"], ["F/P", "3/2"]),
  ]);

  assert.equal(report.matches, 2);
  assert.equal(report.calendarFirst.rounds, 2);
  assert.equal(report.calendarFirst.weeklyAbsent, 1);
  assert.equal(report.calendarFirst.calendarResults, 3);
  assert.equal(report.calendarFirst.weeklyPending, 1);
  assert.equal(report.calendarFirst.calendarPending, 1);
  assert.equal(report.calendarFirst.bothPresent, 3);
  assert.equal(report.weeklyFirst.calendarUnknown, 1);
  assert.equal(report.weeklyFirst.weeklyUnknown, 1);
  assert.equal(report.appearances.changes, 2);
  assert.equal(report.appearances.unpaired, 1);
  assert.equal(report.appearances.earlier, 1);
  assert.equal(report.appearances.minLagSeconds, -30);
  assert.equal(report.appearances.maxLagSeconds, -10);
});

test("gaps widen the interval and a correction spanning two weeks stays unpaired", () => {
  const report = compare([
    pair(0, ["pending"], ["pending"]),
    pair(1, ["absent"], ["3/1"]),
    pair(2, ["unknown"], ["absent"]),
    pair(3, ["3/1"], ["3/1"]),
    pair(4, ["3/2"], ["3/2"], "2026-W52"),
  ]);

  assert.equal(report.weekChanges, 1);
  assert.equal(report.appearances.changes, 1);
  assert.equal(report.appearances.minLagSeconds, -10);
  assert.equal(report.appearances.maxLagSeconds, 30);
  assert.equal(report.corrections.changes, 1);
  assert.equal(report.corrections.unpaired, 1);
  assert.equal(report.corrections.minLagSeconds, null);
  assert.equal(report.weeklyFirst.calendarAbsent, 1);
});

test("returning to the original score cannot pair a correction the programme missed", () => {
  const report = compare([
    pair(0, ["3/1"], ["3/1"]),
    pair(1, ["3/1"], ["3/2"]),
    pair(2, ["3/1"], ["3/1"]),
    pair(3, ["3/1"], ["pending"]),
  ]);

  assert.equal(report.corrections.changes, 2);
  assert.equal(report.corrections.unpaired, 2);
  assert.equal(report.corrections.maxLagSeconds, null);
  assert.equal(report.calendarWithdrawals, 1);
  assert.equal(report.calendarFirst.calendarPending, 1);
  assert.equal(report.appearances.earlier, 0);
});

test("charges each shared calendar once for simultaneous scores and counts a retried correction", () => {
  const correction = pair(2, ["3/1", "3/2"], ["3/1", "3/2"]);
  correction.calendar.requests = 3;
  const report = compare(
    [
      pair(0, ["pending", "pending"], ["pending", "pending"]),
      pair(1, ["3/1", "3/0"], ["3/1", "3/0"]),
      correction,
    ],
    10,
  );

  assert.equal(report.appearances.changes, 2);
  assert.equal(report.corrections.changes, 1);
  assert.deepEqual(report.cost, {
    budget: 10,
    weekly: 3,
    calendar: 7,
    total: 10,
    overBudget: false,
  });
});

test("counts all requests once even on a refusal that prevents the second read", () => {
  const failed = pair(1, ["unknown", "unknown"], ["unknown", "unknown"]);
  failed.calendar.requests = 3;
  failed.weekly.requests = 0;
  failed.weekly.at = 100;
  const baseline = pair(0, ["pending", "pending"], ["pending", "pending"]);
  const report = compare([baseline, failed], 5, 2);
  assert.deepEqual(report.cost, {
    budget: 5,
    weekly: 1,
    calendar: 5,
    total: 6,
    overBudget: true,
  });
  assert.equal(report.repeatedOrder, 0);
  assert.equal(report.maxPairGapSeconds, 1);
  assert.equal(compare([failed]).maxPairGapSeconds, null);
});

test("reports repeated order independently of cost", () => {
  const report = compare(
    [pair(0, ["pending"], ["pending"]), pair(2, ["pending"], ["pending"])],
    6,
    2,
  );
  assert.equal(report.repeatedOrder, 1);
  assert.equal(report.cost.overBudget, false);
});

test("rejects malformed, unordered or misaligned samples without echoing input", () => {
  const valid = pair(0, ["pending"], ["pending"]);
  for (const rounds of [
    [],
    [valid, valid],
    [pair(0, ["03/01"], ["3/1"])],
    [pair(0, ["3/1"], ["3/01"])],
    [
      { ...valid, calendar: { at: 1, requests: 0, scores: ["unknown"] } },
      pair(1, ["3/1"], ["3/1"]),
    ],
    [pair(0, ["absent"], ["pending", "pending"])],
    [pair(0, ["sensitive-example"], ["pending"])],
    [{ ...valid, weekly: { ...valid.weekly, requests: 0 } }],
    [{ ...valid, weekly: { at: 0, requests: 0, scores: ["unknown"] } }],
    [{ ...valid, calendar: { ...valid.calendar, at: 0 } }],
  ]) {
    const result = run({ budget: 10, rounds });
    assert.equal(result.status, 1);
    assert.equal(result.stdout, "");
    assert.equal(result.stderr, "Invalid FFVB comparison sample.\n");
  }
});
