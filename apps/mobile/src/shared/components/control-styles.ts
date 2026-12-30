import type { ViewStyle } from "react-native";
import { mixHex } from "@/shared/theme/solid-foreground";
import { tokens } from "@/shared/theme/tokens";
import type { Theme } from "@/shared/theme/theme-provider";

/** Compact pills and their placeholders reserve a full native touch slot. */
export const compactTarget = {
  minHeight: tokens.touch.minimum,
  justifyContent: "center",
} satisfies ViewStyle;

/** Leave the same touch clearance around a compact button as its label grows. */
export const compactButtonTarget = {
  ...compactTarget,
  paddingVertical: (tokens.touch.minimum - tokens.size.control.compact) / 2,
} satisfies ViewStyle;

export type ButtonVariant = "primary" | "success" | "destructive" | "secondary";

export function buttonPaint(variant: ButtonVariant, colors: Theme["colors"]) {
  const { foreground, surface } = {
    primary: {
      foreground: colors.onAccent,
      surface: { backgroundColor: colors.accentPrimary },
    },
    success: {
      foreground: colors.onSuccessAction,
      surface: { backgroundColor: colors.successAction },
    },
    destructive: {
      foreground: colors.onDangerAction,
      surface: { backgroundColor: colors.dangerAction },
    },
    secondary: { foreground: colors.text, surface: colors.command },
  }[variant];
  // Darken colored fills to preserve white text contrast on light surfaces.
  const tint =
    variant === "success" || variant === "destructive" ? "#000000" : foreground;
  return {
    foreground,
    surface,
    pressedColor: mixHex(
      surface.backgroundColor,
      tint,
      1 - tokens.opacity.pressed,
    ),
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
