import { neutralBorder, neutralSurface, raisedDark } from "./finishes";
import { mixHex } from "./solid-foreground";

/** Keep the artwork halo independent from the tint on the card behind it. */
export function cardSurfaces(dark: boolean, borderWidth: number) {
  const neutral = dark ? neutralSurface.dark : neutralSurface.light;
  const fallback = dark ? "#91A8D4" : "#7891B3";
  const reflection = dark
    ? "#FFFFFF00 15%, #FFFFFF16 45%, #FFFFFF09 59%, #FFFFFF00 80%"
    : "#FFFFFF00 15%, #FFFFFF7F 45%, #FFFFFF3D 59%, #FFFFFF00 80%";
  const base = dark
    ? "#32353F, #202128 52%, #252833"
    : "#FFFFFF, #F4F7FC 38%, #FDFEFF 72%, #F1F5FB";
  const identity = {
    top: dark ? "21" : "1E",
    body: "10",
    reflection: dark
      ? "#FFFFFF00 15%, #FFFFFF0A 45%, #FFFFFF04 59%, #FFFFFF00 80%"
      : reflection,
    base: dark ? undefined : base,
  };
  const pool = {
    top: dark ? "3D" : "2F",
    body: dark ? "21" : "1D",
    reflection,
    base,
  };

  const shadow = dark ? "0px 4px 10px" : "0px 3px 9px";
  const nestedShadow = `0px 2px 6px ${dark ? "#00000038" : "#181C2E14"}`;
  const raised = {
    backgroundColor: neutral,
    borderWidth,
    borderColor: dark ? neutralBorder.dark : neutralBorder.light,
    boxShadow: `0px 4px 10px ${dark ? "#00000038" : "#0000000F"}`,
  };

  function panel(
    tone: string,
    finish: typeof identity,
    axis: number,
    borderColor?: string,
  ) {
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
        `linear-gradient(${axis}deg, ${finish.reflection})`,
        `linear-gradient(180deg, ${tone}${finish.top}, ${tone}${finish.body} 59%)`,
        finish.base && `linear-gradient(${axis}deg, ${finish.base})`,
      ]
        .filter(Boolean)
        .join(", "),
      boxShadow: `inset 0px 0px 0px 0.63px ${edge}, ${shadow} ${shadowColor}`,
    };
  }

  return {
    contextBorder(tone: string) {
      return tone + (dark ? "6B" : "4D");
    },
    identity(tone = dark ? neutral : fallback, borderColor?: string) {
      return panel(tone, identity, 137, borderColor);
    },
    // Multiple virtual cells share a horizontal reflection. Only the first has a tinted heading.
    pool(tone = fallback, first: boolean, last: boolean) {
      const finish = first ? pool : { ...pool, top: pool.body };
      return panel(tone, finish, first && last ? 137 : 90);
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
