import { StyleSheet, Text, View } from "react-native";
import { useAccountSession } from "@/features/accounts/current-account";
import { useTheme } from "@/shared/theme/theme-provider";
import { membershipColors, tokens } from "@/shared/theme/tokens";
import { EntryRow } from "@/shared/components/entry-row";
import { usePro } from "../pro-provider";
import { useOpenProEntry } from "../use-open-pro-entry";

/** Keeps the shared guest invitation; connected entries use the existing native Pro owner. */
export function ProEntry() {
  const { colors, membership, scheme } = useTheme();
  const { state } = usePro();
  const { open, pending } = useOpenProEntry();
  const account = useAccountSession();
  const guest = account.status === "guest";
  const available =
    guest || (account.status === "authenticated" && account.accountId !== null);
  const active = state.status === "active";
  const membershipLabel =
    active || state.status === "inactive"
      ? active
        ? "Compte Pro"
        : "Compte gratuit"
      : undefined;
  return (
    <EntryRow
      label="Blockout Pro"
      labelContent={
        <>
          {"Blockout "}
          <Text style={{ color: membershipColors.pro[scheme].text }}>Pro</Text>
        </>
      }
      disabled={!available}
      loading={pending}
      accessibilityValue={
        membershipLabel ? { text: membershipLabel } : undefined
      }
      labelAccessory={
        membershipLabel && (
          <View
            style={[
              styles.badge,
              {
                backgroundColor: active ? membership.fill : colors.subtle,
                borderColor: active ? membership.border : colors.border,
              },
            ]}
          >
            <Text
              style={[
                tokens.typography.metadata,
                { color: active ? membership.content : colors.secondaryText },
              ]}
            >
              {membershipLabel}
            </Text>
          </View>
        )
      }
      onPress={open}
    />
  );
}

const styles = StyleSheet.create({
  badge: {
    flexShrink: 1,
    borderWidth: tokens.border.thin,
    borderRadius: tokens.radius.sm,
    paddingVertical: tokens.spacing.xs,
    paddingHorizontal: tokens.spacing.sm,
  },
});
