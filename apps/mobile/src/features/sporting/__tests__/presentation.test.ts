import { appearanceColors } from "@/shared/theme/tokens";
import { calendarPoolSurface } from "../components/calendar-styles";
import { divisionGradient, divisionTextColor } from "../presentation";
import { poolLabel } from "../model/resource-sections";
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

it.each(["light", "dark"] as const)(
  "continues the division wash across virtual calendar rows in %s mode",
  (scheme) => {
    // Given
    const colors = appearanceColors[scheme];
    const division = "#345678";

    // When
    const heading = calendarPoolSurface(colors, division, true);
    const next = calendarPoolSurface(colors, division, false);
    const neutral = calendarPoolSurface(colors, undefined, true);

    // Then
    const tint = `${division}${colors.calendarPoolSurfaceAlpha}`;
    expect(heading.backgroundImage).toContain(
      `${division}${colors.calendarPoolHeaderAlpha}`,
    );
    expect(heading.backgroundImage).toContain(tint);
    expect(next.backgroundImage).toBe(`linear-gradient(${tint}, ${tint} 60%)`);
    expect(next.borderColor).toBe(heading.borderColor);
    expect(neutral.backgroundImage).toBeUndefined();
    expect(neutral.borderColor).toBe(colors.border);
  },
);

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
