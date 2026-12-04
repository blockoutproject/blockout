import type { ViewStyle } from "react-native";
import { convertToRGBA } from "react-native-reanimated";
import { solidForeground } from "@/shared/theme/solid-foreground";
import { tokens } from "@/shared/theme/tokens";
import type { Theme } from "@/shared/theme/theme-provider";

type ActionSurface = Pick<ViewStyle, "backgroundColor" | "backgroundImage">;

/** The default gradient uses an opaque hex color. Translucent surfaces supply their own stops. */
export function actionSurface(
  color: string,
  stops: readonly string[] = actionColorStops(color),
): ActionSurface {
  if (stops.every((stop) => stop === color)) {
    return { backgroundColor: color };
  }
  return {
    backgroundColor: color,
    backgroundImage: `linear-gradient(120deg, ${stops.join(", ")})`,
  };
}

/** A thin edge separates low-contrast neutral actions from their supporting surface. */
export function neutralActionSurface(colors: Theme["colors"]) {
  return {
    ...actionSurface(colors.surface, [colors.surface, colors.actionSurfaceEnd]),
    borderColor: colors.border,
    borderWidth: tokens.border.thin,
  };
}

export function subtleActionSurface(colors: Theme["colors"]): ActionSurface {
  return actionSurface("transparent", ["transparent", colors.subtle]);
}

/** A small shade change keeps readable ink on a contextual inverse action. */
export function actionColorStops(
  color: string,
  lighter = false,
): readonly [string, string] {
  const tint = lighter ? 255 : 0;
  const end = `#${[1, 3, 5]
    .map((start) =>
      Math.round(
        Number.parseInt(color.slice(start, start + 2), 16) * 0.92 + tint * 0.08,
      )
        .toString(16)
        .padStart(2, "0"),
    )
    .join("")}`;
  return [color, end];
}

/** Bounds interpolated opaque colors so the primary ink remains readable across the gradient. */
export function contextualActionPaint(
  color: string,
  stops: readonly string[] = actionColorStops(color),
) {
  const foreground = solidForeground(color);
  const boundChannel = foreground === "#000000" ? Math.min : Math.max;
  const channels = stops.map((stop) => convertToRGBA(stop));
  const readable = channels.slice(1).every((next, stopIndex) => {
    const previous = channels[stopIndex];
    const bound = previous
      .slice(0, 3)
      .map((channel, channelIndex) =>
        Math.round(boundChannel(channel, next[channelIndex]) * 255),
      );
    return solidForeground(`rgb(${bound.join(", ")})`) === foreground;
  });
  return {
    foreground,
    surface: readable
      ? actionSurface(color, stops)
      : { backgroundColor: color },
  };
}

/** Disabled paint takes precedence over press feedback for shared native controls. */
export function controlOpacity(
  disabled: boolean | undefined,
  pressed: boolean,
): number {
  if (disabled) {
    return tokens.opacity.disabled;
  }
  return pressed ? tokens.opacity.pressed : 1;
}

/** Validation errors take precedence over the focused border on editable text controls. */
export function fieldBorderColor(
  colors: Theme["colors"],
  error: string | undefined,
  focused = false,
): string {
  if (error) {
    return colors.error;
  }
  return focused ? colors.focus : colors.fieldBorder;
}
