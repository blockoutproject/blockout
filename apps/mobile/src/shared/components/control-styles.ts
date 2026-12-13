import type { ViewStyle } from "react-native";
import { convertToRGBA } from "react-native-reanimated";
import { solidForeground } from "@/shared/theme/solid-foreground";
import { tokens } from "@/shared/theme/tokens";
import type { Theme } from "@/shared/theme/theme-provider";

/** Compact pills and their placeholders reserve a full native touch slot. */
export const compactTarget = {
  minHeight: tokens.touch.minimum,
  justifyContent: "center",
} satisfies ViewStyle;

export function secondarySurface(colors: Theme["colors"]) {
  return {
    backgroundColor: colors.surface,
    borderColor: colors.border,
    borderWidth: tokens.border.thin,
  };
}

export type ButtonVariant =
  "primary" | "inverse" | "success" | "destructive" | "secondary";

/** Only division actions can request a gradient. Every other role has one opaque surface. */
export function buttonPaint(
  variant: ButtonVariant,
  colors: Theme["colors"],
  contextColor?: string,
  contextGradient?: readonly string[] | null,
) {
  switch (variant) {
    case "primary":
    case "inverse":
      return contextColor
        ? divisionPaint(contextColor, variant, contextGradient)
        : {
            foreground: colors.onInverse,
            surface: { backgroundColor: colors.inverse },
          };
    case "success":
      return {
        foreground: colors.onSuccessAction,
        surface: { backgroundColor: colors.successAction },
      };
    case "destructive":
      return {
        foreground: colors.onDangerAction,
        surface: { backgroundColor: colors.dangerAction },
      };
    case "secondary":
      return {
        foreground: colors.text,
        surface: secondarySurface(colors),
      };
  }
}

/** A small shade change keeps readable ink on a contextual inverse action. */
function actionColorStops(
  color: string,
  lighter = false,
): readonly [string, string] {
  const tint = lighter ? 255 : 0;
  const end = `#${[1, 3, 5]
    .map((start) =>
      Math.round(
        Number.parseInt(color.slice(start, start + 2), 16) * 0.92 + tint * 0.08,
      )
        .toString(16)
        .padStart(2, "0"),
    )
    .join("")}`;
  return [color, end];
}

/** Bounds interpolated opaque colors so the primary ink remains readable across the gradient. */
function divisionPaint(
  color: string,
  variant: "primary" | "inverse",
  gradient?: readonly string[] | null,
) {
  const foreground = solidForeground(color);
  const stops =
    variant === "inverse"
      ? actionColorStops(color, foreground === "#000000")
      : (gradient ?? actionColorStops(color));
  const surface = { backgroundColor: color };
  if (stops.every((stop) => stop.toLowerCase() === color.toLowerCase())) {
    return { foreground, surface };
  }
  // Opaque sRGB interpolation is never brighter than both endpoints, but can be darker.
  const readable =
    foreground === "#FFFFFF"
      ? stops.every((stop) => solidForeground(stop) === foreground)
      : supportsBlackText(stops);
  return {
    foreground,
    surface: readable
      ? {
          ...surface,
          backgroundImage: `linear-gradient(120deg, ${stops.join(", ")})`,
        }
      : surface,
  };
}

/** Bound the darkest interpolated shade of each segment by its channel minima. */
function supportsBlackText(stops: readonly string[]) {
  const channels = stops.map((stop) => convertToRGBA(stop));
  return channels.slice(1).every((next, index) => {
    const bound = channels[index]
      .slice(0, 3)
      .map((channel, i) => Math.round(Math.min(channel, next[i]) * 255));
    return solidForeground(`rgb(${bound.join(", ")})`) === "#000000";
  });
}

/** Keep progress at full contrast while activation is locked. */
export function controlOpacity(
  disabled: boolean | undefined,
  pressed: boolean,
  loading = false,
): number {
  if (loading) {
    return 1;
  }
  if (disabled) {
    return tokens.opacity.disabled;
  }
  return pressed ? tokens.opacity.pressed : 1;
}

/** Validation errors take precedence over the focused border on editable text controls. */
export function fieldBorderColor(
  colors: Theme["colors"],
  error: string | undefined,
  focused = false,
): string {
  if (error) {
    return colors.error;
  }
  return focused ? colors.focus : colors.fieldBorder;
}
