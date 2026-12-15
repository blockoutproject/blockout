import { StyleSheet, Text, useWindowDimensions, View } from "react-native";
import type { AnnouncementTotalsResponse } from "../../../../.generated/schemas/index.zod";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

export function AnnouncementResults({
  totals,
}: Readonly<{ totals: AnnouncementTotalsResponse }>) {
  const { colors } = useTheme();
  const { width, fontScale } = useWindowDimensions();
  const compact = width / fontScale <= tokens.layout.width.compact;
  const counts = [
    ["Affichages automatiques", totals.automaticDisplays],
    ["Ouvertures volontaires", totals.voluntaryOpenings],
    ["Clics sur le lien", totals.linkClicks],
  ] as const;

  return (
    <View style={styles.results}>
      <Text
        accessibilityRole="header"
        style={[tokens.typography.headingSm, { color: colors.text }]}
      >
        Résultats
      </Text>
      <View style={compact ? styles.rows : styles.columns}>
        {counts.map(([label, count]) => {
          const value = count.toLocaleString("fr-FR");
          return (
            <View
              key={label}
              accessible
              accessibilityLabel={`${label}, ${value}`}
              style={compact ? styles.row : styles.column}
            >
              <Text
                style={[
                  tokens.typography.metadata,
                  { color: colors.secondaryText },
                  compact ? styles.label : styles.center,
                ]}
              >
                {label}
              </Text>
              <Text
                style={[
                  compact ? tokens.typography.strong : tokens.typography.title,
                  styles.value,
                  { color: colors.text },
                ]}
              >
                {value}
              </Text>
            </View>
          );
        })}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  results: { paddingVertical: tokens.spacing.md, gap: tokens.spacing.sm },
  rows: { gap: tokens.spacing.sm },
  columns: { flexDirection: "row", gap: tokens.spacing.xs },
  column: {
    flex: 1,
    flexDirection: "column-reverse",
    justifyContent: "flex-end",
    gap: tokens.spacing.xs,
  },
  row: {
    flexDirection: "row",
    alignItems: "center",
    flexWrap: "wrap",
    justifyContent: "space-between",
    gap: tokens.spacing.sm,
  },
  label: { flexShrink: 1 },
  center: { textAlign: "center" },
  value: { textAlign: "center", fontVariant: ["tabular-nums"] },
});
