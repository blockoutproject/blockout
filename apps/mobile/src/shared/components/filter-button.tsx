import { IconButton } from "./icon-button";
import { Image } from "expo-image";
import { StyleSheet, View, useWindowDimensions } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

export function FilterButton({
  active,
  onPress,
  surface = "header",
}: Readonly<{
  active: boolean;
  surface?: "header" | "search";
  onPress: () => void;
}>) {
  const { colors } = useTheme();
  const { fontScale } = useWindowDimensions();
  const search = surface === "search";
  const text = search ? tokens.typography.bodyLg : tokens.typography.body;
  const size = Math.max(
    tokens.size.control.default,
    text.lineHeight * fontScale + tokens.spacing.md * 2,
  );
  const offset =
    (size - tokens.size.control.default) / 2 + tokens.spacing.optical;
  const indicator = active && (
    <View
      pointerEvents="none"
      style={[
        styles.indicator,
        search && {
          top: offset,
          right: offset - tokens.border.thin,
          width: tokens.spacing.compact,
          height: tokens.spacing.compact,
        },
        {
          backgroundColor: colors.accentPrimary,
          borderColor: search ? colors.searchHeader : colors.surface,
        },
      ]}
    />
  );
  const action = (
    <IconButton
      surface={surface}
      selected={search ? active : undefined}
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
      {!search && indicator}
    </IconButton>
  );
  // The dot straddles the circle. Keep it outside the clipped Android ripple and iOS glass.
  return search ? (
    <View>
      {action}
      {indicator}
    </View>
  ) : (
    action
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
    borderWidth: tokens.border.medium,
  },
});
