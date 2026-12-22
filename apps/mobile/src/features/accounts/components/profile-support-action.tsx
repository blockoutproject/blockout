import { Flag } from "lucide-react-native";
import { useOpenSupport } from "@/features/support";
import { EntryGroup } from "@/shared/components/entry-group";
import { EntryRow } from "@/shared/components/entry-row";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

/** General help starts on Profile without a target from a previous visit. */
export function ProfileSupportAction() {
  const { colors } = useTheme();
  const openSupport = useOpenSupport();
  return (
    <EntryGroup raised>
      <EntryRow
        label="Signaler un problème"
        icon={
          <Flag
            accessible={false}
            size={tokens.size.icon.md}
            color={colors.icon}
          />
        }
        disclosure
        onPress={() => openSupport({ screen: "profile" })}
      />
    </EntryGroup>
  );
}
