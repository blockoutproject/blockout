import { createContext } from "react";
import type { DerivedValue } from "react-native-reanimated";

export const PagedTabCollapseContext =
  createContext<DerivedValue<number> | null>(null);
