import type { PropsWithChildren } from "react";
import { StyleSheet, Text, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";

/** Access and admission share the same neutral heading. */
export function BrandHeader({ children }: Readonly<PropsWithChildren>) {
  const { colors } = useTheme();
  return (
    <View style={styles.header}>
      <View style={styles.brand}>
        <Text
          accessibilityRole="header"
          numberOfLines={1}
          style={[tokens.typography.headingXl, { color: colors.text }]}
        >
          Blockout
        </Text>
      </View>
      {children && <View style={styles.action}>{children}</View>}
    </View>
  );
}

const styles = StyleSheet.create({
  header: {
    marginHorizontal: tokens.spacing.screen,
    flexDirection: "row",
    flexWrap: "wrap",
    alignItems: "center",
    columnGap: tokens.spacing.sm,
    rowGap: tokens.spacing.md,
  },
  // Keep the first row centered at the same height when a narrow screen wraps trailing actions.
  brand: {
    flexGrow: 1,
    flexShrink: 1,
    minWidth: 0,
    minHeight: tokens.layout.header,
    justifyContent: "center",
  },
  action: { marginLeft: "auto", maxWidth: "100%" },
});
