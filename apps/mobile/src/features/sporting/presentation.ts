import type {
  PressableStateCallbackType,
  StyleProp,
  ViewStyle,
} from "react-native";
import type { Theme } from "@/shared/theme/theme-provider";
import {
  actionColorStops,
  readableGradient,
} from "@/shared/theme/solid-foreground";
import type { SportingDivisionResponse } from "../../../.generated/schemas/index.zod";

export { solidForeground as divisionTextColor } from "@/shared/theme/solid-foreground";

/** Replace any gradient on press so the pressed surface shows behind opaque scores and labels. */
export function sportingCardStyle(
  colors: Theme["colors"],
  style: StyleProp<ViewStyle>,
) {
  return ({ pressed }: PressableStateCallbackType) => [
    style,
    pressed && { backgroundColor: colors.surfacePressed, backgroundImage: [] },
  ];
}

/** Apply the division outline to the catalogue artwork. */
export function divisionBorderColor(colors: Theme["colors"], color?: string) {
  return color ? `${color}${colors.contextBorderAlpha}` : colors.border;
}

/** Preserve authored samples. A ribbon with text may fall back to its solid primary. */
export function divisionGradient(
  division: Pick<SportingDivisionResponse, "color" | "gradient">,
  foreground?: string,
) {
  const { color, gradient } = division;
  if (!gradient && !foreground) {
    return "linear-gradient(90deg, #00000000, #00000014)";
  }
  const stops = gradient ?? actionColorStops(color);
  if (foreground && !readableGradient(foreground, stops)) {
    return undefined;
  }
  return `linear-gradient(${gradient ? 120 : 90}deg, ${stops.join(", ")})`;
}
