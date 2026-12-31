import {
  neutralSelection,
  neutralBorder,
  neutralSurface,
  raisedDark,
} from "./finishes";
import { mixHex } from "./solid-foreground";

/** Neutral and division-tinted surfaces share a border and elevation. */
export function cardSurfaces(dark: boolean, borderWidth: number) {
  const neutral = dark ? neutralSurface.dark : neutralSurface.light;
  const nestedShadow = `0px 2px 6px ${dark ? "#00000038" : "#181C2E14"}`;
  const raised = {
    backgroundColor: neutral,
    borderWidth,
    borderColor: dark ? neutralBorder.dark : neutralBorder.light,
    boxShadow: `0px 4px 10px ${dark ? "#00000038" : "#0000000F"}`,
  };

  return {
    contextBorder(tone: string) {
      return tone + (dark ? "6B" : "4D");
    },
    date: {
      backgroundColor: neutral,
      borderWidth,
      borderColor: raised.borderColor,
      boxShadow: "0px 2px 8px #0000000B",
    },
    // The heading gradient meets the same opaque tint in every recycled cell.
    calendar(tone?: string) {
      const backgroundColor = tone
        ? mixHex(tone, neutral, dark ? 0.64 : 0.75)
        : dark
          ? neutralSelection.dark
          : neutralSelection.light;
      return {
        backgroundColor,
        borderColor: tone ? tone + (dark ? "61" : "3B") : raised.borderColor,
        backgroundImage: tone
          ? `linear-gradient(180deg, ${mixHex(tone, neutral, dark ? 0.94 : 0.92)}, ${mixHex(tone, neutral, dark ? 0.8 : 0.88)} 40%, ${backgroundColor})`
          : undefined,
      };
    },
    nestedShadow,
    match: {
      boxShadow: nestedShadow,
      backgroundColor: dark ? raisedDark : neutral,
      backgroundImage: dark
        ? undefined
        : "linear-gradient(149deg, #FFFFFF 37%, #FCFDFF)",
    },
    raised,
  };
}
