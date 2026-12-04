import { StyleSheet } from "react-native";
import type { StreamContributionStateEnum } from "../../../../.generated/schemas/index.zod";
import {
  StatusBadge,
  type StatusBadgeTone,
} from "@/shared/components/status-badge";
import { useTheme } from "@/shared/theme/theme-provider";

/** The same textual state treatment serves personal and authorized moderator version lists. */
export interface ContributionStateBadgeProps {
  state: StreamContributionStateEnum;
  label: string;
  explanation?: string;
}

/** Reuses the personal contribution history's semantic paints, native text and growing badge geometry. */
export function ContributionStateBadge({
  state,
  label,
  explanation,
}: Readonly<ContributionStateBadgeProps>) {
  const { colors } = useTheme();
  return (
    <StatusBadge
      accessibilityHint={explanation}
      label={label}
      tone={tones[state]}
      outlined={state === "active"}
      style={[
        styles.badge,
        state === "active" && { borderColor: colors.onSuccessSubtle },
      ]}
    />
  );
}

const tones = {
  active: "success",
  pending: "strong-warning",
  rejected: "error",
  hidden: "error",
  cancelled: "neutral",
  withdrawn: "neutral",
  replaced: "neutral",
  superseded: "neutral",
} satisfies Record<StreamContributionStateEnum, StatusBadgeTone>;

const styles = StyleSheet.create({
  badge: { alignSelf: "flex-start" },
});
