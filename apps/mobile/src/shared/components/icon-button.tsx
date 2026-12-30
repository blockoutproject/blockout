import { actionState, type ActionProps } from "./action";
import { controlOpacity } from "./control-styles";
import { useId, type PropsWithChildren } from "react";
import Svg, { Circle, Defs, LinearGradient, Stop } from "react-native-svg";
import {
  Pressable,
  StyleSheet,
  View,
  type AccessibilityState,
  type AccessibilityValue,
} from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import {
  announcementRim,
  announcementRimWidth as rim,
} from "@/shared/theme/finishes";
import { tokens } from "@/shared/theme/tokens";
import { LoadingIndicator } from "./loading-indicator";

/** Inline controls stay bare. Isolated navigation actions have an opaque circular face. */
export interface IconButtonProps extends ActionProps, PropsWithChildren {
  /** Search and sheet actions can use a larger target without enlarging the glyph. */
  targetSize?: number;
  surface?: "header" | "announcement";
  accessibilityState?: AccessibilityState;
  accessibilityValue?: AccessibilityValue;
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
  accessibilityState,
  accessibilityValue,
}: Readonly<IconButtonProps>) {
  const { colors } = useTheme();
  const size = Math.max(tokens.touch.minimum, targetSize);
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityValue={accessibilityValue}
      {...actionState(disabled, loading, accessibilityState)}
      onPress={onPress}
      android_ripple={{ foreground: true }}
      style={[
        styles.action,
        { width: size, height: size },
        surface && colors.command,
        surface === "announcement" && styles.rim,
      ]}
    >
      {({ pressed }) => (
        <>
          {surface === "announcement" && <AnnouncementRim />}
          <View
            style={[
              styles.icon,
              {
                opacity: pressed
                  ? tokens.opacity.pressed
                  : controlOpacity(disabled, loading),
              },
            ]}
            accessible={false}
            importantForAccessibility="no-hide-descendants"
          >
            {loading ? <LoadingIndicator color={colors.icon} /> : children}
          </View>
        </>
      )}
    </Pressable>
  );
}

const faceSize = tokens.touch.minimum;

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
          {announcementRim[scheme].map(([offset, color]) => (
            <Stop key={offset} offset={offset} stopColor={color} />
          ))}
        </LinearGradient>
      </Defs>
      <Circle
        cx={faceSize / 2}
        cy={faceSize / 2}
        r={(faceSize - rim) / 2}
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
    overflow: "hidden",
    alignItems: "center",
    justifyContent: "center",
  },
  icon: {
    width: tokens.size.icon.lg,
    height: tokens.size.icon.lg,
    alignItems: "center",
    justifyContent: "center",
  },
  rim: { borderWidth: 0 },
});
