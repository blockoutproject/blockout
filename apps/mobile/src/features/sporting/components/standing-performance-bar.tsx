import { StyleSheet, View } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

/** Draws caller-validated nonnegative win/loss weights with a positive total; text owns their meaning. */
export function WinLossBar({
  won,
  lost,
}: Readonly<{ won: number; lost: number }>) {
  const { colors } = useTheme();
  return (
    <View accessible={false} pointerEvents="none" style={styles.performanceBar}>
      {won > 0 && (
        <View style={{ flex: won, backgroundColor: colors.performance.won }} />
      )}
      {lost > 0 && (
        <View
          style={{ flex: lost, backgroundColor: colors.performance.lost }}
        />
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  performanceBar: {
    flexDirection: "row",
    gap: tokens.spacing.optical,
    height: tokens.sporting.performanceHeight,
  },
});
