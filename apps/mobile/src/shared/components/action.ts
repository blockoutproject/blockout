import type { LucideIcon } from "lucide-react-native";
import type { AccessibilityState, PressableProps } from "react-native";

/** The caller owns the action name, effect and pending state. */
export interface ActionProps {
  label: string;
  onPress: PressableProps["onPress"];
  disabled?: boolean;
  loading?: boolean;
}

export interface LabeledActionProps extends ActionProps {
  size?: "regular" | "compact";
  accessibilityLabel?: string;
  accessibilityHint?: string;
  accessibilityRole?: "button" | "link";
  trailingIcon?: LucideIcon;
}

/** Lock native activation and announce the same state, preserving selection or expansion. */
export function actionState(
  disabled: boolean | undefined,
  loading: boolean,
  state?: AccessibilityState,
) {
  const unavailable = disabled || loading;
  return {
    disabled: unavailable,
    accessibilityState: { ...state, disabled: unavailable, busy: loading },
  };
}
