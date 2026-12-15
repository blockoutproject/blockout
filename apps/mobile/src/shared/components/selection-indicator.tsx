import type { ComponentProps } from "react";
import { StyleSheet } from "react-native";
import Animated, { type DerivedValue } from "react-native-reanimated";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

interface SelectionIndicatorProps {
  /** The control owns the geometry and supplies it once its bounds are available. */
  style?: ComponentProps<typeof Animated.View>["style"];
  fill: string;
  /** The capsule animates the fill. Its destination determines the sheen. */
  animatedFill?: DerivedValue<string>;
  radius?: number;
}

/** Decorative surface for tabs and layout selectors. Each owner supplies its measured bounds. */
export function SelectionIndicator({
  style,
  fill,
  animatedFill,
  radius = tokens.layout.selection.capsuleRadius,
}: Readonly<SelectionIndicatorProps>) {
  const { colors } = useTheme();
  if (!style) {
    return null;
  }
  return (
    <Animated.View
      accessible={false}
      pointerEvents="none"
      style={[
        styles.indicator,
        { backgroundColor: animatedFill ?? fill, borderRadius: radius },
        colors.navigation.selection(fill),
        style,
      ]}
    />
  );
}

const styles = StyleSheet.create({
  indicator: { position: "absolute" },
});
