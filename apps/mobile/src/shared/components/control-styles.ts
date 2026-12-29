import type { ViewStyle } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import type { Theme } from "@/shared/theme/theme-provider";

/** Compact pills and their placeholders reserve a full native touch slot. */
export const compactTarget = {
  minHeight: tokens.touch.minimum,
  justifyContent: "center",
} satisfies ViewStyle;

export type ButtonVariant = "primary" | "success" | "destructive" | "secondary";

export function buttonPaint(variant: ButtonVariant, colors: Theme["colors"]) {
  switch (variant) {
    case "primary":
      return {
        foreground: colors.onAccent,
        surface: { backgroundColor: colors.accentPrimary },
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
        surface: colors.command,
      };
  }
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
