import { appearanceColors, tokens } from "@/shared/theme/tokens";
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

it.each(["light", "dark"] as const)(
  "keeps the division wash continuous after the first calendar cell in %s mode",
  (scheme) => {
    // Given
    const { card } = appearanceColors[scheme];
    const division = "#345678";

    // When
    const first = card.pool(division, true, false);
    const middle = card.pool(division, false, false);
    const last = card.pool(division, false, true);

    // Then
    expect(last).toEqual(middle);
    expect(first.boxShadow).toBe(middle.boxShadow);
    expect(first.backgroundImage).not.toEqual(middle.backgroundImage);
    expect(first.backgroundImage).toContain(division);
    expect(card.pool(division, true, true).backgroundImage).not.toEqual(
      card.identity(division).backgroundImage,
    );
    expect(card.pool(undefined, true, true).backgroundImage).toBeDefined();
    expect(card.pool(undefined, true, true).backgroundImage).not.toEqual(
      card.match.backgroundImage,
    );
    expect(card.heading(undefined)).toBeUndefined();
  },
);
it.each(["light", "dark"] as const)(
  "frames the outer card and leaves embedded matches flat in %s mode",
  (scheme) => {
    const { card } = appearanceColors[scheme];

    expect(card.raised.borderWidth).toBe(tokens.border.thin);
    expect(card.raised.borderColor).not.toBe("transparent");
    expect(card.match).not.toHaveProperty("borderWidth");
    expect(card.match).not.toHaveProperty("boxShadow");
  },
);
