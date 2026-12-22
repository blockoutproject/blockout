import { accentGradient } from "@/shared/theme/finishes";
import {
  appearanceColors,
  neutralContext,
  tokens,
} from "@/shared/theme/tokens";
import { buttonPaint, controlOpacity } from "../control-styles";

it.each(["light", "dark"] as const)(
  "reserves satin for neutral actions and preserves semantic fills in %s appearance",
  (scheme) => {
    // Given
    const colors = appearanceColors[scheme];

    // When
    const primary = buttonPaint("primary", colors);
    const apply = buttonPaint(
      "primary",
      colors,
      undefined,
      undefined,
      "search",
    );
    const inverse = buttonPaint("inverse", colors);
    const secondary = buttonPaint("secondary", colors);
    const success = buttonPaint("success", colors);
    const destructive = buttonPaint("destructive", colors);

    // Then
    expect(inverse).toEqual(primary);
    expect(apply).toEqual({
      foreground: neutralContext[scheme].onAction,
      surface: { backgroundColor: neutralContext[scheme].primary },
    });
    expect(primary.surface).toHaveProperty("backgroundImage");
    expect(secondary.surface).toHaveProperty("backgroundImage");
    expect(success.surface).toEqual({ backgroundColor: colors.successAction });
    expect(destructive.surface).toEqual({
      backgroundColor: colors.dangerAction,
    });
  },
);

it("keeps progress legible even when the owner also disables submission", () => {
  // When
  const pending = controlOpacity(true, true);
  const disabled = controlOpacity(true);

  // Then
  expect(pending).toBe(controlOpacity(false));
  expect(disabled).toBe(tokens.opacity.disabled);
});

it.each(["#00E687", "#9C1A7D", "#FAA000"])(
  "shares one vertical fade between the follow action and all indicators on %s",
  (accent) => {
    // Given
    const colors = appearanceColors.light;

    // When
    const { surface } = buttonPaint("inverse", colors, accent);
    const gradient = accentGradient(accent);

    // Then
    expect(gradient).toMatch(
      /^linear-gradient\(180deg, #[\da-f]{6}, #[\da-f]{6}\)$/i,
    );
    expect(surface).toHaveProperty("backgroundImage", gradient);
  },
);

it("uses the division gradient only for the available follow action", () => {
  // Given
  const colors = appearanceColors.light;
  const primary = "#808080";

  // When / Then
  expect(buttonPaint("inverse", colors, primary)).toEqual({
    foreground: "#000000",
    surface: {
      backgroundColor: primary,
      backgroundImage: "linear-gradient(180deg, #8a8a8a, #7b7b7b)",
    },
  });
  expect(buttonPaint("secondary", colors, primary)).toEqual(
    buttonPaint("secondary", colors),
  );
});

it.each(["#FFFFFF", "#ffffff", "#000000"])(
  "keeps a uniform division fill solid for %s",
  (color) => {
    // When
    const { surface } = buttonPaint("inverse", appearanceColors.light, color);

    // Then
    expect(surface).toEqual({ backgroundColor: color });
  },
);

it.each([
  {
    description: "the generated stop is darker than the ink can cover",
    primary: "#777777",
    stops: undefined,
  },
  {
    description: "the authored gradient loses contrast between readable stops",
    primary: "#0080C0",
    stops: ["#0080C0", "#A060A0", "#A060A0"],
  },
])(
  "falls back to the division primary when $description",
  ({ primary, stops }) => {
    // When
    const paint = buttonPaint("primary", appearanceColors.dark, primary, stops);

    // Then
    expect(paint).toEqual({
      foreground: "#000000",
      surface: { backgroundColor: primary },
    });
  },
);

it.each([
  { primary: "#9C1A7D", middle: "#80166F", end: "#600E59" },
  { primary: "#AA0000", middle: "#008000", end: "#AA0000" },
])(
  "preserves authored stops readable with white text over $primary",
  ({ primary, middle, end }) => {
    // Given
    const stops = [primary, middle, end];

    // When
    const paint = buttonPaint("primary", appearanceColors.dark, primary, stops);

    // Then
    expect(paint).toEqual({
      foreground: "#FFFFFF",
      surface: {
        backgroundColor: primary,
        backgroundImage: `linear-gradient(120deg, ${primary}, ${middle}, ${end})`,
      },
    });
  },
);

it.each(["#707070", "#777777", "#2021240F"])(
  "keeps a flat fill on translucent or contrast-sensitive accents like %s",
  (accent) => {
    // When
    const gradient = accentGradient(accent);

    // Then
    expect(gradient).toBeUndefined();
  },
);
