import type { PropsWithChildren } from "react";
import { StyleSheet, type StyleProp, type ViewStyle } from "react-native";
import Animated, {
  useAnimatedStyle,
  type DerivedValue,
} from "react-native-reanimated";
import { tokens } from "@/shared/theme/tokens";

export const selectionSurface = {
  position: "absolute",
  borderRadius: tokens.layout.selection.tabRadius,
  transform: tokens.slant,
  overflow: "hidden",
} satisfies ViewStyle;

/** Clip the contrasting copy to the moving surface. Text and icons keep their own layout and touch target. */
export function SelectionIndicator({
  bounds,
  style,
  children,
}: PropsWithChildren<{
  bounds: DerivedValue<{ left: number; width: number }>;
  style: StyleProp<ViewStyle>;
}>) {
  const indicator = useAnimatedStyle(() => {
    const { left, width } = bounds.get();
    return { width, transform: [{ translateX: left }, ...tokens.slant] };
  });
  const ink = useAnimatedStyle(() => ({
    transform: [{ translateX: -bounds.get().left }],
  }));
  return (
    <Animated.View
      aria-hidden
      pointerEvents="none"
      style={[selectionSurface, styles.origin, style, indicator]}
    >
      <Animated.View style={[styles.ink, ink]}>{children}</Animated.View>
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  origin: { left: 0 },
  ink: { ...StyleSheet.absoluteFill, justifyContent: "center" },
});
