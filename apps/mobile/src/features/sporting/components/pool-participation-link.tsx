import { ChevronRight } from "lucide-react-native";
import { StyleSheet, Text, View } from "react-native";
import type { PoolSummaryResponse } from "../../../../.generated/schemas/index.zod";
import { compactTarget } from "@/shared/components/control-styles";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { SportingLink } from "../link";
import { poolLabel } from "../model/resource-sections";
import { SportingCrest } from "./sporting-identity";

/** One exact participation; the retained scene owns admission of its pool opening. */
export interface PoolParticipationLinkProps {
  pool: PoolSummaryResponse;
  active: boolean;
}

/** The full title wraps on the compact neutral surface. */
export function PoolParticipationLink({
  pool,
  active,
}: Readonly<PoolParticipationLinkProps>) {
  const { colors } = useTheme();
  const label = poolLabel(pool);
  return (
    <SportingLink
      kind="pool"
      id={pool.pool.id}
      label={label}
      active={active}
      style={[compactTarget, styles.target]}
    >
      <View style={styles.entry}>
        <View
          style={[styles.surface, { backgroundColor: colors.neutralSelection }]}
        />
        <SportingCrest
          identity={pool.pool}
          kind="pool"
          division={pool.classification.division}
          size={tokens.size.icon.lg}
        />
        <Text accessible={false} style={[styles.label, { color: colors.text }]}>
          {label}
        </Text>
        <ChevronRight
          accessible={false}
          size={tokens.size.icon.sm}
          color={colors.secondaryText}
        />
      </View>
    </SportingLink>
  );
}

const styles = StyleSheet.create({
  target: { paddingHorizontal: tokens.spacing.xs },
  label: { ...tokens.typography.strong, flex: 1, transform: tokens.slant },
  surface: {
    ...StyleSheet.absoluteFill,
    borderRadius: tokens.radius.sm,
    transform: tokens.slant,
  },
  entry: {
    minHeight: tokens.size.control.compact,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    paddingHorizontal: tokens.spacing.md,
    paddingVertical: tokens.spacing.xs,
  },
});
