import type { PropsWithChildren } from "react";
import { StyleSheet, View } from "react-native";
import Svg, { Path } from "react-native-svg";
import { compactButtonTarget } from "@/shared/components/control-styles";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";

/** Join the identity to the page around its action, or leave a level curve when none is available. */
export function SportingAction({
  children,
  compact,
}: Readonly<PropsWithChildren<{ compact?: boolean }>>) {
  const { colors } = useTheme();
  const surface = { backgroundColor: colors.page };
  if (!children) {
    return (
      <View pointerEvents="none" style={[styles.join, styles.level, surface]} />
    );
  }
  return (
    <View
      pointerEvents="box-none"
      style={[styles.action, compact && styles.follow]}
    >
      <View
        pointerEvents="none"
        style={[styles.join, styles.lowerHalf, surface]}
      />
      <View style={[styles.inset, compact && styles.compact]}>
        <View pointerEvents="none" style={[styles.curve, surface]}>
          <Shoulder color={colors.page} />
          <Shoulder color={colors.page} right />
        </View>
        {children}
      </View>
    </View>
  );
}

/** Mirror the short concave join at each end, independently of the count width. */
function Shoulder({
  color,
  right,
}: Readonly<{ color: string; right?: boolean }>) {
  return (
    <Svg
      width={14}
      height={15}
      style={[styles.shoulder, right ? styles.right : styles.left]}
    >
      <Path fill={color} d="M11.5 0C8.5 5 7.5 14 0 14V15H14V0Z" />
    </Svg>
  );
}

const styles = StyleSheet.create({
  // The shoulder must meet the top edge inside both rounded page corners.
  action: { alignItems: "center", paddingHorizontal: tokens.spacing["2xl"] },
  follow: { paddingHorizontal: tokens.spacing.lg },
  level: { height: tokens.spacing.lg },
  inset: { padding: tokens.spacing.tight, maxWidth: "100%" },
  compact: {
    paddingHorizontal: tokens.sporting.identity.followRim,
    paddingVertical:
      tokens.sporting.identity.followRim - compactButtonTarget.paddingVertical,
  },
  join: {
    borderTopLeftRadius: tokens.radius.panel,
    borderTopRightRadius: tokens.radius.panel,
  },
  lowerHalf: {
    position: "absolute",
    left: 0,
    right: 0,
    bottom: 0,
    top: "50%",
  },
  curve: { ...StyleSheet.absoluteFill, borderRadius: tokens.radius.full },
  shoulder: { position: "absolute", top: "50%", marginTop: -14 },
  left: { left: -7 },
  right: { right: -7, transform: [{ scaleX: -1 }] },
});
