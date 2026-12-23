import type { ComponentProps } from "react";
import { StyleSheet } from "react-native";
import Animated, {
  type DerivedValue,
  processColor,
  useAnimatedStyle,
} from "react-native-reanimated";
import { accentGradient } from "@/shared/theme/finishes";
import { tokens } from "@/shared/theme/tokens";

interface SelectionIndicatorProps {
  /** The control owns the geometry and supplies it once its bounds are available. */
  style: ComponentProps<typeof Animated.View>["style"];
  fill: string;
  borderColor?: string;
  /** The capsule animates the fill. Its destination determines the sheen. */
  animatedFill?: DerivedValue<string>;
  /** Search and sporting details use an inclined solid fill. */
  inclined?: boolean;
  radius?: number;
}

/** Decorative surface for tabs and layout selectors. Each owner supplies its measured bounds. */
export function SelectionIndicator({
  style,
  fill,
  borderColor,
  animatedFill,
  inclined,
  radius = tokens.layout.selection.capsuleRadius,
}: Readonly<SelectionIndicatorProps>) {
  const backgroundImage = inclined ? undefined : accentGradient(fill);
  return (
    <Animated.View
      accessible={false}
      pointerEvents="none"
      style={[
        styles.indicator,
        { backgroundColor: animatedFill ?? fill, borderRadius: radius },
        borderColor && { borderColor, borderWidth: tokens.border.thin },
        inclined && styles.inclined,
        !animatedFill && { backgroundImage },
        style,
      ]}
    >
      {animatedFill && backgroundImage && (
        <CapsuleSheen
          current={animatedFill}
          fill={fill}
          style={{ backgroundImage, borderRadius: radius }}
        />
      )}
    </Animated.View>
  );
}

/** The destination highlight can wash out the outgoing label while its background is changing. */
function CapsuleSheen({
  current,
  fill,
  style,
}: Readonly<{
  current: DerivedValue<string>;
  fill: string;
  style: { backgroundImage: string; borderRadius: number };
}>) {
  const target = processColor(fill);
  const visibility = useAnimatedStyle(() => ({
    opacity: processColor(current.value) === target ? 1 : 0,
  }));
  return <Animated.View style={[StyleSheet.absoluteFill, style, visibility]} />;
}

const styles = StyleSheet.create({
  indicator: { position: "absolute" },
  inclined: { transform: [{ skewX: "-6deg" }] },
});
