import { useRouter } from "expo-router";
import { Bell } from "lucide-react-native";
import { IconButton } from "@/shared/components/icon-button";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { PersonalTabs } from "../components/personal-tabs";

const tabs = [
  { id: "upcoming", label: "À venir" },
  { id: "completed", label: "Terminés" },
] as const;

export function HomeScreen() {
  const { colors } = useTheme();
  const router = useRouter();
  return (
    <PersonalTabs
      tabs={tabs}
      action={
        <IconButton
          surface="header"
          label="Notifications"
          onPress={() => router.push("/notifications")}
        >
          <Bell
            accessible={false}
            color={colors.icon}
            size={tokens.size.icon.lg}
          />
        </IconButton>
      }
    />
  );
}
