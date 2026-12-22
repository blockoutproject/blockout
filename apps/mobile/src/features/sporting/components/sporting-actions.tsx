import type { SportingSeasonResponse } from "../../../../.generated/schemas/index.zod";
import { StyleSheet, View } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import {
  FollowControl,
  FollowerCount,
  type FollowStateRead,
  type FollowingTarget,
} from "@/features/following";

/** Current public target/season; F06 owns the private relationship and independent public count. */
export interface SportingActionsProps {
  target: FollowingTarget;
  season: SportingSeasonResponse;
  contextColor?: string;
  /** The route shares this same reader with F03's initial composition. */
  read: FollowStateRead;
}

/** F06 keeps the shared action/audience row stable inside the identity card and resets only its private control state. */
export function SportingActions(props: Readonly<SportingActionsProps>) {
  const { colors } = useTheme();
  return (
    <View style={[styles.actions, { borderTopColor: colors.border }]}>
      <FollowControl
        target={props.target}
        season={props.season}
        read={props.read}
        contextColor={props.contextColor}
        audience={<FollowerCount target={props.target} />}
      />
    </View>
  );
}

const styles = StyleSheet.create({
  actions: {
    minHeight: tokens.touch.minimum,
    borderTopWidth: tokens.border.thin,
    paddingTop: tokens.spacing.md,
  },
});
