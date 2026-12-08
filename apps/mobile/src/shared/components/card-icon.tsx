import type { LucideIcon } from "lucide-react-native";
import { StyleSheet, View } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

type CardIconTone = "neutral" | "error" | "warning" | "info" | "success";

export function CardIcon({
  icon: Icon,
  tone = "neutral",
}: Readonly<{ icon: LucideIcon; tone?: CardIconTone }>) {
  const { colors } = useTheme();
  const palette = {
    neutral: { ink: colors.icon, fill: colors.subtle },
    error: { ink: colors.error, fill: colors.errorSubtle },
    warning: { ink: colors.warningOnSurface, fill: colors.warningSubtle },
    info: { ink: colors.info, fill: colors.subtle },
    success: { ink: colors.onSuccessSubtle, fill: colors.successSubtle },
  };
  const { ink, fill } = palette[tone];

  return (
    <View
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      style={[styles.circle, { backgroundColor: fill }]}
    >
      <Icon accessible={false} size={tokens.size.icon.lg} color={ink} />
    </View>
  );
}

const styles = StyleSheet.create({
  circle: {
    width: tokens.size.control.default,
    height: tokens.size.control.default,
    borderRadius: tokens.radius.full,
    justifyContent: "center",
    alignItems: "center",
  },
});
