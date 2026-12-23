import { createContext, useContext } from "react";
import type { DerivedValue } from "react-native-reanimated";

export const PagedTabCollapseContext =
  createContext<DerivedValue<number> | null>(null);

/** The fixed header follows the measured identity from expanded (0) to pinned (1). */
export function usePagedTabCollapseProgress() {
  const progress = useContext(PagedTabCollapseContext);
  if (!progress) {
    throw new Error("A collapsible page header requires PagedTabs");
  }
  return progress;
}
