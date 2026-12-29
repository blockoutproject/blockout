import { Platform } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";

/** Stack pages opt into a system edge only when the header supports it. */
export const stackScreenOptions = {
  headerShown: false,
  scrollEdgeEffects: { top: "hidden" },
} as const;

const animatedPages = {
  ...stackScreenOptions,
  animation: Platform.OS === "android" ? "ios_from_right" : "default",
} as const;
const stillPages = { ...stackScreenOptions, animation: "none" } as const;

/** The root skips the native push while leaving the cold launch selector. */
export function useStackScreenOptions(launchPending = false) {
  const { reducedMotion } = useTheme();
  return launchPending || reducedMotion ? stillPages : animatedPages;
}
