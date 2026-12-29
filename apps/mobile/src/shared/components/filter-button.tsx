import { IconButton } from "./icon-button";
import { SlidersHorizontal } from "lucide-react-native";
import { StyleSheet, View, useWindowDimensions } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

export function FilterButton({
  active,
  onPress,
}: Readonly<{
  active: boolean;
  onPress: () => void;
}>) {
  const { colors } = useTheme();
  const { fontScale } = useWindowDimensions();
  const size = Math.max(
    tokens.size.control.default,
    tokens.typography.body.lineHeight * fontScale + tokens.spacing.md * 2,
  );
  return (
    <View>
      <IconButton
        surface="header"
        targetSize={size}
        label={active ? "Filtres actifs" : "Filtres"}
        onPress={onPress}
      >
        <SlidersHorizontal
          accessible={false}
          color={colors.icon}
          size={tokens.size.icon.lg}
        />
      </IconButton>
      {active && (
        <View
          pointerEvents="none"
          style={[
            styles.indicator,
            {
              backgroundColor: colors.accentPrimary,
              borderColor: colors.command.backgroundColor,
            },
          ]}
        />
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  indicator: {
    position: "absolute",
    // Center the dot on the upper-right rim as the touch target grows.
    top: "15%",
    right: "15%",
    transform: [{ translateX: "50%" }, { translateY: "-50%" }],
    width: tokens.spacing.compact,
    height: tokens.spacing.compact,
    borderRadius: tokens.radius.full,
    borderWidth: tokens.spacing.optical,
  },
});
