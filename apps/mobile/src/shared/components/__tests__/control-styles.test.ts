import { appearanceColors, tokens } from "@/shared/theme/tokens";
import { actionFinish } from "@/shared/theme/finishes";
import { buttonFeedback, buttonPaint, controlOpacity } from "../control-styles";

it.each(["light", "dark"] as const)(
  "reserves satin for neutral actions and preserves semantic fills in %s appearance",
  (scheme) => {
    // Given
    const colors = appearanceColors[scheme];

    // When
    const primary = buttonPaint("primary", colors);
    const inverse = buttonPaint("inverse", colors);
    const secondary = buttonPaint("secondary", colors);
    const success = buttonPaint("success", colors);
    const destructive = buttonPaint("destructive", colors);

    // Then
    expect(inverse).toEqual(primary);
    expect(primary.surface).toHaveProperty("backgroundImage");
    expect(secondary.surface).toHaveProperty("backgroundImage");
    expect(success.surface).toEqual({ backgroundColor: colors.successAction });
    expect(destructive.surface).toEqual({
      backgroundColor: colors.dangerAction,
    });
  },
);

it("reserves the inset press for available buttons and keeps progress opaque", () => {
  // When
  const pressed = buttonFeedback(false, true);
  const disabled = buttonFeedback(true, true);
  const pending = buttonFeedback(true, true, true);

  // Then
  expect(pressed).toEqual(actionFinish.pressed);
  expect(disabled).toEqual({
    opacity: tokens.opacity.disabled,
  });
  expect(pending).toEqual(buttonFeedback(false, false));
});

it("keeps progress legible even when the owner also disables submission", () => {
  expect(controlOpacity(true, true, true)).toBe(1);
  expect(controlOpacity(true, true)).toBe(tokens.opacity.disabled);
  expect(controlOpacity(false, true)).toBe(tokens.opacity.pressed);
});

it("uses the division gradient only for the available follow action", () => {
  // Given
  const colors = appearanceColors.light;
  const primary = "#808080";

  // When / Then
  expect(buttonPaint("inverse", colors, primary)).toEqual({
    foreground: "#000000",
    surface: {
      backgroundColor: primary,
      backgroundImage: "linear-gradient(120deg, #808080, #8a8a8a)",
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

it("keeps the selection flat when the reflection would change its readable foreground", () => {
  // Given
  const { selection } = appearanceColors.light.navigation;

  // When
  const nearWhiteInkLimit = selection("#707070");
  const nearBlackInkLimit = selection("#777777");
  const saturated = selection("#005699");

  // Then
  expect(nearWhiteInkLimit).toBeUndefined();
  expect(nearBlackInkLimit).toBeUndefined();
  expect(saturated).toHaveProperty("backgroundImage");
});
