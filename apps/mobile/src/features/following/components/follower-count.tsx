import type { FollowingTarget } from "../api/following-keys";
import { StyleSheet, Text, View } from "react-native";
import { Users } from "lucide-react-native";
import { hasReadError } from "@/shared/components/read-feedback";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { useFollowerCountQuery } from "../api/use-follower-count-query";

/** Exact public target; private account and personal season are not count selectors. */
export interface FollowerCountProps {
  target: FollowingTarget;
}

/** Public count stays independent; a final failed read hides its retained number until an ordinary read succeeds. */
export function FollowerCount({ target }: Readonly<FollowerCountProps>) {
  const query = useFollowerCountQuery(target);
  const { colors } = useTheme();
  const failed = hasReadError(query);
  const count = failed ? undefined : query.data?.count;
  const value = count?.toLocaleString("fr-FR");
  const initialLoading = !failed && query.isPending && query.isFetching;
  const label = initialLoading
    ? "Chargement du nombre d’abonnés"
    : count === undefined
      ? "Nombre d’abonnés indisponible"
      : `${value} abonné${count > 1 ? "s" : ""}`;
  return (
    <View
      accessible
      accessibilityRole="text"
      accessibilityLabel={label}
      accessibilityState={{ busy: initialLoading }}
      style={styles.value}
    >
      <Users
        accessible={false}
        size={tokens.size.icon.sm}
        color={colors.icon}
      />
      {initialLoading ? (
        <TextSkeleton width={tokens.size.icon.md} />
      ) : (
        <Text style={[styles.label, { color: colors.text }]}>
          {value ?? "Indisponible"}
        </Text>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  value: {
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "center",
    minWidth: tokens.sporting.identity.countWidth,
    gap: tokens.spacing.xs,
    paddingHorizontal: tokens.spacing.md,
    maxWidth: "100%",
  },
  label: { ...tokens.typography.strong, flexShrink: 1 },
});
