import {
  neutralSelection,
  neutralBorder,
  neutralSurface,
  raisedDark,
} from "./finishes";
import { mixHex } from "./solid-foreground";

/** Keep the artwork halo independent from the tint on the card behind it. */
export function cardSurfaces(dark: boolean, borderWidth: number) {
  const neutral = dark ? neutralSurface.dark : neutralSurface.light;
  const reflection = dark
    ? "#FFFFFF00 15%, #FFFFFF0A 45%, #FFFFFF04 59%, #FFFFFF00 80%"
    : "#FFFFFF00 15%, #FFFFFF7F 45%, #FFFFFF3D 59%, #FFFFFF00 80%";
  const shadow = dark ? "0px 4px 10px" : "0px 3px 9px";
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
    identity(borderColor?: string) {
      const tone = dark ? neutral : "#7891B3";
      const edge =
        borderColor ??
        (dark
          ? mixHex(tone, "#FFFFFF", 0.36) + "52"
          : mixHex(tone, "#000000", 0.19) + "45");
      const shadowColor = dark
        ? mixHex(tone, "#000000", 0.9) + "63"
        : mixHex(tone, "#151C30", 0.76) + "24";
      return {
        backgroundColor: neutral,
        backgroundImage: [
          `linear-gradient(137deg, ${reflection})`,
          `linear-gradient(180deg, ${tone}${dark ? "21" : "1E"}, ${tone}10 59%)`,
          !dark &&
            "linear-gradient(137deg, #FFFFFF, #F4F7FC 38%, #FDFEFF 72%, #F1F5FB)",
        ]
          .filter(Boolean)
          .join(", "),
        boxShadow: `inset 0px 0px 0px 0.63px ${edge}, ${shadow} ${shadowColor}`,
      };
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
    heading(tone?: string) {
      if (!tone) {
        return undefined;
      }
      return {
        backgroundImage: `linear-gradient(122deg, ${tone}2D, ${tone}15)`,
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
