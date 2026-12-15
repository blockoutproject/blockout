import type { ViewStyle } from "react-native";
import { actionFinish } from "@/shared/theme/finishes";
import {
  actionColorStops,
  readableGradient,
  solidForeground,
} from "@/shared/theme/solid-foreground";
import { tokens } from "@/shared/theme/tokens";
import type { Theme } from "@/shared/theme/theme-provider";

/** Compact pills and their placeholders reserve a full native touch slot. */
export const compactTarget = {
  minHeight: tokens.touch.minimum,
  justifyContent: "center",
} satisfies ViewStyle;

export function secondarySurface(colors: Theme["colors"]) {
  return {
    ...colors.action.secondary,
    backgroundColor: colors.surface,
    borderColor: colors.border,
    borderWidth: tokens.border.thin,
  };
}

export type ButtonVariant =
  "primary" | "inverse" | "success" | "destructive" | "secondary";

/** Only neutral actions get satin. Sporting and semantic fills retain their own contrast. */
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
            surface: {
              backgroundColor: colors.inverse,
              ...colors.action.primary,
            },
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
  const readable = readableGradient(foreground, stops);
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

/** Press the edge of a filled control without dimming its label or progress. */
export function buttonFeedback(
  disabled: boolean,
  pressed: boolean,
  loading = false,
) {
  return pressed && !disabled && !loading
    ? actionFinish.pressed
    : { opacity: controlOpacity(disabled, false, loading) };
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
