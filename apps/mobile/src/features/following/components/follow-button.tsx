import { useSupportOrigin } from "@/features/support";
import { useOpenSignInInvitation } from "@/features/accounts/current-account";
import { hashKey } from "@tanstack/react-query";
import { Check, Plus } from "lucide-react-native";
import type { ReactNode } from "react";
import { StyleSheet, useWindowDimensions, View } from "react-native";
import type { SportingSeasonResponse } from "../../../../.generated/schemas/index.zod";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { Button } from "@/shared/components/button";
import { compactButtonTarget } from "@/shared/components/control-styles";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import type { FollowStateRead } from "../api/use-follow-state-query";
import { useFollowMutation } from "../api/follow-mutations";
import type { FollowingTarget } from "../api/following-keys";

/** The supplied read belongs to this exact target; the route retains its one relationship observer. */
interface FollowActionProps {
  target: FollowingTarget;
  season: SportingSeasonResponse;
  read: FollowStateRead;
}

export interface FollowControlProps extends FollowActionProps {
  /** Appears beside the compact action and never becomes a private-read prerequisite. */
  audience?: ReactNode;
}

/** Keeps the independent audience mounted; the sporting page owns required relationship-read feedback. */
export function FollowControl({
  audience,
  ...action
}: Readonly<FollowControlProps>) {
  const { colors } = useTheme();
  const { fontScale } = useWindowDimensions();
  // Reserve the longer label in both states. Only its text grows with system settings.
  const minWidth =
    tokens.layout.actions.compactInset * 2 +
    tokens.size.icon.md +
    tokens.layout.actions.iconGap +
    tokens.sporting.identity.followLabelWidth * Math.max(1, fontScale);
  const privateKey = hashKey(action.read.options.queryKey);

  return (
    <View style={styles.row}>
      <View style={[styles.track, { backgroundColor: colors.subtle }]} />
      <View style={{ minWidth, maxWidth: "100%" }}>
        <FollowAction key={privateKey} {...action} />
      </View>
      {audience}
    </View>
  );
}

/** Owns one explicit mutation and guest invitation without remounting the adjacent public audience. */
function FollowAction({ target, season, read }: Readonly<FollowActionProps>) {
  const action = useFollowMutation(target, read);
  useSupportOrigin(
    action.isPending || action.isError
      ? {
          screen: target.type,
          targetId: target.id,
          action: action.variables ? "follow" : "unfollow",
        }
      : undefined,
  );
  const openSignInInvitation = useOpenSignInInvitation();
  const feedback = useActionFeedback();
  const { query, usable, accountUsable, sessionStatus } = read;
  const guest = sessionStatus === "guest";
  const following = accountUsable ? query.data?.following : undefined;
  const initialLoading =
    !guest &&
    usable &&
    query.data === undefined &&
    query.isPending &&
    query.isFetching;
  const unavailable = !guest && following === undefined && !initialLoading;
  return (
    <Button
      label={unavailable ? "Indisponible" : following ? "Suivi" : "Suivre"}
      size="compact"
      fullWidth
      leadingIcon={unavailable ? undefined : following ? Check : Plus}
      selected={following}
      accessibilityHint={
        following && !action.isPending
          ? `Saison ${season.label}. Retrouvez ce suivi dans cette saison ou Toutes les saisons.`
          : `Saison ${season.label}.`
      }
      loading={action.isPending || initialLoading}
      disabled={!guest && (!read.usable || following === undefined)}
      onPress={async () => {
        if (guest) {
          openSignInInvitation("follow");
        } else if (read.usable && following !== undefined) {
          feedback.clear();
          try {
            await action.mutateAsync(!following);
          } catch {
            feedback.error();
          }
        }
      }}
    />
  );
}

const styles = StyleSheet.create({
  row: {
    alignSelf: "center",
    maxWidth: "100%",
    flexDirection: "row",
    flexWrap: "wrap",
    alignItems: "center",
    justifyContent: "center",
  },
  track: {
    ...StyleSheet.absoluteFill,
    marginVertical: compactButtonTarget.paddingVertical,
    borderRadius: tokens.radius.full,
  },
});
