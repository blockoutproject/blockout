import { divisionGradient, divisionTextColor } from "../presentation";
import { poolLabel, poolSubtitle } from "../model/resource-sections";
import { matchDetail } from "../test-support/consultation-data";

it.each([
  ["Poule A", undefined, "Poule A"],
  ["Poule A", "Phase finale", "Poule A - Phase finale"],
  [
    "Poule A \u00B7 Phase finale",
    "Phase finale",
    "Poule A \u00B7 Phase finale",
  ],
  ["Poule A - Phase finale", "Phase finale", "Poule A - Phase finale"],
])("labels %s with known phase %s once", (name, phaseName, expected) => {
  // Given
  const pool = {
    ...matchDetail().match.pool,
    pool: { id: matchDetail().match.pool.pool.id, name },
    phaseName,
  };

  // When
  const label = poolLabel(pool);

  // Then
  expect(label).toBe(expected);
});

it("keeps the competition without repeating a phase already in the pool title", () => {
  // Given
  const pool = matchDetail().match.pool;
  pool.pool.name = "Poule A · Phase finale";
  pool.competitionName = "Championnat";
  pool.phaseName = "Phase finale";

  // When
  const subtitle = poolSubtitle(pool);

  // Then
  expect(subtitle).toBe("Championnat");
});

it("preserves the authored palette while dropping an unreadable text gradient", () => {
  // Given
  const division = {
    color: "#0080C0",
    gradient: ["#0080C0", "#A060A0", "#A060A0"],
  };
  const ink = divisionTextColor(division.color);

  // When
  const ribbon = divisionGradient(division, ink);
  const sample = divisionGradient(division);

  // Then
  expect(ribbon).toBeUndefined();
  expect(sample).toContain(division.gradient.join(", "));
});

it("checks automatic ribbon shading against the primary ink", () => {
  // Given
  const division = { color: "#777777", gradient: null };

  // When
  const ribbon = divisionGradient(division, divisionTextColor(division.color));

  // Then
  expect(ribbon).toBeUndefined();
});

it("preserves a readable authored gradient under white text", () => {
  // Given
  const division = {
    color: "#9C1A7D",
    gradient: ["#9C1A7D", "#80166F", "#600E59"],
  };

  // When
  const ribbon = divisionGradient(division, divisionTextColor(division.color));

  // Then
  expect(ribbon).toBe(divisionGradient(division));
});
