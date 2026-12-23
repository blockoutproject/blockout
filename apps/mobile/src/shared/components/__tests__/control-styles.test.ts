import {
  accentGradient,
  sportingIdentityFinish,
} from "@/shared/theme/finishes";
import { solidForeground } from "@/shared/theme/solid-foreground";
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
  "keeps the capsule fade on %s",
  (accent) => {
    // When
    const gradient = accentGradient(accent);

    // Then
    expect(gradient).toMatch(
      /^linear-gradient\(180deg, #[\da-f]{6}, #[\da-f]{6}\)$/i,
    );
  },
);

it("keeps secondary actions neutral in a division", () => {
  // Given
  const colors = appearanceColors.light;
  const primary = "#808080";

  // When / Then
  expect(buttonPaint("secondary", colors, primary)).toEqual(
    buttonPaint("secondary", colors),
  );
});

it("keeps a soft division tint on both tab surfaces", () => {
  // Given
  const division = "#C74750";

  // When
  const light = sportingIdentityFinish("light", division);
  const dark = sportingIdentityFinish("dark", division);

  // Then
  expect(light.tabFill).toBe("#e8ccce");
  expect(dark.tabFill).toBe("#4d3135");
});

it.each(["#00E687", "#9C1A7D", "#FFFFFF", "#181819"])(
  "adapts the identity and selected tab to each theme while keeping %s solid for following",
  (primary) => {
    // Given
    const light = sportingIdentityFinish("light", primary);
    const dark = sportingIdentityFinish("dark", primary);

    // When
    const follow = buttonPaint("primary", appearanceColors.light, primary, [
      primary,
      primary,
    ]);
    const following = buttonPaint("primary", appearanceColors.dark, primary, [
      primary,
      primary,
    ]);

    // Then
    expect(following).toEqual(follow);
    expect(follow).toEqual({
      foreground: solidForeground(primary),
      surface: { backgroundColor: primary },
    });
    expect(dark.gradient).not.toEqual(light.gradient);
    expect(dark.tabFill).not.toEqual(light.tabFill);
    expect(dark.tabFill).not.toEqual(appearanceColors.dark.solidCanvas);
    expect(light.tabFill).not.toEqual(appearanceColors.light.solidCanvas);
    // Both ends of the label transition must stay readable over the moving tab.
    expect(dark.tabContent).toBe("#FFFFFF");
    expect(light.tabContent).toBe("#000000");
    for (const finish of [light, dark]) {
      expect(finish.tabFill).not.toEqual(primary);
      expect(solidForeground(finish.tabFill)).not.toEqual(
        solidForeground(finish.tabContent),
      );
    }
  },
);

it.each(["light", "dark"] as const)(
  "keeps the plain page surface and a neutral tab without a division color in %s",
  (scheme) => {
    // Given
    const text = appearanceColors[scheme].text;

    // When
    const finish = sportingIdentityFinish(scheme);

    // Then
    expect(finish.gradient).toBeUndefined();
    expect(solidForeground(finish.tabContent)).toEqual(solidForeground(text));
    expect(solidForeground(finish.tabFill)).not.toEqual(solidForeground(text));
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

it.each(["#FFFFFF", "#ffffff", "#000000", "#707070", "#777777", "#2021240F"])(
  "keeps the capsule flat for uniform, translucent or contrast-sensitive fills like %s",
  (accent) => {
    // When
    const gradient = accentGradient(accent);

    // Then
    expect(gradient).toBeUndefined();
  },
);
