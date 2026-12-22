import { Mail } from "lucide-react-native";
import { StyleSheet, Text, View } from "react-native";
import { useOpenSupport } from "@/features/support";
import { EntryGroup } from "@/shared/components/entry-group";
import { EntryRow } from "@/shared/components/entry-row";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

const hint = "Secouez votre téléphone pour signaler l’écran affiché.";

/** General help starts on Profile without a target from a previous visit. */
export function ProfileSupportAction() {
  const { colors } = useTheme();
  const openSupport = useOpenSupport();
  return (
    <View style={styles.group}>
      <EntryGroup>
        <EntryRow
          label="Signaler un problème"
          accessibilityHint={hint}
          icon={
            <Mail
              accessible={false}
              size={tokens.size.icon.md}
              color={colors.icon}
            />
          }
          labelAccessory={
            <Text style={[styles.hint, { color: colors.secondaryText }]}>
              {hint}
            </Text>
          }
          disclosure
          style={styles.row}
          onPress={() => openSupport({ screen: "profile" })}
        />
      </EntryGroup>
    </View>
  );
}

const styles = StyleSheet.create({
  group: { alignSelf: "stretch" },
  row: { paddingVertical: tokens.spacing.tight },
  hint: { ...tokens.typography.metadata, width: "100%" },
});
