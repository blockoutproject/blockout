import { contrastColor, convertToRGBA } from "react-native-reanimated";

/** Pairs a solid accent with the higher-contrast ink. */
export function solidForeground(color: string): string {
  return contrastColor(color) === "black" ? "#000000" : "#FFFFFF";
}

/** A small shade change keeps readable ink on a contextual inverse action. */
export function actionColorStops(
  color: string,
  lighter = false,
): readonly [string, string] {
  return [color, mixHex(color, lighter ? "#FFFFFF" : "#000000", 0.08)];
}

/** Mix six-digit sRGB tokens, preserving hex for native gradient stops with opacity. */
export function mixHex(color: string, tint: string, amount: number) {
  const channels = [1, 3, 5].map((start) => {
    const source = Number.parseInt(color.slice(start, start + 2), 16);
    const target = Number.parseInt(tint.slice(start, start + 2), 16);
    return Math.round(source * (1 - amount) + target * amount)
      .toString(16)
      .padStart(2, "0");
  });
  return "#" + channels.join("");
}

/** Protect contrast even between two readable stops of an opaque sRGB gradient. */
export function readableGradient(foreground: string, stops: readonly string[]) {
  return foreground === "#FFFFFF"
    ? stops.every((stop) => solidForeground(stop) === foreground)
    : supportsBlackText(stops);
}

/** Bound the darkest interpolated shade of each segment by its channel minima. */
function supportsBlackText(stops: readonly string[]) {
  const channels = stops.map((stop) => convertToRGBA(stop));
  return channels.slice(1).every((next, index) => {
    const bound = channels[index]
      .slice(0, 3)
      .map((channel, i) => Math.round(Math.min(channel, next[i]) * 255));
    return solidForeground(`rgb(${bound.join(", ")})`) === "#000000";
  });
}
