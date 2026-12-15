import { StyleSheet } from "react-native";
import { appearanceColors, tokens } from "@/shared/theme/tokens";
import {
  calendarPoolSurface,
  calendarStyles,
} from "../components/calendar-styles";
import {
  divisionGradient,
  divisionTextColor,
  sportingCardStyle,
} from "../presentation";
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
    const colors = appearanceColors[scheme];
    const division = "#345678";
    const tint = `${division}${colors.calendarPoolSurfaceAlpha}`;
    const heading = calendarPoolSurface(colors, division, true);
    const next = calendarPoolSurface(colors, division, false);

    expect(heading.backgroundImage).toContain(
      `${division}${colors.calendarPoolHeaderAlpha}`,
    );
    expect(heading.backgroundImage).toContain(tint);
    expect(next.backgroundImage).toBe(`linear-gradient(${tint}, ${tint} 60%)`);
    expect(next.borderColor).toBe(heading.borderColor);
    expect(next.borderColor).toBe(`${division}${colors.contextBorderAlpha}`);
    expect(calendarPoolSurface(colors, undefined, true)).toEqual({
      backgroundColor: colors.surface,
      borderColor: colors.border,
      boxShadow: colors.cardShadow,
    });
  },
);

it("keeps card content at full opacity during a press", () => {
  const colors = appearanceColors.dark;
  const style = sportingCardStyle(colors, { backgroundColor: colors.surface });
  expect(StyleSheet.flatten(style({ pressed: true }))).toEqual({
    backgroundColor: colors.surfacePressed,
  });
  expect(StyleSheet.flatten(style({ pressed: false }))).toEqual({
    backgroundColor: colors.surface,
  });
});

it("uses the shared card inset and one list gap across two fixture cells", () => {
  expect(calendarStyles.poolHeading.paddingHorizontal).toBe(
    tokens.layout.surface.inset,
  );
  expect(calendarStyles.matchInset.paddingHorizontal).toBe(
    tokens.layout.surface.inset,
  );
  expect(2 * calendarStyles.matchInset.paddingVertical).toBe(
    tokens.layout.list.gap,
  );
});

it("preserves the authored palette while dropping an unreadable text gradient", () => {
  const division = {
    color: "#0080C0",
    gradient: ["#0080C0", "#A060A0", "#A060A0"],
  };
  const ink = divisionTextColor(division.color);

  // The endpoints support black separately. The full transition is not guaranteed.
  expect(divisionGradient(division, ink)).toBeUndefined();
  expect(divisionGradient(division)).toContain(division.gradient.join(", "));
});

it("checks automatic ribbon shading against the primary ink", () => {
  const division = { color: "#777777", gradient: null };
  expect(
    divisionGradient(division, divisionTextColor(division.color)),
  ).toBeUndefined();
});

it("preserves a readable authored gradient under white text", () => {
  const division = {
    color: "#9C1A7D",
    gradient: ["#9C1A7D", "#80166F", "#600E59"],
  };
  expect(divisionGradient(division, divisionTextColor(division.color))).toBe(
    divisionGradient(division),
  );
});
