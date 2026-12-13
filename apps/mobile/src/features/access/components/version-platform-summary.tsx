import type { PropsWithChildren, ReactNode } from "react";
import { StyleSheet, View, useWindowDimensions } from "react-native";
import { tokens } from "@/shared/theme/tokens";

/** Closed, expanded and pending platforms occupy the same vertical list. */
export const versionPlatformLayout = StyleSheet.create({
  list: { gap: tokens.spacing.sm },
  card: { padding: 0, gap: 0 },
});

/** The name and minimum stack at enlarged text sizes, leaving the chevron in its own slot. */
export function VersionPlatformSummary({
  children,
  chevron,
}: Readonly<PropsWithChildren<{ chevron: ReactNode }>>) {
  const { fontScale } = useWindowDimensions();
  return (
    <View style={styles.row}>
      <View style={[styles.summary, fontScale > 1 && styles.stacked]}>
        {children}
      </View>
      {chevron}
    </View>
  );
}

const styles = StyleSheet.create({
  row: {
    padding: tokens.spacing.lg,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    minHeight: tokens.touch.minimum,
  },
  summary: {
    flex: 1,
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "space-between",
    gap: tokens.spacing.sm,
  },
  stacked: {
    flexDirection: "column",
    alignItems: "flex-start",
    gap: tokens.spacing.xs,
  },
});
