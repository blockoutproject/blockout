import { Trophy } from "lucide-react-native";
import { StyleSheet, Text, View } from "react-native";
import { useAccountSession } from "@/features/accounts/current-account";
import { EntryRow } from "@/shared/components/entry-row";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { usePro } from "../pro-provider";
import { useOpenProEntry } from "../use-open-pro-entry";

/** The profile row and the offer identify the product regardless of account status. */
export function ProSignature({
  banner = false,
}: Readonly<{ banner?: boolean }>) {
  const { colors } = useTheme();
  return (
    <View style={[styles.signature, banner && styles.banner]}>
      <Text style={[tokens.typography.headingSm, { color: colors.text }]}>
        Blockout
      </Text>
      <View
        style={[
          styles.badge,
          banner && styles.large,
          styles.slanted,
          tokens.pro.badge,
        ]}
      >
        <Text style={styles.pro}>Pro</Text>
      </View>
    </View>
  );
}

/** Only the current account's verified rights belong under the email. */
export function ProStatus() {
  const { state } = usePro();
  const { colors } = useTheme();
  const active = state.status === "active";
  if (!active && state.status !== "inactive") {
    return null;
  }
  return (
    <View style={[styles.badge, styles.large]}>
      <View
        style={[
          StyleSheet.absoluteFill,
          styles.slanted,
          active
            ? tokens.pro.badge
            : { backgroundColor: colors.mediaPlaceholder },
        ]}
      />
      <Text
        style={
          active
            ? styles.pro
            : [tokens.typography.label, { color: colors.text }]
        }
      >
        {active ? "Compte Pro" : "Compte gratuit"}
      </Text>
    </View>
  );
}

/** Keeps the shared guest invitation; connected entries use the existing native Pro owner. */
export function ProEntry() {
  const { open, pending } = useOpenProEntry();
  const account = useAccountSession();
  const available =
    account.status === "guest" ||
    (account.status === "authenticated" && account.accountId !== null);
  return (
    <EntryRow
      icon={Trophy}
      label="Blockout Pro"
      labelContent={<ProSignature />}
      disclosure
      disabled={!available}
      loading={pending}
      onPress={open}
    />
  );
}

const styles = StyleSheet.create({
  signature: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.xs,
  },
  banner: { gap: tokens.spacing.tight },
  badge: {
    justifyContent: "center",
    paddingHorizontal: tokens.spacing.tight,
    paddingVertical: tokens.spacing.optical,
  },
  large: {
    minHeight: tokens.pro.badgeHeight,
    paddingHorizontal: tokens.spacing.compact,
    paddingVertical: tokens.spacing.xs,
  },
  slanted: { borderRadius: tokens.radius.sm, transform: tokens.slant },
  pro: { ...tokens.typography.pro, color: tokens.pro.ink },
});
