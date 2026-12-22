import { Platform, type ViewStyle } from "react-native";
import { accentGradient } from "@/shared/theme/finishes";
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

/** Keep the same insets and minimum height while filter rows load. */
export const filterRow = {
  minHeight: tokens.layout.search.rowMinHeight,
  paddingHorizontal: tokens.spacing.xs,
  paddingVertical: tokens.spacing.sm,
} satisfies ViewStyle;

/** Clip the foreground ripple on Android without clipping iOS glass. */
export const searchRipple = { borderless: false, foreground: true };

export const searchTarget: ViewStyle | undefined =
  Platform.OS === "android"
    ? { borderRadius: tokens.radius.full, overflow: "hidden" }
    : undefined;

export type ButtonVariant =
  "primary" | "inverse" | "success" | "destructive" | "secondary";

/** Neutral finishes, contextual accents and semantic fills keep their own foregrounds. */
export function buttonPaint(
  variant: ButtonVariant,
  colors: Theme["colors"],
  contextColor?: string,
  contextGradient?: readonly string[] | null,
  surface?: "search",
) {
  switch (variant) {
    case "primary":
    case "inverse":
      if (contextColor) {
        return divisionPaint(contextColor, variant, contextGradient);
      }
      return surface === "search"
        ? {
            foreground: colors.onAccentPrimary,
            surface: { backgroundColor: colors.accentPrimary },
          }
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
        surface: surface === "search" ? undefined : colors.action.secondary,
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
  const surface = { backgroundColor: color };
  if (variant === "inverse") {
    return {
      foreground,
      surface: { ...surface, backgroundImage: accentGradient(color) },
    };
  }
  const stops = gradient ?? actionColorStops(color);
  const uniform = stops.every(
    (stop) => stop.toLowerCase() === color.toLowerCase(),
  );
  if (uniform || !readableGradient(foreground, stops)) {
    return { foreground, surface };
  }
  return {
    foreground,
    surface: {
      ...surface,
      backgroundImage: `linear-gradient(120deg, ${stops.join(", ")})`,
    },
  };
}

/** Keep progress at full contrast while activation is locked. */
export function controlOpacity(disabled: boolean | undefined, loading = false) {
  return disabled && !loading ? tokens.opacity.disabled : 1;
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
