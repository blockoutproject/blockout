import { contrastColor } from "react-native-reanimated";

/** Pairs a solid accent with the higher-contrast ink. */
export function solidForeground(color: string): string {
  return contrastColor(color) === "black" ? "#000000" : "#FFFFFF";
}
