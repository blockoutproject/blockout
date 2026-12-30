import { useState } from "react";
import { StyleSheet, Text, View, useWindowDimensions } from "react-native";
import type { MatchSetsResponse } from "../../../../.generated/schemas/index.zod";
import { RevealSection } from "@/shared/components/section-content-reveal";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";

const gap = tokens.spacing.xs;

/** Use the fewest rows that fit, then balance them in published order (3+2 or 2+2). */
export function MatchSetScores({
  sets,
}: Readonly<{ sets: MatchSetsResponse["items"] }>) {
  const { colors } = useTheme();
  const { fontScale } = useWindowDimensions();
  const [width, setWidth] = useState(0);
  const digits = Math.max(
    2,
    ...sets.map(({ home, away }) => String(Math.max(home, away)).length),
  );
  const pointWidth =
    tokens.sporting.match.digitWidth * digits * fontScale + gap;
  const minimum = pointWidth + 2 * gap;
  const capacity = width
    ? Math.max(1, Math.floor((width + gap) / (minimum + gap)))
    : sets.length;
  const rows = Math.ceil(sets.length / capacity);
  const columns = Math.ceil(sets.length / rows);
  const cell = [
    styles.set,
    {
      width: width
        ? Math.min(
            tokens.sporting.match.setWidth * fontScale,
            (width + gap) / columns - gap,
          )
        : undefined,
      backgroundColor: colors.neutralSelection,
      boxShadow: colors.scoreShadow,
    },
  ];
  const higher = [
    styles.point,
    tokens.typography.setScore,
    { color: colors.text },
  ];
  const lower = [
    styles.point,
    tokens.typography.headingSm,
    { color: colors.secondaryText },
  ];
  const scores = sets.map(({ home, away }, index) => (
    <View
      key={index}
      accessible
      accessibilityLabel={`Set ${index + 1} : ${home} à ${away}`}
      style={cell}
    >
      <Text
        style={[tokens.typography.strong, { color: colors.secondaryText }]}
      >{`Set ${index + 1}`}</Text>
      <View style={[styles.points, { width: pointWidth }]}>
        <Text style={home >= away ? higher : lower}>{home}</Text>
        <View
          style={[styles.separator, { backgroundColor: colors.secondaryText }]}
        />
        <Text style={away >= home ? higher : lower}>{away}</Text>
      </View>
    </View>
  ));

  return (
    <RevealSection sectionKey="scores" style={styles.section}>
      <View
        style={styles.rows}
        onLayout={({ nativeEvent }) => setWidth(nativeEvent.layout.width)}
      >
        {Array.from({ length: rows }, (_, row) => (
          <View style={styles.ribbon} key={row}>
            {scores.slice(row * columns, (row + 1) * columns)}
          </View>
        ))}
      </View>
    </RevealSection>
  );
}

const styles = StyleSheet.create({
  section: {
    paddingHorizontal: tokens.spacing.md,
    paddingTop: tokens.spacing.xs,
  },
  rows: { gap },
  ribbon: { flexDirection: "row", justifyContent: "center", gap },
  set: {
    alignItems: "center",
    gap: tokens.spacing.optical,
    paddingVertical: tokens.spacing.tight,
    borderRadius: tokens.radius.lg,
    transform: tokens.slant,
  },
  points: { maxWidth: "100%", flexDirection: "row", alignItems: "center" },
  point: { flex: 1, textAlign: "center" },
  separator: { width: gap, height: tokens.border.thin },
});
