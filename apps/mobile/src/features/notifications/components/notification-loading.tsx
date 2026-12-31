import { View } from "react-native";
import { LoadingGroup } from "@/shared/components/loading-group";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { LogoSkeleton } from "@/shared/components/skeleton";
import { scoreBadgeStyle } from "@/features/sporting/notification-presentation";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import {
  NotificationRow,
  notificationLogoSize,
} from "./notification-card-layout";

/** Reserve one period heading and its first entries under the ordinary page insets. */
export function NotificationLoading() {
  const { colors } = useTheme();
  const logo = <LogoSkeleton size={notificationLogoSize} />;
  return (
    <LoadingGroup label="Chargement des notifications">
      <View style={{ marginBottom: tokens.spacing.tight }}>
        <TextSkeleton width={98} role="section" />
      </View>
      {[0, 1, 2].map((index) => (
        <NotificationRow
          key={index}
          homeLogo={logo}
          awayLogo={logo}
          details={
            <View
              style={[scoreBadgeStyle, { backgroundColor: colors.skeleton }]}
            />
          }
        >
          <TextSkeleton width="90%" />
          <TextSkeleton width="70%" />
          <TextSkeleton width={42} role="metadata" />
        </NotificationRow>
      ))}
    </LoadingGroup>
  );
}
