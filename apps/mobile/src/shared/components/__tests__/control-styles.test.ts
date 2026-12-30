import { convertToRGBA } from "react-native-reanimated";
import { solidForeground } from "@/shared/theme/solid-foreground";
import { accentGradient } from "@/shared/theme/finishes";
import {
  appearanceColors,
  neutralContext,
  tokens,
} from "@/shared/theme/tokens";
import { buttonPaint, controlOpacity } from "../control-styles";

// WCAG relative luminance of the actual opaque foreground and background.
function luminance(color: string) {
  const [r, g, b] = convertToRGBA(color).map((value) =>
    value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4,
  );
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function contrast(ink: string, fill: string) {
  const a = luminance(ink);
  const b = luminance(fill);
  return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
}

it.each(["light", "dark"] as const)(
  "keeps primary ink and fill paired with neutral selection in %s mode",
  (scheme) => {
    // Given
    const colors = appearanceColors[scheme];
    const { primary, onAction } = neutralContext[scheme];

    // When
    const paint = buttonPaint("primary", colors);

    // Then
    expect(paint.foreground).toBe(onAction);
    expect(paint.surface.backgroundColor).toBe(primary);
    expect(contrast(colors.secondaryText, colors.page)).toBeGreaterThanOrEqual(
      4.5,
    );
    for (const variant of [
      "secondary",
      "primary",
      "success",
      "destructive",
    ] as const) {
      const { foreground, surface, pressedColor } = buttonPaint(
        variant,
        colors,
      );
      expect(pressedColor).not.toBe(surface.backgroundColor);
      for (const fill of [surface.backgroundColor, pressedColor]) {
        expect(contrast(foreground, fill)).toBeGreaterThanOrEqual(4.5);
      }
    }
    expect(buttonPaint("success", colors).surface.backgroundColor).toBe(
      colors.successAction,
    );
    expect(buttonPaint("destructive", colors).surface.backgroundColor).toBe(
      colors.dangerAction,
    );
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

it.each(["#707070", "#777777", "#2021240F"])(
  "keeps a flat fill on translucent or contrast-sensitive accents like %s",
  (accent) => {
    // When
    const gradient = accentGradient(accent);

    // Then
    expect(gradient).toBeUndefined();
  },
);

it("keeps a readable highlight on the light neutral selection", () => {
  const fill = neutralContext.dark.primary;
  expect(accentGradient(fill)).toContain(fill);
});

it.each(["#C74750", "#F2A900", "#0746AF", "#808080"])(
  "keeps the selected division legible on a solid %s background",
  (primary) => {
    expect(contrast(solidForeground(primary), primary)).toBeGreaterThanOrEqual(
      4.5,
    );
  },
);
