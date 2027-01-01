import { StyleSheet, Text, View, useWindowDimensions } from "react-native";
import type { MatchSummaryResponse } from "../../../../.generated/schemas/index.zod";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { divisionTextColor } from "../presentation";

/** Equal digit slots keep the separator centered independently of the shape of either numeral. */
export function ScorePair({
  home,
  away,
  color,
  large,
}: Readonly<{ home?: number; away?: number; color: string; large?: boolean }>) {
  const { fontScale } = useWindowDimensions();
  const digit = [
    large ? tokens.typography.headingXl : tokens.typography.score,
    styles.center,
    {
      color,
      minWidth:
        (large
          ? tokens.sporting.match.digitWidth
          : tokens.sporting.calendar.scoreDigit) * fontScale,
    },
  ];
  return (
    <>
      <Text style={digit}>{home ?? "-"}</Text>
      <View style={[styles.separator, { backgroundColor: color }]} />
      <Text style={digit}>{away ?? "-"}</Text>
    </>
  );
}

/** Callers decide which results are eligible. The same compact badge displays their published totals. */
export function ScoreBadge({
  result,
  backgroundColor,
}: Readonly<{
  result: MatchSummaryResponse["result"];
  backgroundColor: string;
}>) {
  const { colors } = useTheme();
  return (
    <View
      style={[
        scoreBadgeStyle,
        { backgroundColor, boxShadow: colors.scoreShadow },
      ]}
    >
      <ScorePair
        home={result?.homeSets}
        away={result?.awaySets}
        color={divisionTextColor(backgroundColor)}
      />
    </View>
  );
}

const calendar = tokens.sporting.calendar;

export const scoreBadgeStyle = {
  ...tokens.sporting.scoreCell,
  flexDirection: "row",
  gap: tokens.spacing.tight,
  minWidth: calendar.badgeWidth,
  minHeight: calendar.badgeHeight,
  paddingHorizontal: tokens.spacing.tight,
  paddingVertical: calendar.badgeVerticalInset,
} as const;

const styles = StyleSheet.create({
  center: { textAlign: "center" },
  separator: { width: tokens.spacing.sm, height: tokens.border.thin },
});
