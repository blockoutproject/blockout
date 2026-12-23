import { StyleSheet, useWindowDimensions, View } from "react-native";
import Svg, { Path } from "react-native-svg";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import {
  FollowControl,
  FollowerCount,
  type FollowActionProps,
} from "@/features/following";

/** The two curved ends follow the natural width of the action and its independent public count. */
export function SportingActions(props: Readonly<FollowActionProps>) {
  const { colors } = useTheme();
  const { fontScale } = useWindowDimensions();
  // Only the visible face needs clearance. Its native touch target already adds some at ordinary text sizes.
  const height = Math.max(
    tokens.size.control.compact,
    tokens.typography.strong.lineHeight * fontScale +
      tokens.layout.actions.verticalInset * 2,
  );
  const touchInset = Math.max(0, (tokens.touch.minimum - height) / 2);
  const join = (
    <Svg accessible={false} width={42} height={28} viewBox="0 0 42 28">
      <Path
        fill={colors.solidCanvas}
        d="M0 26 C10 26 12 23 16 15 C21 5 29 0 42 0 V28 H0 Z"
      />
    </Svg>
  );
  return (
    <View pointerEvents="box-none" style={styles.actions}>
      <View
        pointerEvents="none"
        style={[styles.base, { backgroundColor: colors.solidCanvas }]}
      />
      <View
        pointerEvents="box-none"
        style={[styles.group, { paddingVertical: clearance - touchInset }]}
      >
        <View pointerEvents="none" style={styles.joins}>
          {join}
          <View
            style={[styles.middle, { backgroundColor: colors.solidCanvas }]}
          />
          <View style={styles.flip}>{join}</View>
        </View>
        <View
          pointerEvents="none"
          style={[styles.pill, { backgroundColor: colors.subtle }]}
        />
        <FollowControl
          {...props}
          audience={<FollowerCount target={props.target} />}
        />
      </View>
    </View>
  );
}

const clearance = tokens.spacing.sm;

const styles = StyleSheet.create({
  actions: {
    alignItems: "center",
    paddingHorizontal: 2 * tokens.radius.panel,
  },
  base: {
    ...StyleSheet.absoluteFill,
    top: clearance + tokens.size.control.compact / 2,
    borderTopLeftRadius: tokens.radius.panel,
    borderTopRightRadius: tokens.radius.panel,
  },
  group: { maxWidth: "100%" },
  joins: {
    position: "absolute",
    flexDirection: "row",
    top: 0,
    left: -tokens.radius.panel,
    right: -tokens.radius.panel,
  },
  middle: { flex: 1, marginHorizontal: -1 },
  flip: { transform: [{ scaleX: -1 }] },
  pill: {
    ...StyleSheet.absoluteFill,
    top: clearance,
    bottom: clearance,
    borderRadius: tokens.radius.full,
  },
});
