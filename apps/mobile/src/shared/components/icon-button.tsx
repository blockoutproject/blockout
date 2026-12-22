import { actionState, type ActionProps } from "./action";
import { controlOpacity, searchRipple, searchTarget } from "./control-styles";
import { useId, type PropsWithChildren } from "react";
import Svg, { Defs, LinearGradient, Rect, Stop } from "react-native-svg";
import { Platform, Pressable, StyleSheet, View } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import {
  headerSurface,
  announcementRim,
  announcementRimWidth as rim,
} from "@/shared/theme/finishes";
import { tokens } from "@/shared/theme/tokens";
import { LoadingIndicator } from "./loading-indicator";
import { SearchCommandSurface } from "./search-command-surface";

/** Named action. Only header commands opt into the shared satin surface. */
export interface IconButtonProps extends ActionProps, PropsWithChildren {
  /** The touch target can exceed the platform minimum without enlarging the glyph. */
  targetSize?: number;
  surface?: "header" | "announcement" | "search";
  selected?: boolean;
}

/** Uses the platform's source-owned target; loading replaces the glyph and prevents activation. */
export function IconButton({
  label,
  onPress,
  children,
  disabled = false,
  loading = false,
  targetSize,
  surface,
  selected,
}: Readonly<IconButtonProps>) {
  const { colors, scheme } = useTheme();
  const search = surface === "search";
  const minimum = search ? tokens.size.control.default : tokens.touch.minimum;
  const size = Math.max(minimum, targetSize ?? minimum);
  const Face = search ? SearchCommandSurface : View;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      {...actionState(disabled, loading, { selected })}
      android_ripple={search ? searchRipple : undefined}
      onPress={onPress}
      style={[
        styles.action,
        search && searchTarget,
        { width: size, minHeight: size },
      ]}
    >
      <Face
        style={[
          styles.icon,
          search
            ? [
                styles.circle,
                Platform.OS === "android" && { backgroundColor: colors.subtle },
              ]
            : surface && [styles.header, headerSurface[scheme][surface]],
          { opacity: controlOpacity(disabled, loading) },
        ]}
        accessible={false}
        importantForAccessibility="no-hide-descendants"
      >
        {surface === "announcement" && <AnnouncementRim />}
        {loading ? <LoadingIndicator color={colors.icon} /> : children}
      </Face>
    </Pressable>
  );
}

const faceSize = tokens.size.control.compact;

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
  circle: {
    width: tokens.size.control.default,
    height: tokens.size.control.default,
    borderRadius: tokens.radius.full,
  },
  header: {
    width: faceSize,
    height: faceSize,
    borderRadius: tokens.radius.control,
  },
});
