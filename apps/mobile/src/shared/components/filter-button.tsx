import { IconButton } from "./icon-button";
import { Image } from "expo-image";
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
    <IconButton
      surface="header"
      targetSize={size}
      label={active ? "Filtres actifs" : "Filtres"}
      onPress={onPress}
    >
      <Image
        accessible={false}
        source={require("../../../assets/discovery/filter.svg")}
        tintColor={colors.icon}
        contentFit="contain"
        style={styles.icon}
      />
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
    </IconButton>
  );
}

const styles = StyleSheet.create({
  icon: { width: tokens.size.icon.lg, height: tokens.size.icon.lg },
  indicator: {
    position: "absolute",
    top: 0,
    right: 0,
    width: 11,
    height: 11,
    borderRadius: tokens.radius.full,
    borderWidth: tokens.spacing.optical,
  },
});
