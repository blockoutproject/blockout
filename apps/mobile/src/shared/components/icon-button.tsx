import { actionState, type ActionProps } from "./action";
import { controlOpacity } from "./control-styles";
import { useId, type PropsWithChildren } from "react";
import Svg, { Defs, LinearGradient, Rect, Stop } from "react-native-svg";
import { Pressable, StyleSheet, View } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { LoadingIndicator } from "./loading-indicator";

/** Named action. Only header commands opt into the shared satin surface. */
export interface IconButtonProps extends ActionProps, PropsWithChildren {
  /** Search actions can match a taller field without enlarging the glyph. */
  targetSize?: number;
  surface?: "header" | "announcement";
}

/** Uses the platform's source-owned target; loading replaces the glyph and prevents activation. */
export function IconButton({
  label,
  onPress,
  children,
  disabled = false,
  loading = false,
  targetSize = tokens.touch.minimum,
  surface,
}: Readonly<IconButtonProps>) {
  const { colors, reducedMotion, scheme } = useTheme();
  const size = Math.max(tokens.touch.minimum, targetSize);
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      {...actionState(disabled, loading)}
      onPress={onPress}
      style={[styles.action, { width: size, minHeight: size }]}
    >
      {({ pressed }) => (
        <View
          style={[
            styles.icon,
            surface && styles.header,
            surface && styles[scheme],
            surface && pressed && !reducedMotion && styles.pressed,
            { opacity: controlOpacity(disabled, pressed, loading) },
          ]}
          accessible={false}
          importantForAccessibility="no-hide-descendants"
        >
          {surface === "announcement" && <AnnouncementRim />}
          {surface && pressed && (
            <View
              style={[styles.pressTint, { backgroundColor: colors.subtle }]}
            />
          )}
          {loading ? <LoadingIndicator color={colors.icon} /> : children}
        </View>
      )}
    </Pressable>
  );
}

const faceSize = tokens.size.control.compact;
const rim = 2.5;
const pearl = {
  light: [
    [0.04, "#86D6CF"],
    [0.18, "#E8FFFF"],
    [0.31, "#A7C3EE"],
    [0.49, "#BCA2ED"],
    [0.64, "#FDE7F3"],
    [0.81, "#E6A692"],
    [0.93, "#FFDEC6"],
  ],
  dark: [
    [0.04, "#4A9297"],
    [0.17, "#B4E7E7"],
    [0.33, "#637EAF"],
    [0.53, "#AC92D7"],
    [0.67, "#FAE0EF"],
    [0.81, "#B96C83"],
    [0.94, "#F2A786"],
  ],
} as const;

/** A single centered stroke avoids independent pixel rounding at the four edges. */
function AnnouncementRim() {
  const { scheme } = useTheme();
  const id = useId();
  return (
    <Svg
      accessible={false}
      pointerEvents="none"
      style={StyleSheet.absoluteFill}
      width="100%"
      height="100%"
      viewBox={`0 0 ${faceSize} ${faceSize}`}
      preserveAspectRatio="none"
    >
      <Defs>
        <LinearGradient id={id} x1="-6%" y1="6%" x2="106%" y2="94%">
          {pearl[scheme].map(([offset, color]) => (
            <Stop key={offset} offset={offset} stopColor={color} />
          ))}
        </LinearGradient>
      </Defs>
      <Rect
        x={rim / 2}
        y={rim / 2}
        width={faceSize - rim}
        height={faceSize - rim}
        rx={tokens.radius.control - rim / 2}
        stroke={`url(#${id})`}
        strokeWidth={rim}
        fill="none"
      />
    </Svg>
  );
}

const styles = StyleSheet.create({
  action: {
    borderRadius: tokens.radius.full,
    alignItems: "center",
    justifyContent: "center",
  },
  icon: {
    width: tokens.size.icon.lg,
    height: tokens.size.icon.lg,
    alignItems: "center",
    justifyContent: "center",
  },
  header: {
    width: faceSize,
    height: faceSize,
    borderRadius: tokens.radius.control,
  },
  light: {
    backgroundImage:
      "linear-gradient(165deg, #FFFFFF 9%, #F7F8FA 46%, #EAECF0)",
    boxShadow:
      "inset 0px 1px 1px #FFFFFF, inset 0px -1px 1.5px #313C5A0E, 0px 0px 0px 0.7px #20263A14, 0px 1px 2px #1C293914, 0px 3px 6px #1C29390A",
  },
  dark: {
    backgroundImage: "linear-gradient(160deg, #35363B, #26272B 72%, #232429)",
    boxShadow:
      "inset 0px 1px 1px #FFFFFF18, inset 0px 0px 0px 0.65px #FFFFFF15, 0px 1px 2px #00000055, 0px 3px 6px #00000022",
  },
  pressed: { transform: [{ scale: 0.955 }] },
  pressTint: {
    ...StyleSheet.absoluteFill,
    borderRadius: tokens.radius.control,
    boxShadow: "inset 0px 1px 3px #11152224",
  },
});
