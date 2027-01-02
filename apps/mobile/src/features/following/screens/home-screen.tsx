import { useRouter } from "expo-router";
import { Bell } from "lucide-react-native";
import { calendarTabs } from "@/features/sporting/calendar";
import { IconButton } from "@/shared/components/icon-button";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { PersonalTabs } from "../components/personal-tabs";

export function HomeScreen() {
  const { colors } = useTheme();
  const router = useRouter();
  return (
    <PersonalTabs
      tabs={calendarTabs}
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
